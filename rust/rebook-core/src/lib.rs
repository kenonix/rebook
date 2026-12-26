use once_cell::sync::Lazy;
use quick_xml::events::Event;
use quick_xml::Reader;
use rayon::prelude::*;
use regex::Regex;
use std::collections::HashMap;
use std::fs::{self, File};
use std::io::Read;
#[cfg(unix)]
use std::os::unix::io::FromRawFd;
use std::path::Path;
use zip::ZipArchive;

uniffi::setup_scaffolding!();

#[derive(uniffi::Record, Clone, Debug)]
pub struct NativeChapter {
    pub index: u32,
    pub title: String,
    pub content: String,
    pub word_count: u32,
    pub depth: u32,
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct NativeParsedEpub {
    pub title: String,
    pub author: String,
    pub cover_image_path: Option<String>,
    pub chapters: Vec<NativeChapter>,
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct NativeFastEpubMeta {
    pub title: String,
    pub author: String,
    pub estimated_chapters: u32,
    pub cover_bytes: Option<Vec<u8>>,
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct NativeCoverTask {
    pub book_id: i64,
    pub fd: i32,
    pub out_cover_path: String,
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct NativeCoverResult {
    pub book_id: i64,
    pub cover_path: Option<String>,
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct NativeCropBounds {
    pub left: u32,
    pub top: u32,
    pub right: u32,
    pub bottom: u32,
}

/// Parallel Rayon scanner for rendered PDF page buffers (RGB_565 = 2 bpp, ARGB_8888 = 4 bpp).
/// Detects the tightest bounding box of non-white ink pixels so PDF margins can be cropped
/// cleanly and text scales up automatically.
#[uniffi::export]
pub fn detect_pdf_content_bounds(
    pixels: Vec<u8>,
    width: u32,
    height: u32,
    bytes_per_pixel: u32,
    white_threshold: u32,
) -> Option<NativeCropBounds> {
    let w = width as usize;
    let h = height as usize;
    let bpp = bytes_per_pixel as usize;
    if w < 16 || h < 16 || (bpp != 2 && bpp != 4) || pixels.len() < w * h * bpp {
        return None;
    }
    let thresh = white_threshold.min(254);
    let row_stride = w * bpp;

    let bounds = (0..h)
        .into_par_iter()
        .filter_map(|y| {
            let row = &pixels[y * row_stride..(y + 1) * row_stride];
            let mut row_min_x = usize::MAX;
            let mut row_max_x = 0usize;
            let mut x = 0usize;
            while x < w {
                let off = x * bpp;
                let (r, g, b) = if bpp == 2 {
                    // Android RGB_565 little-endian: RRRRRGGGGGGBBBBB
                    let v = u16::from_le_bytes([row[off], row[off + 1]]);
                    let r = (((v >> 11) & 0x1F) as u32) * 255 / 31;
                    let g = (((v >> 5) & 0x3F) as u32) * 255 / 63;
                    let b = ((v & 0x1F) as u32) * 255 / 31;
                    (r, g, b)
                } else {
                    // Android ARGB_8888 copyPixelsToBuffer byte order: R, G, B, A
                    (row[off] as u32, row[off + 1] as u32, row[off + 2] as u32)
                };
                if r < thresh || g < thresh || b < thresh {
                    if x < row_min_x {
                        row_min_x = x;
                    }
                    if x > row_max_x {
                        row_max_x = x;
                    }
                }
                x += 2;
            }
            if row_min_x <= row_max_x {
                Some((row_min_x, y, row_max_x, y))
            } else {
                None
            }
        })
        .reduce_with(|a, b| (a.0.min(b.0), a.1.min(b.1), a.2.max(b.2), a.3.max(b.3)))?;

    let pad_x = (w / 45).max(6);
    let pad_y = (h / 45).max(6);
    let left = bounds.0.saturating_sub(pad_x);
    let top = bounds.1.saturating_sub(pad_y);
    let right = (bounds.2 + pad_x).min(w - 1);
    let bottom = (bounds.3 + pad_y).min(h - 1);

    if right <= left || bottom <= top {
        return None;
    }
    let crop_w = right - left + 1;
    let crop_h = bottom - top + 1;
    // Skip blank/nearly-empty pages or pages that already have almost no margins
    if crop_w < w / 6 || crop_h < h / 6 {
        return None;
    }
    Some(NativeCropBounds {
        left: left as u32,
        top: top as u32,
        right: right as u32,
        bottom: bottom as u32,
    })
}

#[derive(Clone, Debug)]
struct OpfData {
    title: String,
    author: String,
    manifest: Vec<(String, String)>,
    manifest_map: HashMap<String, String>,
    spine_ids: Vec<String>,
    cover_href: Option<String>,
    cover_html_href: Option<String>,
    nav_href: Option<String>,
    ncx_href: Option<String>,
}

#[derive(Clone, Debug)]
struct TocEntry {
    title: String,
    depth: u32,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum ImgAlign {
    Left,
    Center,
    Right,
}

impl ImgAlign {
    fn as_str(self) -> &'static str {
        match self {
            ImgAlign::Left => "left",
            ImgAlign::Center => "center",
            ImgAlign::Right => "right",
        }
    }
}

#[derive(Clone, Debug, Default)]
struct CssHint {
    align: Option<ImgAlign>,
    float_side: Option<ImgAlign>,
    width_percent: Option<u32>,
    width_px: Option<u32>,
}

static RE_BODY: Lazy<Regex> =
    Lazy::new(|| Regex::new(r"(?is)<body[^>]*>(.*)</body>").unwrap());
static RE_HEAD: Lazy<Regex> =
    Lazy::new(|| Regex::new(r"(?is)<head[^>]*>.*?</head>").unwrap());
static RE_SCRIPT: Lazy<Regex> =
    Lazy::new(|| Regex::new(r"(?is)<script[^>]*>.*?</script>").unwrap());
static RE_STYLE: Lazy<Regex> =
    Lazy::new(|| Regex::new(r"(?is)<style[^>]*>.*?</style>").unwrap());
static RE_RT: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?is)<rt[^>]*>.*?</rt>").unwrap());
static RE_RP: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?is)<rp[^>]*>.*?</rp>").unwrap());
static RE_BR: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?i)<br\s*/?>").unwrap());
static RE_BLOCK_END: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r"(?i)</(p|div|h[1-6]|li|tr|blockquote|section|article|figure)>").unwrap()
});
static RE_TAG: Lazy<Regex> = Lazy::new(|| Regex::new(r"<[^>]+>").unwrap());
static RE_SPACES: Lazy<Regex> = Lazy::new(|| Regex::new(r"[ \t]+").unwrap());
static RE_NEWLINES: Lazy<Regex> = Lazy::new(|| Regex::new(r"\n{3,}").unwrap());
static RE_IMG_TAG: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r#"(?is)<(?:img|image)([^>]*?(?:src|xlink:href|href)\s*=\s*["']([^"']+)["'][^>]*?)>"#)
        .unwrap()
});
static RE_COVER_IMG: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r#"(?is)<(?:img|image)[^>]*?(?:id|class)\s*=\s*["'][^"']*cover[^"']*["'][^>]*?(?:src|xlink:href|href)\s*=\s*["']([^"']+)["'][^>]*?>"#).unwrap()
});
static RE_OPEN_BLOCK: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r"(?is)<(?:p|div|figure|span|td|h[1-6])\b([^>]*)>(?:\s|<a\b[^>]*>.*?</a>)*$").unwrap()
});
static RE_CLASS_ATTR: Lazy<Regex> =
    Lazy::new(|| Regex::new(r#"(?i)class\s*=\s*["']([^"']+)["']"#).unwrap());
static RE_ID_ATTR: Lazy<Regex> =
    Lazy::new(|| Regex::new(r#"(?i)\bid\s*=\s*["']([^"']+)["']"#).unwrap());
static RE_STYLE_ATTR: Lazy<Regex> =
    Lazy::new(|| Regex::new(r#"(?i)style\s*=\s*["']([^"']+)["']"#).unwrap());
static RE_WIDTH_ATTR: Lazy<Regex> =
    Lazy::new(|| Regex::new(r#"(?i)\bwidth\s*=\s*["']([^"']+)["']"#).unwrap());
static RE_CSS_COMMENT: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?s)/\*.*?\*/").unwrap());
static RE_CSS_RULE: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?s)([^{}]+)\{([^}]*)\}").unwrap());
static RE_CSS_SEL: Lazy<Regex> = Lazy::new(|| Regex::new(r"([.#][a-z0-9_-]+)\s*$").unwrap());
static RE_HEADING: Lazy<Regex> =
    Lazy::new(|| Regex::new(r"(?is)<h([1-3])[^>]*>(.*?)</h[1-3]>").unwrap());
static RE_NAV_BLOCK: Lazy<Regex> =
    Lazy::new(|| Regex::new(r#"(?is)<nav[^>]*epub:type\s*=\s*["']toc["'][^>]*>(.*?)</nav>"#).unwrap());
static RE_NAV_TOKEN: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r#"(?is)<(/?(?:ol|ul))\b[^>]*>|<a[^>]*href\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>"#)
        .unwrap()
});
static RE_HEX_ENTITY: Lazy<Regex> = Lazy::new(|| Regex::new(r"&#x([0-9a-fA-F]+);").unwrap());
static RE_DEC_ENTITY: Lazy<Regex> = Lazy::new(|| Regex::new(r"&#(\d+);").unwrap());

#[uniffi::export]
pub fn extract_epub_covers_batch(tasks: Vec<NativeCoverTask>) -> Vec<NativeCoverResult> {
    tasks
        .into_par_iter()
        .map(|task| {
            let extracted = extract_single_cover_from_fd(task.fd, &task.out_cover_path);
            NativeCoverResult {
                book_id: task.book_id,
                cover_path: extracted,
            }
        })
        .collect()
}

#[cfg(unix)]
fn extract_single_cover_from_fd(fd: i32, out_cover_path: &str) -> Option<String> {
    if fd < 0 {
        return None;
    }
    // Takes exclusive ownership of the detached POSIX file descriptor and closes it on drop
    let file = unsafe { File::from_raw_fd(fd) };
    let mut zip = ZipArchive::new(file).ok()?;

    let mut all_names: Vec<String> = Vec::with_capacity(zip.len());
    let mut lower_map: HashMap<String, String> = HashMap::with_capacity(zip.len());
    for i in 0..zip.len() {
        if let Ok(entry) = zip.by_index_raw(i) {
            if !entry.is_dir() {
                let name = entry.name().to_string();
                let key = name.trim_start_matches('/').to_lowercase();
                lower_map.insert(key, name.clone());
                all_names.push(name);
            }
        }
    }

    let container_bytes =
        read_zip_entry(&mut zip, &all_names, &lower_map, "", "META-INF/container.xml")
            .map(|(_, b)| b);
    let opf_path = container_bytes
        .as_deref()
        .and_then(parse_root_file_path)
        .or_else(|| {
            all_names
                .iter()
                .find(|n| n.to_lowercase().ends_with(".opf"))
                .cloned()
        });

    let opf_base_dir = opf_path
        .as_deref()
        .and_then(|p| p.rfind('/').map(|idx| format!("{}/", &p[..idx])))
        .unwrap_or_default();

    let opf_meta = opf_path
        .as_deref()
        .and_then(|p| read_zip_entry(&mut zip, &all_names, &lower_map, "", p))
        .map(|(_, bytes)| parse_opf(&bytes));

    let cover_bytes = resolve_cover_bytes_from_zip(
        &mut zip,
        opf_meta.as_ref(),
        &opf_base_dir,
        &all_names,
        &lower_map,
    )?;

    if cover_bytes.is_empty() {
        return None;
    }
    let out_path = Path::new(out_cover_path);
    if let Some(parent) = out_path.parent() {
        let _ = fs::create_dir_all(parent);
    }
    fs::write(out_path, &cover_bytes).ok()?;
    Some(out_cover_path.to_string())
}

#[cfg(not(unix))]
fn extract_single_cover_from_fd(_fd: i32, _out_cover_path: &str) -> Option<String> {
    None
}

#[uniffi::export]
pub fn parse_epub_fast(epub_path: String, fallback_title: String) -> Option<NativeFastEpubMeta> {
    let file = File::open(&epub_path).ok()?;
    let mut zip = ZipArchive::new(file).ok()?;

    let mut all_names: Vec<String> = Vec::with_capacity(zip.len());
    let mut lower_map: HashMap<String, String> = HashMap::with_capacity(zip.len());
    for i in 0..zip.len() {
        if let Ok(entry) = zip.by_index_raw(i) {
            if !entry.is_dir() {
                let name = entry.name().to_string();
                let key = name.trim_start_matches('/').to_lowercase();
                lower_map.insert(key, name.clone());
                all_names.push(name);
            }
        }
    }

    let container_bytes = read_zip_entry(&mut zip, &all_names, &lower_map, "", "META-INF/container.xml")
        .map(|(_, b)| b);
    let opf_path = container_bytes
        .as_deref()
        .and_then(parse_root_file_path)
        .or_else(|| {
            all_names
                .iter()
                .find(|n| n.to_lowercase().ends_with(".opf"))
                .cloned()
        });

    let opf_base_dir = opf_path
        .as_deref()
        .and_then(|p| p.rfind('/').map(|idx| format!("{}/", &p[..idx])))
        .unwrap_or_default();

    let opf_meta = opf_path
        .as_deref()
        .and_then(|p| read_zip_entry(&mut zip, &all_names, &lower_map, "", p))
        .map(|(_, bytes)| parse_opf(&bytes));

    let cover_bytes = resolve_cover_bytes_from_zip(
        &mut zip,
        opf_meta.as_ref(),
        &opf_base_dir,
        &all_names,
        &lower_map,
    );

    let title = opf_meta
        .as_ref()
        .map(|m| m.title.trim())
        .filter(|s| !s.is_empty())
        .unwrap_or(&fallback_title)
        .to_string();
    let author = opf_meta
        .as_ref()
        .map(|m| m.author.trim())
        .filter(|s| !s.is_empty())
        .unwrap_or("Unknown Author")
        .to_string();
    let estimated_chapters = opf_meta
        .as_ref()
        .map(|m| m.spine_ids.len().max(1) as u32)
        .unwrap_or(1);

    Some(NativeFastEpubMeta {
        title,
        author,
        estimated_chapters,
        cover_bytes,
    })
}

#[uniffi::export]
pub fn parse_epub_full(
    epub_path: String,
    image_out_dir: String,
    fallback_title: String,
) -> Option<NativeParsedEpub> {
    let file = File::open(&epub_path).ok()?;
    let mut zip = ZipArchive::new(file).ok()?;

    let out_dir_path = Path::new(&image_out_dir);
    let _ = fs::create_dir_all(out_dir_path);
    if let Ok(read_dir) = fs::read_dir(out_dir_path) {
        for entry in read_dir.flatten() {
            let _ = fs::remove_file(entry.path());
        }
    }

    let mut text_entries: HashMap<String, Vec<u8>> = HashMap::new();
    let mut raw_images: Vec<(usize, String, Vec<u8>)> = Vec::new();
    let mut img_counter = 0usize;

    for i in 0..zip.len() {
        let mut entry = match zip.by_index(i) {
            Ok(e) => e,
            Err(_) => continue,
        };
        if entry.is_dir() {
            continue;
        }
        let name = entry.name().to_string();
        let lower = name.to_lowercase();
        if is_text_or_xml_entry(&lower) {
            if entry.size() <= 8_000_000 {
                let mut buf = Vec::with_capacity(entry.size().min(1_048_576) as usize);
                if entry.read_to_end(&mut buf).is_ok() {
                    text_entries.insert(name, buf);
                }
            }
        } else if is_image_entry(&lower) && entry.size() <= 16_000_000 {
            let mut buf = Vec::with_capacity(entry.size().min(1_048_576) as usize);
            if entry.read_to_end(&mut buf).is_ok() && !buf.is_empty() {
                raw_images.push((img_counter, name, buf));
                img_counter += 1;
            }
        }
    }

    // Parallel image extraction with Rayon (direct validated passthrough — zero slow re-encoding)
    let extracted_images: Vec<(String, String, Option<(u32, u32)>)> = raw_images
        .par_iter()
        .filter_map(|(idx, zip_name, bytes)| {
            let ext = detect_image_ext(bytes, zip_name)?;
            let out_path = out_dir_path.join(format!("img_{idx}.{ext}"));
            fs::write(&out_path, bytes).ok()?;
            let dims = image_dimensions(bytes);
            Some((
                zip_name.clone(),
                out_path.to_string_lossy().into_owned(),
                dims,
            ))
        })
        .collect();

    let mut saved_image_paths: HashMap<String, String> = HashMap::with_capacity(extracted_images.len());
    let mut saved_image_dims: HashMap<String, (u32, u32)> = HashMap::with_capacity(extracted_images.len());
    let mut lower_image_lookup: HashMap<String, String> = HashMap::with_capacity(extracted_images.len());
    for (zip_name, local_path, dims) in extracted_images {
        lower_image_lookup.insert(zip_name.trim_start_matches('/').to_lowercase(), zip_name.clone());
        if let Some(d) = dims {
            saved_image_dims.insert(local_path.clone(), d);
        }
        saved_image_paths.insert(zip_name, local_path);
    }

    let lower_text_lookup: HashMap<String, String> = text_entries
        .keys()
        .map(|k| (k.trim_start_matches('/').to_lowercase(), k.clone()))
        .collect();

    let container_bytes = find_text_entry(&text_entries, &lower_text_lookup, "", "META-INF/container.xml")
        .map(|(_, b)| b);
    let opf_path = container_bytes
        .and_then(parse_root_file_path)
        .or_else(|| {
            text_entries
                .keys()
                .find(|k| k.to_lowercase().ends_with(".opf"))
                .cloned()
        });

    let opf_base_dir = opf_path
        .as_deref()
        .and_then(|p| p.rfind('/').map(|idx| format!("{}/", &p[..idx])))
        .unwrap_or_default();

    let opf_meta = opf_path
        .as_deref()
        .and_then(|p| find_text_entry(&text_entries, &lower_text_lookup, "", p))
        .map(|(_, bytes)| parse_opf(bytes));

    let title = opf_meta
        .as_ref()
        .map(|m| m.title.trim())
        .filter(|s| !s.is_empty())
        .unwrap_or(&fallback_title)
        .to_string();
    let author = opf_meta
        .as_ref()
        .map(|m| m.author.trim())
        .filter(|s| !s.is_empty())
        .unwrap_or("Unknown Author")
        .to_string();

    // Parse official EPUB TOC (EPUB3 nav.xhtml + EPUB2 toc.ncx) with nesting depth
    let mut toc_entries: HashMap<String, TocEntry> = HashMap::new();
    if let Some(nav_href) = opf_meta.as_ref().and_then(|m| m.nav_href.as_deref()) {
        if let Some((nav_path, nav_bytes)) =
            find_text_entry(&text_entries, &lower_text_lookup, &opf_base_dir, nav_href)
        {
            let nav_dir = dir_of(nav_path);
            let nav_html = String::from_utf8_lossy(nav_bytes);
            parse_nav_toc(&nav_html, &nav_dir, &mut toc_entries);
        }
    }
    let ncx_href = opf_meta
        .as_ref()
        .and_then(|m| m.ncx_href.clone())
        .or_else(|| {
            opf_meta.as_ref().and_then(|m| {
                m.manifest
                    .iter()
                    .find(|(_, href)| href.to_lowercase().ends_with(".ncx"))
                    .map(|(_, href)| href.clone())
            })
        });
    if let Some(ncx) = ncx_href {
        if let Some((ncx_path, ncx_bytes)) =
            find_text_entry(&text_entries, &lower_text_lookup, &opf_base_dir, &ncx)
        {
            let ncx_dir = dir_of(ncx_path);
            parse_ncx_toc(ncx_bytes, &ncx_dir, &mut toc_entries);
        }
    } else if let Some((ncx_path, ncx_bytes)) = text_entries
        .iter()
        .find(|(k, _)| k.to_lowercase().ends_with(".ncx"))
    {
        let ncx_dir = dir_of(ncx_path);
        parse_ncx_toc(ncx_bytes, &ncx_dir, &mut toc_entries);
    }

    let cover_image_path = resolve_cover_path_parsed(
        opf_meta.as_ref(),
        &opf_base_dir,
        &text_entries,
        &lower_text_lookup,
        &saved_image_paths,
        &lower_image_lookup,
        &saved_image_dims,
    );

    let css_hints = parse_css_style_hints(&text_entries);

    // Prepare spine chapter work items in exact original spine order
    let mut chapter_inputs: Vec<(String, &[u8])> = Vec::new();
    if let Some(meta) = opf_meta.as_ref() {
        for idref in &meta.spine_ids {
            if let Some(href) = meta.manifest_map.get(idref) {
                if let Some((entry_path, bytes)) =
                    find_text_entry(&text_entries, &lower_text_lookup, &opf_base_dir, href)
                {
                    chapter_inputs.push((entry_path.to_string(), bytes));
                }
            }
        }
    }
    if chapter_inputs.is_empty() {
        let mut html_keys: Vec<String> = text_entries
            .keys()
            .filter(|k| is_html_entry(&k.to_lowercase()))
            .cloned()
            .collect();
        html_keys.sort();
        for k in html_keys {
            if let Some(bytes) = text_entries.get(&k) {
                chapter_inputs.push((k, bytes.as_slice()));
            }
        }
    }

    // Parallel HTML chapter parsing with Rayon while preserving exact spine order
    let parsed_raw: Vec<Option<(String, String, u32, u32)>> = chapter_inputs
        .par_iter()
        .map(|(entry_path, bytes)| {
            let html = String::from_utf8_lossy(bytes);
            let chapter_dir = dir_of(entry_path);
            let cleaned = strip_html_to_paragraphs(&html, &css_hints, |src| {
                find_image_file_path(&saved_image_paths, &lower_image_lookup, &chapter_dir, src)
            });
            if cleaned.trim().is_empty() {
                return None;
            }
            let toc_entry = resolve_toc_entry(&toc_entries, entry_path);
            let html_heading = extract_html_heading_with_depth(&html);
            let resolved_title = toc_entry
                .as_ref()
                .map(|t| t.title.clone())
                .or_else(|| {
                    html_heading
                        .as_ref()
                        .map(|(h, _)| h.clone())
                        .filter(|h| !h.is_empty() && !h.eq_ignore_ascii_case(&title))
                })
                .unwrap_or_default();
            let resolved_depth = toc_entry
                .as_ref()
                .map(|t| t.depth)
                .or_else(|| html_heading.as_ref().map(|(_, d)| *d))
                .unwrap_or(0)
                .min(3);
            let wc = count_words(&cleaned);
            Some((resolved_title, cleaned, wc, resolved_depth))
        })
        .collect();

    let mut chapters: Vec<NativeChapter> = Vec::with_capacity(parsed_raw.len());
    for item in parsed_raw.into_iter().flatten() {
        let idx = chapters.len() as u32;
        chapters.push(NativeChapter {
            index: idx,
            title: item.0,
            content: item.1,
            word_count: item.2,
            depth: item.3,
        });
    }

    if chapters.is_empty() {
        chapters.push(NativeChapter {
            index: 0,
            title: title.clone(),
            content: "이 EPUB 파일에서 읽을 수 있는 본문을 찾지 못했습니다. (DRM 보호 EPUB일 수 있습니다.)".to_string(),
            word_count: 12,
            depth: 0,
        });
    }

    Some(NativeParsedEpub {
        title,
        author,
        cover_image_path,
        chapters,
    })
}

fn dir_of(path: &str) -> String {
    match path.rfind('/') {
        Some(idx) => format!("{}/", &path[..idx]),
        None => String::new(),
    }
}

fn is_text_or_xml_entry(lower: &str) -> bool {
    lower.ends_with(".xml")
        || lower.ends_with(".opf")
        || lower.ends_with(".ncx")
        || lower.ends_with(".xhtml")
        || lower.ends_with(".html")
        || lower.ends_with(".htm")
        || lower.ends_with(".css")
        || lower.ends_with(".txt")
}

fn is_image_entry(lower: &str) -> bool {
    lower.ends_with(".jpg")
        || lower.ends_with(".jpeg")
        || lower.ends_with(".png")
        || lower.ends_with(".webp")
        || lower.ends_with(".gif")
}

fn is_html_entry(lower: &str) -> bool {
    lower.ends_with(".xhtml") || lower.ends_with(".html") || lower.ends_with(".htm")
}

fn detect_image_ext(bytes: &[u8], zip_name: &str) -> Option<&'static str> {
    if bytes.len() >= 3 && bytes[0] == 0xFF && bytes[1] == 0xD8 && bytes[2] == 0xFF {
        return Some("jpg");
    }
    if bytes.len() >= 8 && &bytes[0..8] == b"\x89PNG\r\n\x1a\n" {
        return Some("png");
    }
    if bytes.len() >= 12 && &bytes[0..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
        return Some("webp");
    }
    if bytes.len() >= 6 && (&bytes[0..6] == b"GIF87a" || &bytes[0..6] == b"GIF89a") {
        return Some("gif");
    }
    let lower = zip_name.to_lowercase();
    if lower.ends_with(".jpg") || lower.ends_with(".jpeg") {
        Some("jpg")
    } else if lower.ends_with(".png") {
        Some("png")
    } else if lower.ends_with(".webp") {
        Some("webp")
    } else if lower.ends_with(".gif") {
        Some("gif")
    } else {
        None
    }
}

fn image_dimensions(bytes: &[u8]) -> Option<(u32, u32)> {
    // PNG
    if bytes.len() >= 24 && &bytes[0..8] == b"\x89PNG\r\n\x1a\n" {
        let w = u32::from_be_bytes([bytes[16], bytes[17], bytes[18], bytes[19]]);
        let h = u32::from_be_bytes([bytes[20], bytes[21], bytes[22], bytes[23]]);
        if w > 0 && h > 0 {
            return Some((w, h));
        }
    }
    // GIF
    if bytes.len() >= 10 && (&bytes[0..6] == b"GIF87a" || &bytes[0..6] == b"GIF89a") {
        let w = u16::from_le_bytes([bytes[6], bytes[7]]) as u32;
        let h = u16::from_le_bytes([bytes[8], bytes[9]]) as u32;
        if w > 0 && h > 0 {
            return Some((w, h));
        }
    }
    // JPEG
    if bytes.len() >= 4 && bytes[0] == 0xFF && bytes[1] == 0xD8 {
        let mut i = 2usize;
        while i + 4 < bytes.len() {
            while i < bytes.len() && bytes[i] == 0xFF {
                i += 1;
            }
            if i >= bytes.len() {
                break;
            }
            let marker = bytes[i];
            i += 1;
            if marker == 0xD9 || marker == 0xDA {
                break;
            }
            if i + 2 > bytes.len() {
                break;
            }
            let seg_len = u16::from_be_bytes([bytes[i], bytes[i + 1]]) as usize;
            if seg_len < 2 || i + seg_len > bytes.len() {
                break;
            }
            if matches!(
                marker,
                0xC0 | 0xC1 | 0xC2 | 0xC3 | 0xC5 | 0xC6 | 0xC7 | 0xC9 | 0xCA | 0xCB | 0xCD | 0xCE | 0xCF
            ) && seg_len >= 7
            {
                let h = u16::from_be_bytes([bytes[i + 3], bytes[i + 4]]) as u32;
                let w = u16::from_be_bytes([bytes[i + 5], bytes[i + 6]]) as u32;
                if w > 0 && h > 0 {
                    return Some((w, h));
                }
            }
            i += seg_len;
        }
    }
    None
}

fn is_cover_sized_bytes(bytes: &[u8]) -> bool {
    match image_dimensions(bytes) {
        Some((w, h)) => w >= 120 && h >= 120,
        None => bytes.len() >= 4096,
    }
}

fn url_decode(s: &str) -> String {
    let bytes = s.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let (Ok(hex_str), true) = (std::str::from_utf8(&bytes[i + 1..i + 3]), true) {
                if let Ok(val) = u8::from_str_radix(hex_str, 16) {
                    out.push(val);
                    i += 3;
                    continue;
                }
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn resolve_zip_path(base_dir: &str, href: &str) -> String {
    let raw = format!("{base_dir}{href}").replace('\\', "/");
    let mut parts: Vec<&str> = Vec::new();
    for seg in raw.split('/') {
        match seg {
            "" | "." => {}
            ".." => {
                parts.pop();
            }
            other => parts.push(other),
        }
    }
    parts.join("/")
}

fn read_zip_entry(
    zip: &mut ZipArchive<File>,
    all_names: &[String],
    lower_map: &HashMap<String, String>,
    base_dir: &str,
    raw_href: &str,
) -> Option<(String, Vec<u8>)> {
    let clean = raw_href.split('#').next()?.split('?').next()?.trim();
    if clean.is_empty() {
        return None;
    }
    let decoded = url_decode(clean);
    let candidates = [
        resolve_zip_path(base_dir, clean),
        resolve_zip_path(base_dir, &decoded),
        clean.trim_start_matches('/').to_string(),
        decoded.trim_start_matches('/').to_string(),
    ];
    for c in &candidates {
        let key = c.trim_start_matches('/').to_lowercase();
        if let Some(exact_name) = lower_map.get(&key) {
            if let Ok(mut entry) = zip.by_name(exact_name) {
                if entry.size() <= 16_000_000 {
                    let mut buf = Vec::new();
                    if entry.read_to_end(&mut buf).is_ok() {
                        return Some((exact_name.clone(), buf));
                    }
                }
            }
        }
    }
    let file_only = decoded.rsplit('/').next().unwrap_or("").to_lowercase();
    if !file_only.is_empty() {
        if let Some(matched) = all_names
            .iter()
            .find(|n| n.rsplit('/').next().unwrap_or("").to_lowercase() == file_only)
        {
            if let Ok(mut entry) = zip.by_name(matched) {
                if entry.size() <= 16_000_000 {
                    let mut buf = Vec::new();
                    if entry.read_to_end(&mut buf).is_ok() {
                        return Some((matched.clone(), buf));
                    }
                }
            }
        }
    }
    None
}

fn find_text_entry<'a>(
    text_entries: &'a HashMap<String, Vec<u8>>,
    lower_lookup: &'a HashMap<String, String>,
    base_dir: &str,
    raw_href: &str,
) -> Option<(&'a str, &'a [u8])> {
    let clean = raw_href.split('#').next()?.split('?').next()?.trim();
    if clean.is_empty() {
        return None;
    }
    let decoded = url_decode(clean);
    let candidates = [
        resolve_zip_path(base_dir, clean),
        resolve_zip_path(base_dir, &decoded),
        clean.trim_start_matches('/').to_string(),
        decoded.trim_start_matches('/').to_string(),
    ];
    for c in &candidates {
        let key = c.trim_start_matches('/').to_lowercase();
        if let Some(orig) = lower_lookup.get(&key) {
            if let Some(bytes) = text_entries.get(orig) {
                return Some((orig.as_str(), bytes.as_slice()));
            }
        }
    }
    let file_only = decoded.rsplit('/').next().unwrap_or("").to_lowercase();
    if !file_only.is_empty() {
        for (k, v) in text_entries {
            if k.rsplit('/').next().unwrap_or("").to_lowercase() == file_only {
                return Some((k.as_str(), v.as_slice()));
            }
        }
    }
    None
}

fn find_image_file_path(
    saved_image_paths: &HashMap<String, String>,
    lower_image_lookup: &HashMap<String, String>,
    base_dir: &str,
    raw_src: &str,
) -> Option<String> {
    let clean = raw_src.split('#').next()?.split('?').next()?.trim();
    if clean.is_empty()
        || clean.starts_with("http://")
        || clean.starts_with("https://")
        || clean.starts_with("data:")
    {
        return None;
    }
    let decoded = url_decode(clean);
    let candidates = [
        resolve_zip_path(base_dir, clean),
        resolve_zip_path(base_dir, &decoded),
        clean.trim_start_matches('/').to_string(),
        decoded.trim_start_matches('/').to_string(),
    ];
    for c in &candidates {
        let key = c.trim_start_matches('/').to_lowercase();
        if let Some(orig) = lower_image_lookup.get(&key) {
            if let Some(path) = saved_image_paths.get(orig) {
                return Some(path.clone());
            }
        }
    }
    let file_only = decoded.rsplit('/').next().unwrap_or("").to_lowercase();
    if !file_only.is_empty() {
        for (k, v) in saved_image_paths {
            if k.rsplit('/').next().unwrap_or("").to_lowercase() == file_only {
                return Some(v.clone());
            }
        }
    }
    None
}

fn parse_root_file_path(container_bytes: &[u8]) -> Option<String> {
    let mut reader = Reader::from_reader(container_bytes);
    reader.config_mut().trim_text(true);
    let mut buf = Vec::new();
    loop {
        match reader.read_event_into(&mut buf) {
            Ok(Event::Start(e)) | Ok(Event::Empty(e)) => {
                let local = local_tag_name(e.name().as_ref());
                if local.eq_ignore_ascii_case("rootfile") {
                    for attr in e.attributes().flatten() {
                        if attr.key.as_ref().eq_ignore_ascii_case(b"full-path") {
                            if let Ok(val) = attr.unescape_value() {
                                let s = val.trim().to_string();
                                if !s.is_empty() {
                                    return Some(s);
                                }
                            }
                        }
                    }
                }
            }
            Ok(Event::Eof) | Err(_) => break,
            _ => {}
        }
        buf.clear();
    }
    None
}

fn local_tag_name(raw: &[u8]) -> String {
    let s = String::from_utf8_lossy(raw);
    match s.rfind(':') {
        Some(idx) => s[idx + 1..].to_lowercase(),
        None => s.to_lowercase(),
    }
}

fn parse_opf(opf_bytes: &[u8]) -> OpfData {
    let mut title = String::new();
    let mut author = String::new();
    let mut manifest: Vec<(String, String)> = Vec::new();
    let mut manifest_map: HashMap<String, String> = HashMap::new();
    let mut spine_ids: Vec<String> = Vec::new();
    let mut cover_meta_id: Option<String> = None;
    let mut cover_prop_href: Option<String> = None;
    let mut cover_guide_href: Option<String> = None;
    let mut nav_href: Option<String> = None;
    let mut ncx_href: Option<String> = None;
    let mut spine_toc_id: Option<String> = None;

    let mut reader = Reader::from_reader(opf_bytes);
    reader.config_mut().trim_text(true);
    let mut buf = Vec::new();
    let mut in_title = false;
    let mut in_creator = false;

    loop {
        match reader.read_event_into(&mut buf) {
            Ok(Event::Start(e)) => {
                let tag = local_tag_name(e.name().as_ref());
                match tag.as_str() {
                    "title" => in_title = true,
                    "creator" => in_creator = true,
                    "spine" => {
                        for attr in e.attributes().flatten() {
                            if local_tag_name(attr.key.as_ref()) == "toc" {
                                if let Ok(v) = attr.unescape_value() {
                                    let s = v.trim().to_string();
                                    if !s.is_empty() {
                                        spine_toc_id = Some(s);
                                    }
                                }
                            }
                        }
                    }
                    "meta" | "item" | "itemref" | "reference" => {
                        handle_opf_attrs(
                            &tag,
                            &e,
                            &mut manifest,
                            &mut manifest_map,
                            &mut spine_ids,
                            &mut cover_meta_id,
                            &mut cover_prop_href,
                            &mut cover_guide_href,
                            &mut nav_href,
                            &mut ncx_href,
                        );
                    }
                    _ => {}
                }
            }
            Ok(Event::Empty(e)) => {
                let tag = local_tag_name(e.name().as_ref());
                handle_opf_attrs(
                    &tag,
                    &e,
                    &mut manifest,
                    &mut manifest_map,
                    &mut spine_ids,
                    &mut cover_meta_id,
                    &mut cover_prop_href,
                    &mut cover_guide_href,
                    &mut nav_href,
                    &mut ncx_href,
                );
            }
            Ok(Event::Text(e)) => {
                if in_title && title.is_empty() {
                    if let Ok(t) = e.unescape() {
                        title = t.trim().to_string();
                    }
                } else if in_creator && author.is_empty() {
                    if let Ok(t) = e.unescape() {
                        author = t.trim().to_string();
                    }
                }
            }
            Ok(Event::End(e)) => {
                let tag = local_tag_name(e.name().as_ref());
                if tag == "title" {
                    in_title = false;
                } else if tag == "creator" {
                    in_creator = false;
                }
            }
            Ok(Event::Eof) | Err(_) => break,
            _ => {}
        }
        buf.clear();
    }

    let meta_target = cover_meta_id
        .as_deref()
        .and_then(|id| manifest_map.get(id).cloned())
        .or(cover_meta_id);

    let cover_href = cover_prop_href
        .or_else(|| {
            meta_target
                .as_ref()
                .filter(|h| is_image_entry(&h.to_lowercase()))
                .cloned()
        })
        .or_else(|| {
            cover_guide_href
                .as_ref()
                .filter(|h| is_image_entry(&h.to_lowercase()))
                .cloned()
        });

    let cover_html_href = meta_target
        .filter(|h| is_html_entry(&h.to_lowercase()))
        .or_else(|| {
            cover_guide_href.filter(|h| is_html_entry(&h.to_lowercase()))
        });

    let resolved_ncx = spine_toc_id
        .as_deref()
        .and_then(|id| manifest_map.get(id).cloned())
        .or(ncx_href);

    OpfData {
        title,
        author,
        manifest,
        manifest_map,
        spine_ids,
        cover_href,
        cover_html_href,
        nav_href,
        ncx_href: resolved_ncx,
    }
}

#[allow(clippy::too_many_arguments)]
fn handle_opf_attrs(
    tag: &str,
    e: &quick_xml::events::BytesStart<'_>,
    manifest: &mut Vec<(String, String)>,
    manifest_map: &mut HashMap<String, String>,
    spine_ids: &mut Vec<String>,
    cover_meta_id: &mut Option<String>,
    cover_prop_href: &mut Option<String>,
    cover_guide_href: &mut Option<String>,
    nav_href: &mut Option<String>,
    ncx_href: &mut Option<String>,
) {
    let mut attrs: HashMap<String, String> = HashMap::new();
    for attr in e.attributes().flatten() {
        let k = local_tag_name(attr.key.as_ref());
        if let Ok(v) = attr.unescape_value() {
            attrs.insert(k, v.trim().to_string());
        }
    }
    match tag {
        "meta" => {
            if attrs.get("name").map(|s| s.eq_ignore_ascii_case("cover")).unwrap_or(false) {
                if let Some(c) = attrs.get("content").filter(|s| !s.is_empty()) {
                    *cover_meta_id = Some(c.clone());
                }
            }
        }
        "item" => {
            if let (Some(id), Some(href)) = (attrs.get("id"), attrs.get("href")) {
                if !id.is_empty() && !href.is_empty() {
                    manifest.push((id.clone(), href.clone()));
                    manifest_map.insert(id.clone(), href.clone());
                    let props = attrs.get("properties").map(|s| s.to_lowercase()).unwrap_or_default();
                    let mtype = attrs.get("media-type").map(|s| s.to_lowercase()).unwrap_or_default();
                    if props.contains("cover-image") {
                        *cover_prop_href = Some(href.clone());
                    }
                    if props.contains("nav") {
                        *nav_href = Some(href.clone());
                    }
                    if mtype.contains("dtbncx") || href.to_lowercase().ends_with(".ncx") {
                        *ncx_href = Some(href.clone());
                    }
                }
            }
        }
        "itemref" => {
            if let Some(idref) = attrs.get("idref").filter(|s| !s.is_empty()) {
                spine_ids.push(idref.clone());
            }
        }
        "reference" => {
            if attrs.get("type").map(|s| s.eq_ignore_ascii_case("cover")).unwrap_or(false) {
                if let Some(href) = attrs.get("href").filter(|s| !s.is_empty()) {
                    *cover_guide_href = Some(href.clone());
                }
            }
        }
        _ => {}
    }
}

fn extract_first_img_src(html: &str) -> Option<String> {
    if let Some(caps) = RE_COVER_IMG.captures(html) {
        if let Some(m) = caps.get(1) {
            return Some(m.as_str().to_string());
        }
    }
    RE_IMG_TAG
        .captures(html)
        .and_then(|c| c.get(2))
        .map(|m| m.as_str().to_string())
}

fn resolve_cover_bytes_from_zip(
    zip: &mut ZipArchive<File>,
    opf_meta: Option<&OpfData>,
    opf_base_dir: &str,
    all_names: &[String],
    lower_map: &HashMap<String, String>,
) -> Option<Vec<u8>> {
    if let Some(href) = opf_meta.and_then(|m| m.cover_href.as_deref()) {
        if let Some((_, bytes)) = read_zip_entry(zip, all_names, lower_map, opf_base_dir, href) {
            return Some(bytes);
        }
    }
    if let Some(html_href) = opf_meta.and_then(|m| m.cover_html_href.as_deref()) {
        if let Some((html_path, html_bytes)) =
            read_zip_entry(zip, all_names, lower_map, opf_base_dir, html_href)
        {
            let html = String::from_utf8_lossy(&html_bytes);
            if let Some(src) = extract_first_img_src(&html) {
                let dir = dir_of(&html_path);
                if let Some((_, bytes)) = read_zip_entry(zip, all_names, lower_map, &dir, &src) {
                    return Some(bytes);
                }
            }
        }
    }
    if let Some(first_href) = opf_meta
        .and_then(|m| m.spine_ids.first().and_then(|id| m.manifest_map.get(id)))
    {
        if let Some((html_path, html_bytes)) =
            read_zip_entry(zip, all_names, lower_map, opf_base_dir, first_href)
        {
            let html = String::from_utf8_lossy(&html_bytes);
            let no_head = RE_HEAD.replace_all(&html, "");
            let plain_len = RE_TAG
                .replace_all(&no_head, "")
                .chars()
                .filter(|c| !c.is_whitespace())
                .count();
            let looks_like_cover = plain_len < 120
                || html_path.to_lowercase().contains("cover")
                || html.to_lowercase().contains("cover");
            if looks_like_cover {
                if let Some(src) = extract_first_img_src(&html) {
                    let dir = dir_of(&html_path);
                    if let Some((_, bytes)) = read_zip_entry(zip, all_names, lower_map, &dir, &src)
                    {
                        if is_cover_sized_bytes(&bytes) {
                            return Some(bytes);
                        }
                    }
                }
            }
        }
    }
    let mut named_covers: Vec<&String> = all_names
        .iter()
        .filter(|n| {
            let lower = n.to_lowercase();
            let file = lower.rsplit('/').next().unwrap_or("");
            is_image_entry(&lower)
                && (file.contains("cover") || file.contains("표지"))
                && !file.contains("back")
                && !file.contains("inside")
        })
        .collect();
    named_covers.sort_by_key(|n| n.rsplit('/').next().unwrap_or("").len());
    if let Some(best) = named_covers.first() {
        if let Some((_, bytes)) = read_zip_entry(zip, all_names, lower_map, "", best) {
            return Some(bytes);
        }
    }
    if let Some(meta) = opf_meta {
        for (_, href) in &meta.manifest {
            if is_image_entry(&href.to_lowercase()) {
                if let Some((_, bytes)) =
                    read_zip_entry(zip, all_names, lower_map, opf_base_dir, href)
                {
                    if is_cover_sized_bytes(&bytes) {
                        return Some(bytes);
                    }
                }
            }
        }
    }
    None
}

fn resolve_cover_path_parsed(
    opf_meta: Option<&OpfData>,
    opf_base_dir: &str,
    text_entries: &HashMap<String, Vec<u8>>,
    lower_text_lookup: &HashMap<String, String>,
    saved_image_paths: &HashMap<String, String>,
    lower_image_lookup: &HashMap<String, String>,
    saved_image_dims: &HashMap<String, (u32, u32)>,
) -> Option<String> {
    let is_big = |path: &str| -> bool {
        saved_image_dims
            .get(path)
            .map(|(w, h)| *w >= 120 && *h >= 120)
            .unwrap_or(true)
    };

    if let Some(href) = opf_meta.and_then(|m| m.cover_href.as_deref()) {
        if let Some(p) =
            find_image_file_path(saved_image_paths, lower_image_lookup, opf_base_dir, href)
        {
            return Some(p);
        }
    }
    if let Some(html_href) = opf_meta.and_then(|m| m.cover_html_href.as_deref()) {
        if let Some((html_path, html_bytes)) =
            find_text_entry(text_entries, lower_text_lookup, opf_base_dir, html_href)
        {
            let html = String::from_utf8_lossy(html_bytes);
            if let Some(src) = extract_first_img_src(&html) {
                let dir = dir_of(html_path);
                if let Some(p) =
                    find_image_file_path(saved_image_paths, lower_image_lookup, &dir, &src)
                {
                    return Some(p);
                }
            }
        }
    }
    if let Some(first_href) = opf_meta
        .and_then(|m| m.spine_ids.first().and_then(|id| m.manifest_map.get(id)))
    {
        if let Some((html_path, html_bytes)) =
            find_text_entry(text_entries, lower_text_lookup, opf_base_dir, first_href)
        {
            let html = String::from_utf8_lossy(html_bytes);
            let no_head = RE_HEAD.replace_all(&html, "");
            let plain_len = RE_TAG
                .replace_all(&no_head, "")
                .chars()
                .filter(|c| !c.is_whitespace())
                .count();
            let looks_like_cover = plain_len < 120
                || html_path.to_lowercase().contains("cover")
                || html.to_lowercase().contains("cover");
            if looks_like_cover {
                if let Some(src) = extract_first_img_src(&html) {
                    let dir = dir_of(html_path);
                    if let Some(p) =
                        find_image_file_path(saved_image_paths, lower_image_lookup, &dir, &src)
                    {
                        if is_big(&p) {
                            return Some(p);
                        }
                    }
                }
            }
        }
    }
    let named = saved_image_paths
        .iter()
        .filter(|(k, _)| {
            let file = k.rsplit('/').next().unwrap_or("").to_lowercase();
            (file.contains("cover") || file.contains("표지"))
                && !file.contains("back")
                && !file.contains("inside")
        })
        .min_by_key(|(k, _)| k.rsplit('/').next().unwrap_or("").len())
        .map(|(_, v)| v.clone());
    if named.is_some() {
        return named;
    }
    if let Some(meta) = opf_meta {
        for (_, href) in &meta.manifest {
            if is_image_entry(&href.to_lowercase()) {
                if let Some(p) =
                    find_image_file_path(saved_image_paths, lower_image_lookup, opf_base_dir, href)
                {
                    if is_big(&p) {
                        return Some(p);
                    }
                }
            }
        }
    }
    saved_image_paths
        .values()
        .find(|p| is_big(p))
        .or_else(|| saved_image_paths.values().next())
        .cloned()
}

fn parse_ncx_toc(ncx_bytes: &[u8], ncx_base_dir: &str, out_map: &mut HashMap<String, TocEntry>) {
    let mut reader = Reader::from_reader(ncx_bytes);
    reader.config_mut().trim_text(true);
    let mut buf = Vec::new();
    let mut label_stack: Vec<Option<String>> = Vec::new();
    let mut in_nav_label = false;
    let mut in_text = false;

    loop {
        match reader.read_event_into(&mut buf) {
            Ok(Event::Start(e)) => {
                let tag = local_tag_name(e.name().as_ref());
                match tag.as_str() {
                    "navpoint" => label_stack.push(None),
                    "navlabel" => in_nav_label = true,
                    "text" => {
                        if in_nav_label {
                            in_text = true;
                        }
                    }
                    "content" => {
                        handle_ncx_content(&e, ncx_base_dir, &label_stack, out_map);
                    }
                    _ => {}
                }
            }
            Ok(Event::Empty(e)) => {
                let tag = local_tag_name(e.name().as_ref());
                if tag == "content" {
                    handle_ncx_content(&e, ncx_base_dir, &label_stack, out_map);
                }
            }
            Ok(Event::Text(e)) => {
                if in_text && !label_stack.is_empty() {
                    if let Ok(t) = e.unescape() {
                        let s = t.trim().to_string();
                        if !s.is_empty() {
                            if let Some(last) = label_stack.last_mut() {
                                *last = Some(s);
                            }
                        }
                    }
                }
            }
            Ok(Event::End(e)) => {
                let tag = local_tag_name(e.name().as_ref());
                match tag.as_str() {
                    "text" => in_text = false,
                    "navlabel" => in_nav_label = false,
                    "navpoint" => {
                        label_stack.pop();
                    }
                    _ => {}
                }
            }
            Ok(Event::Eof) | Err(_) => break,
            _ => {}
        }
        buf.clear();
    }
}

fn handle_ncx_content(
    e: &quick_xml::events::BytesStart<'_>,
    ncx_base_dir: &str,
    label_stack: &[Option<String>],
    out_map: &mut HashMap<String, TocEntry>,
) {
    let label = match label_stack.last().and_then(|o| o.as_ref()) {
        Some(l) if !l.is_empty() => l.clone(),
        _ => return,
    };
    let depth = label_stack.len().saturating_sub(1) as u32;
    for attr in e.attributes().flatten() {
        if local_tag_name(attr.key.as_ref()) == "src" {
            if let Ok(v) = attr.unescape_value() {
                let clean = v.split('#').next().unwrap_or("").split('?').next().unwrap_or("");
                let decoded = url_decode(clean);
                let resolved = resolve_zip_path(ncx_base_dir, &decoded)
                    .trim_start_matches('/')
                    .to_lowercase();
                if !resolved.is_empty() && !out_map.contains_key(&resolved) {
                    out_map.insert(resolved, TocEntry { title: label.clone(), depth });
                }
            }
        }
    }
}

fn parse_nav_toc(nav_html: &str, nav_base_dir: &str, out_map: &mut HashMap<String, TocEntry>) {
    let nav_block = RE_NAV_BLOCK
        .captures(nav_html)
        .and_then(|c| c.get(1))
        .map(|m| m.as_str())
        .unwrap_or(nav_html);

    let mut list_depth: usize = 0;
    for caps in RE_NAV_TOKEN.captures_iter(nav_block) {
        if let Some(list_tag) = caps.get(1) {
            if list_tag.as_str().starts_with('/') {
                list_depth = list_depth.saturating_sub(1);
            } else {
                list_depth += 1;
            }
        } else if let (Some(href_m), Some(label_m)) = (caps.get(2), caps.get(3)) {
            let clean = href_m
                .as_str()
                .split('#')
                .next()
                .unwrap_or("")
                .split('?')
                .next()
                .unwrap_or("")
                .trim();
            let stripped = RE_TAG.replace_all(label_m.as_str(), "");
            let label = decode_html_entities(&stripped).trim().to_string();
            let depth = list_depth.saturating_sub(1) as u32;
            if !clean.is_empty() && !label.is_empty() {
                let decoded = url_decode(clean);
                let resolved = resolve_zip_path(nav_base_dir, &decoded)
                    .trim_start_matches('/')
                    .to_lowercase();
                if !resolved.is_empty() && !out_map.contains_key(&resolved) {
                    out_map.insert(resolved, TocEntry { title: label, depth });
                }
            }
        }
    }
}

fn resolve_toc_entry(toc_entries: &HashMap<String, TocEntry>, entry_path: &str) -> Option<TocEntry> {
    let norm = entry_path.trim_start_matches('/').to_lowercase();
    if let Some(t) = toc_entries.get(&norm) {
        return Some(t.clone());
    }
    let decoded = url_decode(&norm);
    if let Some(t) = toc_entries.get(&decoded) {
        return Some(t.clone());
    }
    let file_only = decoded.rsplit('/').next().unwrap_or("");
    toc_entries
        .iter()
        .find(|(k, _)| k.rsplit('/').next().unwrap_or("") == file_only)
        .map(|(_, v)| v.clone())
}

fn extract_html_heading_with_depth(html: &str) -> Option<(String, u32)> {
    let caps = RE_HEADING.captures(html)?;
    let level = caps.get(1)?.as_str().parse::<u32>().unwrap_or(1).saturating_sub(1).min(2);
    let inner = RE_TAG.replace_all(caps.get(2)?.as_str(), "");
    let decoded = decode_html_entities(&inner);
    let compact = RE_SPACES.replace_all(decoded.trim(), " ");
    let trimmed: String = compact.chars().take(80).collect();
    if trimmed.is_empty() {
        None
    } else {
        Some((trimmed, level))
    }
}

fn parse_css_style_hints(text_entries: &HashMap<String, Vec<u8>>) -> HashMap<String, CssHint> {
    let mut hints: HashMap<String, CssHint> = HashMap::new();
    for (name, bytes) in text_entries {
        if !name.to_lowercase().ends_with(".css") {
            continue;
        }
        let css = String::from_utf8_lossy(bytes);
        let clean = RE_CSS_COMMENT.replace_all(&css, "");
        for caps in RE_CSS_RULE.captures_iter(&clean) {
            let selectors = &caps[1];
            let decls = &caps[2];
            let hint = parse_css_declarations(decls);
            if hint.align.is_none()
                && hint.float_side.is_none()
                && hint.width_percent.is_none()
                && hint.width_px.is_none()
            {
                continue;
            }
            for raw_sel in selectors.split(',') {
                let sel = raw_sel.trim().to_lowercase();
                if let Some(c) = RE_CSS_SEL.captures(&sel) {
                    let key = c[1].to_string();
                    let entry = hints.entry(key).or_default();
                    if hint.align.is_some() {
                        entry.align = hint.align;
                    }
                    if hint.float_side.is_some() {
                        entry.float_side = hint.float_side;
                    }
                    if hint.width_percent.is_some() {
                        entry.width_percent = hint.width_percent;
                    }
                    if hint.width_px.is_some() {
                        entry.width_px = hint.width_px;
                    }
                }
            }
        }
    }
    hints
}

fn parse_css_declarations(decls: &str) -> CssHint {
    let mut hint = CssHint::default();
    for raw_prop in decls.split(';') {
        let Some((k_raw, v_raw)) = raw_prop.split_once(':') else {
            continue;
        };
        let key = k_raw.trim().to_lowercase();
        let val = v_raw.replace("!important", "").trim().to_lowercase();
        match key.as_str() {
            "float" => {
                if val.starts_with("left") {
                    hint.float_side = Some(ImgAlign::Left);
                    hint.align = Some(ImgAlign::Left);
                } else if val.starts_with("right") {
                    hint.float_side = Some(ImgAlign::Right);
                    hint.align = Some(ImgAlign::Right);
                }
            }
            "text-align" => {
                if val.starts_with("center") {
                    hint.align = Some(ImgAlign::Center);
                } else if val.starts_with("left") {
                    hint.align = Some(ImgAlign::Left);
                } else if val.starts_with("right") {
                    hint.align = Some(ImgAlign::Right);
                }
            }
            "width" | "max-width" => {
                if let Some(pct) = val.strip_suffix('%') {
                    if let Ok(n) = pct.trim().parse::<f32>() {
                        hint.width_percent = Some((n as u32).clamp(5, 100));
                    }
                } else if let Some(px) = val.strip_suffix("px") {
                    if let Ok(n) = px.trim().parse::<f32>() {
                        hint.width_px = Some((n as u32).clamp(12, 2400));
                    }
                }
            }
            _ => {}
        }
    }
    hint
}

fn extract_hint_from_attrs(tag_attrs: &str, css_hints: &HashMap<String, CssHint>) -> CssHint {
    let mut out = CssHint::default();
    let merge = |dst: &mut CssHint, src: &CssHint| {
        if src.align.is_some() {
            dst.align = src.align;
        }
        if src.float_side.is_some() {
            dst.float_side = src.float_side;
        }
        if src.width_percent.is_some() {
            dst.width_percent = src.width_percent;
        }
        if src.width_px.is_some() {
            dst.width_px = src.width_px;
        }
    };

    if let Some(caps) = RE_CLASS_ATTR.captures(tag_attrs) {
        for cls in caps[1].split_whitespace() {
            let lower = cls.to_lowercase();
            if let Some(h) = css_hints.get(&format!(".{lower}")) {
                merge(&mut out, h);
            }
            if lower.contains("float-left") || lower == "floatleft" || lower == "alignleft" {
                out.float_side = Some(ImgAlign::Left);
                out.align = Some(ImgAlign::Left);
            } else if lower.contains("float-right") || lower == "floatright" || lower == "alignright" {
                out.float_side = Some(ImgAlign::Right);
                out.align = Some(ImgAlign::Right);
            } else if lower.contains("center") && out.align.is_none() {
                out.align = Some(ImgAlign::Center);
            }
        }
    }
    if let Some(caps) = RE_ID_ATTR.captures(tag_attrs) {
        let lower = caps[1].trim().to_lowercase();
        if let Some(h) = css_hints.get(&format!("#{lower}")) {
            merge(&mut out, h);
        }
    }
    if let Some(caps) = RE_STYLE_ATTR.captures(tag_attrs) {
        let h = parse_css_declarations(&caps[1]);
        merge(&mut out, &h);
    }
    if let Some(caps) = RE_WIDTH_ATTR.captures(tag_attrs) {
        let w = caps[1].trim().to_lowercase();
        if let Some(pct) = w.strip_suffix('%') {
            if let Ok(n) = pct.trim().parse::<f32>() {
                out.width_percent = Some((n as u32).clamp(5, 100));
            }
        } else if let Some(px) = w.strip_suffix("px") {
            if let Ok(n) = px.trim().parse::<f32>() {
                out.width_px = Some((n as u32).clamp(12, 2400));
            }
        } else if let Ok(n) = w.parse::<f32>() {
            out.width_px = Some((n as u32).clamp(12, 2400));
        }
    }
    out
}

fn strip_html_to_paragraphs<F>(
    html: &str,
    css_hints: &HashMap<String, CssHint>,
    resolve_image_path: F,
) -> String
where
    F: Fn(&str) -> Option<String>,
{
    let body_cow = match RE_BODY.captures(html).and_then(|c| c.get(1)) {
        Some(m) => std::borrow::Cow::Borrowed(m.as_str()),
        None => RE_HEAD.replace_all(html, ""),
    };
    let body = body_cow.as_ref();

    let mut with_images = String::with_capacity(body.len());
    let mut last_end = 0usize;
    let mut last_emitted: Option<String> = None;

    for caps in RE_IMG_TAG.captures_iter(body) {
        let m = caps.get(0).unwrap();
        with_images.push_str(&body[last_end..m.start()]);
        last_end = m.end();

        let img_attrs = caps.get(1).map(|x| x.as_str()).unwrap_or("");
        let raw_src = caps.get(2).map(|x| x.as_str()).unwrap_or("");
        if let Some(local_path) = resolve_image_path(raw_src) {
            if last_emitted.as_deref() != Some(local_path.as_str()) {
                last_emitted = Some(local_path.clone());
                let win_start = floor_char_boundary(body, m.start().saturating_sub(260));
                let prefix = &body[win_start..m.start()];
                let parent_attrs = RE_OPEN_BLOCK
                    .captures(prefix)
                    .and_then(|c| c.get(1))
                    .map(|x| x.as_str())
                    .unwrap_or("");
                let parent_hint = extract_hint_from_attrs(parent_attrs, css_hints);
                let img_hint = extract_hint_from_attrs(img_attrs, css_hints);
                let is_cover = img_attrs.to_lowercase().contains("cover")
                    || parent_attrs.to_lowercase().contains("cover");
                let float_side = img_hint.float_side.or(parent_hint.float_side);
                let align = float_side
                    .or(img_hint.align)
                    .or(parent_hint.align)
                    .unwrap_or(ImgAlign::Center);
                let width_percent = img_hint.width_percent.or(parent_hint.width_percent);
                let width_px = img_hint.width_px.or(parent_hint.width_px);

                let mut parts = vec![local_path];
                if align != ImgAlign::Center {
                    parts.push(format!("align={}", align.as_str()));
                }
                if let Some(f) = float_side {
                    parts.push(format!("float={}", f.as_str()));
                }
                if let Some(w) = width_percent {
                    parts.push(format!("w={w}"));
                }
                if let Some(px) = width_px {
                    parts.push(format!("px={px}"));
                }
                if is_cover {
                    parts.push("cover=1".to_string());
                }
                with_images.push_str("\n\n[[IMG:");
                with_images.push_str(&parts.join("|"));
                with_images.push_str("]]\n\n");
            }
        }
    }
    with_images.push_str(&body[last_end..]);

    let s1 = RE_SCRIPT.replace_all(&with_images, "");
    let s2 = RE_STYLE.replace_all(&s1, "");
    let s3 = RE_RT.replace_all(&s2, "");
    let s4 = RE_RP.replace_all(&s3, "");
    let s5 = RE_BR.replace_all(&s4, "\n");
    let s6 = RE_BLOCK_END.replace_all(&s5, "\n\n");
    let s7 = RE_TAG.replace_all(&s6, "");
    let decoded = decode_html_entities(&s7).replace("\r\n", "\n");
    let s8 = RE_SPACES.replace_all(&decoded, " ");
    let s9 = RE_NEWLINES.replace_all(&s8, "\n\n");

    let raw_paras: Vec<String> = s9
        .split("\n\n")
        .map(|p| p.trim().to_string())
        .filter(|p| !p.is_empty())
        .collect();

    // Pair consecutive float=left + float=right image tokens into a single side-by-side row token
    let mut combined: Vec<String> = Vec::with_capacity(raw_paras.len());
    let mut i = 0;
    while i < raw_paras.len() {
        let cur = &raw_paras[i];
        if cur.starts_with("[[IMG:")
            && cur.ends_with("]]")
            && cur.contains("|float=left")
            && !cur.contains("||")
            && i + 1 < raw_paras.len()
        {
            let next = &raw_paras[i + 1];
            if next.starts_with("[[IMG:")
                && next.ends_with("]]")
                && next.contains("|float=right")
                && !next.contains("||")
            {
                let left_inner = &cur[6..cur.len() - 2];
                let right_inner = &next[6..next.len() - 2];
                combined.push(format!("[[IMG:{left_inner}||{right_inner}]]"));
                i += 2;
                continue;
            }
        }
        combined.push(cur.clone());
        i += 1;
    }
    combined.join("\n\n")
}

fn floor_char_boundary(s: &str, mut idx: usize) -> usize {
    if idx >= s.len() {
        return s.len();
    }
    while idx > 0 && !s.is_char_boundary(idx) {
        idx -= 1;
    }
    idx
}

fn decode_html_entities(text: &str) -> String {
    let basic = text
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&mdash;", "—")
        .replace("&ndash;", "–")
        .replace("&hellip;", "…");
    let hex_done = RE_HEX_ENTITY.replace_all(&basic, |caps: &regex::Captures| {
        u32::from_str_radix(&caps[1], 16)
            .ok()
            .and_then(char::from_u32)
            .map(|c| c.to_string())
            .unwrap_or_else(|| caps[0].to_string())
    });
    RE_DEC_ENTITY
        .replace_all(&hex_done, |caps: &regex::Captures| {
            caps[1]
                .parse::<u32>()
                .ok()
                .and_then(char::from_u32)
                .map(|c| c.to_string())
                .unwrap_or_else(|| caps[0].to_string())
        })
        .into_owned()
}

fn count_words(text: &str) -> u32 {
    text.split_whitespace().count() as u32
}

#[derive(uniffi::Record, Debug, Clone)]
pub struct UnpackedEpubSpine {
    pub root_dir: String,
    pub chapter_paths: Vec<String>,
}

/// Parallel multi-threaded EPUB unpacker using Rayon.
/// Extracts all XHTML, CSS, fonts, images, and SVGs to [output_dir] across all CPU cores
/// and returns the exact OPF spine chapter paths on disk for instant WebView Original CSS rendering.
#[uniffi::export]
pub fn unpack_epub_parallel(epub_path: String, output_dir: String) -> Option<UnpackedEpubSpine> {
    let out_root = Path::new(&output_dir);
    fs::create_dir_all(out_root).ok()?;

    let file = File::open(&epub_path).ok()?;
    let mut archive = zip::ZipArchive::new(file).ok()?;
    let total = archive.len();

    let mut safe_entries: Vec<(usize, String)> = Vec::with_capacity(total);
    let mut lower_name_map: HashMap<String, String> = HashMap::with_capacity(total);
    let mut container_bytes: Option<Vec<u8>> = None;
    let mut opf_candidates: Vec<String> = Vec::new();

    for idx in 0..total {
        let Ok(mut entry) = archive.by_index(idx) else {
            continue;
        };
        if entry.is_dir() {
            continue;
        }
        let raw_name = entry.name().replace('\\', "/");
        let clean = raw_name
            .split('/')
            .filter(|seg| !seg.is_empty() && *seg != ".")
            .collect::<Vec<_>>()
            .join("/");
        if clean.is_empty()
            || clean.starts_with("__MACOSX/")
            || clean.split('/').any(|seg| seg == "..")
            || entry.size() > 32 * 1024 * 1024
        {
            continue;
        }

        let lower = clean.to_lowercase();
        if lower == "meta-inf/container.xml" {
            let mut buf = Vec::with_capacity(entry.size() as usize);
            if entry.read_to_end(&mut buf).is_ok() {
                container_bytes = Some(buf);
            }
        } else if lower.ends_with(".opf") {
            opf_candidates.push(clean.clone());
        }

        lower_name_map.insert(lower, clean.clone());
        safe_entries.push((idx, clean));
    }

    // Resolve OPF path & parse spine order before parallel extraction
    let opf_rel = container_bytes
        .as_deref()
        .and_then(parse_root_file_path)
        .map(|p| p.trim_start_matches('/').to_string())
        .or_else(|| opf_candidates.into_iter().next());

    let opf_base_dir = opf_rel
        .as_deref()
        .and_then(|p| p.rfind('/').map(|i| format!("{}/", &p[..i])))
        .unwrap_or_default();

    let opf_meta = opf_rel.as_deref().and_then(|rel| {
        let matched_name = lower_name_map.get(&rel.to_lowercase())?;
        let mut entry = archive.by_name(matched_name).ok()?;
        let mut buf = Vec::with_capacity(entry.size() as usize);
        entry.read_to_end(&mut buf).ok()?;
        Some(parse_opf(&buf))
    });

    // Pre-create all parent directories once so worker threads never race on create_dir_all
    let mut parent_dirs: std::collections::HashSet<std::path::PathBuf> =
        std::collections::HashSet::new();
    for (_, rel) in &safe_entries {
        if let Some(parent) = out_root.join(rel).parent() {
            parent_dirs.insert(parent.to_path_buf());
        }
    }
    for dir in parent_dirs {
        let _ = fs::create_dir_all(&dir);
    }

    // Drop the initial archive handle before Rayon workers open independent file descriptors
    drop(archive);

    // Parallel extraction across all CPU cores (1 ZipArchive handle per Rayon worker thread)
    safe_entries.into_par_iter().for_each_init(
        || File::open(&epub_path).ok().and_then(|f| zip::ZipArchive::new(f).ok()),
        |worker_zip, (idx, rel)| {
            let Some(zip) = worker_zip.as_mut() else {
                return;
            };
            let Ok(mut entry) = zip.by_index(idx) else {
                return;
            };
            let dest = out_root.join(&rel);
            if let Ok(mut out_file) = File::create(&dest) {
                let _ = std::io::copy(&mut entry, &mut out_file);
            }
        },
    );

    // Build ordered list of unpacked chapter paths matching exact OPF spine order
    let mut chapter_paths: Vec<String> = Vec::new();
    if let Some(meta) = opf_meta.as_ref() {
        for idref in &meta.spine_ids {
            if let Some(href) = meta.manifest_map.get(idref) {
                let clean_href = href
                    .split('#')
                    .next()
                    .unwrap_or(href)
                    .split('?')
                    .next()
                    .unwrap_or(href)
                    .trim();
                let resolved = resolve_zip_path(&opf_base_dir, clean_href);
                let decoded = resolve_zip_path(&opf_base_dir, &url_decode(clean_href));
                let matched = lower_name_map
                    .get(&resolved.to_lowercase())
                    .or_else(|| lower_name_map.get(&decoded.to_lowercase()))
                    .or_else(|| lower_name_map.get(&clean_href.trim_start_matches('/').to_lowercase()));
                if let Some(rel) = matched {
                    let abs = out_root.join(rel);
                    if abs.exists() {
                        chapter_paths.push(abs.to_string_lossy().into_owned());
                    }
                }
            }
        }
    }

    // Fallback if spine was empty: sorted XHTML/HTML files
    if chapter_paths.is_empty() {
        let mut htmls: Vec<&String> = lower_name_map
            .values()
            .filter(|n| {
                let l = n.to_lowercase();
                (l.ends_with(".xhtml") || l.ends_with(".html") || l.ends_with(".htm"))
                    && !l.contains("toc")
                    && !l.contains("nav")
            })
            .collect();
        htmls.sort();
        for rel in htmls {
            let abs = out_root.join(rel);
            if abs.exists() {
                chapter_paths.push(abs.to_string_lossy().into_owned());
            }
        }
    }

    Some(UnpackedEpubSpine {
        root_dir: output_dir,
        chapter_paths,
    })
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct NativeIntegrityTask {
    pub book_id: i64,
    pub fd: i32,
    pub file_path: String,
    pub format: String,
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct NativeIntegrityResult {
    pub book_id: i64,
    pub actual_size: u64,
    pub error_reason: Option<String>,
}

fn verify_epub_file_handle(mut file: File) -> (u64, Option<String>) {
    use std::io::{Seek, SeekFrom};
    let size = file.metadata().map(|m| m.len()).unwrap_or(0);
    if size == 0 {
        return (0, Some("빈 파일(0 바이트)".to_string()));
    }
    let mut header = [0u8; 4];
    if file.seek(SeekFrom::Start(0)).is_err() || file.read(&mut header).unwrap_or(0) < 2 {
        return (size, Some("EPUB 파일 읽기 실패".to_string()));
    }
    if header[0] != b'P' || header[1] != b'K' {
        return (size, Some("EPUB ZIP 헤더 손상 (PK 시그니처 없음)".to_string()));
    }
    let _ = file.seek(SeekFrom::Start(0));
    let mut archive = match ZipArchive::new(file) {
        Ok(a) => a,
        Err(e) => return (size, Some(format!("EPUB ZIP 구조 손상: {}", e))),
    };
    let total = archive.len();
    if total == 0 {
        return (size, Some("EPUB 내부 엔트리가 비어 있음".to_string()));
    }
    let mut has_structure = false;
    let mut checked_streams = 0usize;
    let mut buf = [0u8; 8192];
    for idx in 0..total {
        let mut entry = match archive.by_index(idx) {
            Ok(e) => e,
            Err(e) => return (size, Some(format!("EPUB 엔트리 손상(#{}): {}", idx, e))),
        };
        let lower = entry.name().to_lowercase();
        let is_core = lower == "meta-inf/container.xml"
            || lower.ends_with(".opf")
            || lower.ends_with(".xhtml")
            || lower.ends_with(".html")
            || lower.ends_with(".htm");
        if is_core {
            has_structure = true;
            if !entry.is_dir() && entry.size() > 0 && checked_streams < 16 {
                loop {
                    match entry.read(&mut buf) {
                        Ok(0) => break,
                        Ok(_) => {}
                        Err(e) => {
                            return (
                                size,
                                Some(format!("EPUB 압축 스트림/CRC 손상({}): {}", entry.name(), e)),
                            );
                        }
                    }
                }
                checked_streams += 1;
            }
        }
    }
    if !has_structure {
        return (size, Some("EPUB 필수 구조(container.xml/OPF/HTML) 누락".to_string()));
    }
    (size, None)
}

/// Reads into `buf` in a loop until `buf` is full or true EOF (0 bytes) is reached,
/// preventing POSIX/FUSE/SAF short-read false positives on Android `content://` FDs.
fn read_up_to(file: &mut File, buf: &mut [u8]) -> usize {
    let mut total = 0usize;
    while total < buf.len() {
        match file.read(&mut buf[total..]) {
            Ok(0) => break,
            Ok(k) => total += k,
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
            Err(_) => break,
        }
    }
    total
}

fn verify_pdf_file_handle(mut file: File) -> (u64, Option<String>) {
    use std::io::{Seek, SeekFrom};
    // Prefer lseek(SEEK_END) over fstat metadata: Android SAF/FUSE FDs can cache stale st_size after overwrite
    let size = file
        .seek(SeekFrom::End(0))
        .ok()
        .filter(|&s| s > 0)
        .unwrap_or_else(|| file.metadata().map(|m| m.len()).unwrap_or(0));
    if size < 16 {
        return (size, Some("빈 파일 또는 너무 작은 PDF".to_string()));
    }
    let mut header = [0u8; 1024];
    if file.seek(SeekFrom::Start(0)).is_err() {
        return (size, Some("PDF 헤더 탐색 실패".to_string()));
    }
    let hdr_n = read_up_to(&mut file, &mut header);
    if hdr_n < 5 {
        return (size, Some("PDF 헤더 읽기 실패".to_string()));
    }
    // PDF spec allows %PDF- header anywhere within the first 1024 bytes
    let has_pdf_header = header[..hdr_n].windows(5).any(|w| w == b"%PDF-");
    if !has_pdf_header {
        return (size, Some("PDF 헤더 손상 (%PDF- 시그니처 없음)".to_string()));
    }
    // Check trailing 32KB for %%EOF marker using short-read-safe loop
    let tail_len = size.min(32768);
    let tail_start = size.saturating_sub(tail_len);
    if file.seek(SeekFrom::Start(tail_start)).is_err() {
        return (size, Some("PDF 끝부분 탐색 실패".to_string()));
    }
    let mut tail = vec![0u8; tail_len as usize];
    let n = read_up_to(&mut file, &mut tail);
    let tail_slice = &tail[..n];
    let has_eof = tail_slice.windows(5).any(|w| w == b"%%EOF");
    if !has_eof {
        return (size, Some("PDF 끝부분 손상 (%%EOF 마커 누락)".to_string()));
    }
    (size, None)
}

fn verify_text_file_handle(mut file: File) -> (u64, Option<String>) {
    use std::io::{Seek, SeekFrom};
    let size = file
        .seek(SeekFrom::End(0))
        .ok()
        .filter(|&s| s > 0)
        .unwrap_or_else(|| file.metadata().map(|m| m.len()).unwrap_or(0));
    if size == 0 {
        return (0, Some("텍스트 파일이 비어 있음".to_string()));
    }
    let _ = file.seek(SeekFrom::Start(0));
    let sample_len = size.min(8192) as usize;
    let mut sample = vec![0u8; sample_len];
    let n = read_up_to(&mut file, &mut sample);
    if n == 0 {
        return (size, Some("텍스트 파일 읽기 실패".to_string()));
    }
    let nul_count = sample[..n].iter().filter(|&&b| b == 0).count();
    if nul_count > n / 4 {
        return (size, Some("텍스트 파일 바이너리 손상 (NUL 바이트 과다)".to_string()));
    }
    (size, None)
}

fn verify_file_handle_by_format(file: File, format: &str) -> (u64, Option<String>) {
    match format.to_lowercase().as_str() {
        "epub" => verify_epub_file_handle(file),
        "pdf" => verify_pdf_file_handle(file),
        "txt" | "md" => verify_text_file_handle(file),
        _ => {
            let size = file.metadata().map(|m| m.len()).unwrap_or(0);
            if size == 0 {
                (0, Some("빈 파일(0 바이트)".to_string()))
            } else {
                (size, None)
            }
        }
    }
}

/// Multi-threaded (Rayon) zero-copy batch book integrity verifier.
/// Accepts either detached Unix file descriptors (for SAF/SD card content:// URIs with zero copying)
/// or direct disk paths, and verifies all books in parallel across all CPU cores.
#[uniffi::export]
pub fn verify_books_batch_native(tasks: Vec<NativeIntegrityTask>) -> Vec<NativeIntegrityResult> {
    tasks
        .into_par_iter()
        .map(|task| {
            let file_opt: Option<File> = if task.fd >= 0 {
                #[cfg(unix)]
                unsafe {
                    use std::os::unix::io::FromRawFd;
                    Some(File::from_raw_fd(task.fd))
                }
                #[cfg(not(unix))]
                {
                    File::open(&task.file_path).ok()
                }
            } else if !task.file_path.is_empty() {
                File::open(&task.file_path).ok()
            } else {
                None
            };

            let Some(file) = file_opt else {
                return NativeIntegrityResult {
                    book_id: task.book_id,
                    actual_size: 0,
                    error_reason: Some("원본 파일이 삭제되었거나 접근 권한이 없습니다".to_string()),
                };
            };

            let (actual_size, error_reason) = verify_file_handle_by_format(file, &task.format);
            NativeIntegrityResult {
                book_id: task.book_id,
                actual_size,
                error_reason,
            }
        })
        .collect()
}

/// Fast native single-file integrity verifier for SFTP downloads/uploads.
#[uniffi::export]
pub fn verify_book_file_native(file_path: String, format: String) -> Option<String> {
    let file = match File::open(&file_path) {
        Ok(f) => f,
        Err(e) => return Some(format!("파일 열기 실패: {}", e)),
    };
    let (_, err) = verify_file_handle_by_format(file, &format);
    err
}

/// Native Rust EPUB ZIP salvage/repack utility for partially damaged EPUB archives.
#[uniffi::export]
pub fn salvage_epub_native(src_path: String, out_path: String) -> bool {
    let Ok(src_file) = File::open(&src_path) else {
        return false;
    };
    let Ok(mut archive) = ZipArchive::new(src_file) else {
        return false;
    };
    let Ok(out_file) = File::create(&out_path) else {
        return false;
    };
    let mut writer = zip::ZipWriter::new(out_file);
    let mut seen = std::collections::HashSet::new();
    let mut salvaged = 0usize;

    for idx in 0..archive.len() {
        let Ok(mut entry) = archive.by_index(idx) else {
            continue;
        };
        let name = entry.name().to_string();
        if entry.is_dir() || !seen.insert(name.clone()) {
            continue;
        }
        let mut data = Vec::new();
        if entry.read_to_end(&mut data).is_err() {
            continue;
        }
        let method = if name == "mimetype" {
            zip::CompressionMethod::Stored
        } else {
            zip::CompressionMethod::Deflated
        };
        let opts = zip::write::SimpleFileOptions::default().compression_method(method);
        if writer.start_file(&name, opts).is_ok() && std::io::Write::write_all(&mut writer, &data).is_ok() {
            salvaged += 1;
        }
    }

    if writer.finish().is_err() || salvaged == 0 {
        let _ = fs::remove_file(&out_path);
        return false;
    }

    // Verify the salvaged archive passes deep integrity check
    let ok = File::open(&out_path)
        .map(|f| verify_epub_file_handle(f).1.is_none())
        .unwrap_or(false);
    if !ok {
        let _ = fs::remove_file(&out_path);
    }
    ok
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct NativeSalvageTask {
    pub task_id: i64,
    pub src_path: String,
    pub out_path: String,
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct NativeSalvageResult {
    pub task_id: i64,
    pub success: bool,
    pub output_size: i64,
}

/// Multi-threaded (Rayon) batch EPUB salvage/repack across all CPU cores.
#[uniffi::export]
pub fn salvage_epubs_batch_native(tasks: Vec<NativeSalvageTask>) -> Vec<NativeSalvageResult> {
    tasks
        .into_par_iter()
        .map(|task| {
            let ok = salvage_epub_native(task.src_path, task.out_path.clone());
            let out_size = if ok {
                fs::metadata(&task.out_path).map(|m| m.len() as i64).unwrap_or(0)
            } else {
                0
            };
            NativeSalvageResult {
                task_id: task.task_id,
                success: ok && out_size > 0,
                output_size: out_size,
            }
        })
        .collect()
}

// =============================================================================
// High-speed native SHA-256 + Quick-Hash (FIPS 180-4, zero extra dependencies)
// =============================================================================

const QUICK_HASH_CHUNK_LEN: usize = 65_536; // 64 KiB head + 64 KiB tail

struct Sha256 {
    state: [u32; 8],
    buf: [u8; 64],
    buf_len: usize,
    total_len: u64,
}

impl Sha256 {
    const K: [u32; 64] = [
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
        0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
        0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
        0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
    ];

    fn new() -> Self {
        Self {
            state: [
                0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
                0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
            ],
            buf: [0u8; 64],
            buf_len: 0,
            total_len: 0,
        }
    }

    fn compress(state: &mut [u32; 8], block: &[u8; 64]) {
        let mut w = [0u32; 64];
        for i in 0..16 {
            w[i] = u32::from_be_bytes([
                block[i * 4],
                block[i * 4 + 1],
                block[i * 4 + 2],
                block[i * 4 + 3],
            ]);
        }
        for i in 16..64 {
            let s0 = w[i - 15].rotate_right(7) ^ w[i - 15].rotate_right(18) ^ (w[i - 15] >> 3);
            let s1 = w[i - 2].rotate_right(17) ^ w[i - 2].rotate_right(19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16].wrapping_add(s0).wrapping_add(w[i - 7]).wrapping_add(s1);
        }

        let [mut a, mut b, mut c, mut d, mut e, mut f, mut g, mut h] = *state;
        for i in 0..64 {
            let s1 = e.rotate_right(6) ^ e.rotate_right(11) ^ e.rotate_right(25);
            let ch = (e & f) ^ ((!e) & g);
            let temp1 = h
                .wrapping_add(s1)
                .wrapping_add(ch)
                .wrapping_add(Self::K[i])
                .wrapping_add(w[i]);
            let s0 = a.rotate_right(2) ^ a.rotate_right(13) ^ a.rotate_right(22);
            let maj = (a & b) ^ (a & c) ^ (b & c);
            let temp2 = s0.wrapping_add(maj);

            h = g;
            g = f;
            f = e;
            e = d.wrapping_add(temp1);
            d = c;
            c = b;
            b = a;
            a = temp1.wrapping_add(temp2);
        }

        state[0] = state[0].wrapping_add(a);
        state[1] = state[1].wrapping_add(b);
        state[2] = state[2].wrapping_add(c);
        state[3] = state[3].wrapping_add(d);
        state[4] = state[4].wrapping_add(e);
        state[5] = state[5].wrapping_add(f);
        state[6] = state[6].wrapping_add(g);
        state[7] = state[7].wrapping_add(h);
    }

    fn update(&mut self, mut data: &[u8]) {
        self.total_len = self.total_len.wrapping_add(data.len() as u64);
        if self.buf_len > 0 {
            let need = 64 - self.buf_len;
            if data.len() < need {
                self.buf[self.buf_len..self.buf_len + data.len()].copy_from_slice(data);
                self.buf_len += data.len();
                return;
            }
            self.buf[self.buf_len..64].copy_from_slice(&data[..need]);
            let block = self.buf;
            Self::compress(&mut self.state, &block);
            self.buf_len = 0;
            data = &data[need..];
        }
        while data.len() >= 64 {
            let mut block = [0u8; 64];
            block.copy_from_slice(&data[..64]);
            Self::compress(&mut self.state, &block);
            data = &data[64..];
        }
        if !data.is_empty() {
            self.buf[..data.len()].copy_from_slice(data);
            self.buf_len = data.len();
        }
    }

    fn finalize_hex(mut self) -> String {
        let bit_len = self.total_len.wrapping_mul(8);
        self.buf[self.buf_len] = 0x80;
        self.buf_len += 1;
        if self.buf_len > 56 {
            for b in &mut self.buf[self.buf_len..64] {
                *b = 0;
            }
            let block = self.buf;
            Self::compress(&mut self.state, &block);
            self.buf_len = 0;
        }
        for b in &mut self.buf[self.buf_len..56] {
            *b = 0;
        }
        self.buf[56..64].copy_from_slice(&bit_len.to_be_bytes());
        let block = self.buf;
        Self::compress(&mut self.state, &block);

        const HEX: &[u8; 16] = b"0123456789abcdef";
        let mut out = String::with_capacity(64);
        for word in self.state {
            for byte in word.to_be_bytes() {
                out.push(HEX[(byte >> 4) as usize] as char);
                out.push(HEX[(byte & 0x0f) as usize] as char);
            }
        }
        out
    }
}

fn compute_quick_hash_from_slices(file_size: u64, head: &[u8], tail: &[u8]) -> String {
    let mut hasher = Sha256::new();
    let prefix = format!("q1:{}:", file_size);
    hasher.update(prefix.as_bytes());
    hasher.update(head);
    if !tail.is_empty() {
        hasher.update(tail);
    }
    hasher.finalize_hex()
}

fn compute_file_hashes_handle(
    mut file: File,
    compute_full_hash: bool,
) -> (u64, Option<String>, Option<String>) {
    use std::io::{Seek, SeekFrom};

    if !compute_full_hash {
        let size = file
            .seek(SeekFrom::End(0))
            .ok()
            .filter(|&s| s > 0)
            .unwrap_or_else(|| file.metadata().map(|m| m.len()).unwrap_or(0));
        if size == 0 {
            return (0, None, None);
        }
        if file.seek(SeekFrom::Start(0)).is_err() {
            return (size, None, None);
        }
        if size <= (QUICK_HASH_CHUNK_LEN as u64) * 2 {
            let mut all = vec![0u8; size as usize];
            let n = read_up_to(&mut file, &mut all);
            if n as u64 != size {
                return (n as u64, None, None);
            }
            let qh = compute_quick_hash_from_slices(size, &all, &[]);
            let mut full = Sha256::new();
            full.update(&all);
            return (size, Some(qh), Some(full.finalize_hex()));
        } else {
            let mut head = vec![0u8; QUICK_HASH_CHUNK_LEN];
            let hn = read_up_to(&mut file, &mut head);
            if hn != QUICK_HASH_CHUNK_LEN {
                return (size, None, None);
            }
            if file
                .seek(SeekFrom::Start(size - QUICK_HASH_CHUNK_LEN as u64))
                .is_err()
            {
                return (size, None, None);
            }
            let mut tail = vec![0u8; QUICK_HASH_CHUNK_LEN];
            let tn = read_up_to(&mut file, &mut tail);
            if tn != QUICK_HASH_CHUNK_LEN {
                return (size, None, None);
            }
            let qh = compute_quick_hash_from_slices(size, &head, &tail);
            return (size, Some(qh), None);
        }
    }

    // Single streaming pass: computes full SHA-256 AND exact quick_hash (q1:<size>:head64k+tail64k)
    let _ = file.seek(SeekFrom::Start(0));
    let mut full_hasher = Sha256::new();
    let mut head_buf: Vec<u8> = Vec::with_capacity(QUICK_HASH_CHUNK_LEN * 2);
    let mut tail_ring = vec![0u8; QUICK_HASH_CHUNK_LEN];
    let mut tail_pos = 0usize;
    let mut total_size = 0u64;
    let mut buf = [0u8; 65_536];

    loop {
        match file.read(&mut buf) {
            Ok(0) => break,
            Ok(n) => {
                let slice = &buf[..n];
                full_hasher.update(slice);

                // Keep up to 128 KiB from start so files <= 128 KiB hash whole content for quick_hash
                if head_buf.len() < QUICK_HASH_CHUNK_LEN * 2 {
                    let take = (QUICK_HASH_CHUNK_LEN * 2 - head_buf.len()).min(n);
                    head_buf.extend_from_slice(&slice[..take]);
                }

                // Maintain circular buffer of the last 64 KiB
                if n >= QUICK_HASH_CHUNK_LEN {
                    tail_ring.copy_from_slice(&slice[n - QUICK_HASH_CHUNK_LEN..]);
                    tail_pos = 0;
                } else {
                    let first_part = (QUICK_HASH_CHUNK_LEN - tail_pos).min(n);
                    tail_ring[tail_pos..tail_pos + first_part].copy_from_slice(&slice[..first_part]);
                    let rem = n - first_part;
                    if rem > 0 {
                        tail_ring[..rem].copy_from_slice(&slice[first_part..]);
                    }
                    tail_pos = (tail_pos + n) % QUICK_HASH_CHUNK_LEN;
                }

                total_size += n as u64;
            }
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
            Err(_) => return (total_size, None, None),
        }
    }

    if total_size == 0 {
        return (0, None, None);
    }

    let content_hash = full_hasher.finalize_hex();
    let quick_hash = if total_size <= (QUICK_HASH_CHUNK_LEN as u64) * 2 {
        compute_quick_hash_from_slices(total_size, &head_buf[..total_size as usize], &[])
    } else {
        let mut ordered_tail = Vec::with_capacity(QUICK_HASH_CHUNK_LEN);
        ordered_tail.extend_from_slice(&tail_ring[tail_pos..]);
        ordered_tail.extend_from_slice(&tail_ring[..tail_pos]);
        compute_quick_hash_from_slices(total_size, &head_buf[..QUICK_HASH_CHUNK_LEN], &ordered_tail)
    };

    (total_size, Some(quick_hash), Some(content_hash))
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct NativeHashTask {
    pub task_id: i64,
    pub fd: i32,
    pub file_path: String,
    pub compute_full_hash: bool,
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct NativeHashResult {
    pub task_id: i64,
    pub file_size: u64,
    pub quick_hash: Option<String>,
    pub content_hash: Option<String>,
}

/// Multi-threaded (Rayon) zero-copy batch file hashing for content-addressable book tracking.
/// Uses the default global Rayon thread pool.
#[uniffi::export]
pub fn hash_books_batch_native(tasks: Vec<NativeHashTask>) -> Vec<NativeHashResult> {
    hash_books_batch_with_threads_native(tasks, 0)
}

/// Multi-threaded (Rayon) zero-copy batch file hashing pinned to `max_threads` parallel workers
/// (0 = use default all-core Rayon pool). Matches SFTP/UI parallel worker settings.
#[uniffi::export]
pub fn hash_books_batch_with_threads_native(
    tasks: Vec<NativeHashTask>,
    max_threads: u32,
) -> Vec<NativeHashResult> {
    let run_par = |items: Vec<NativeHashTask>| -> Vec<NativeHashResult> {
        items
            .into_par_iter()
            .map(|task| {
                let file_opt: Option<File> = if task.fd >= 0 {
                    #[cfg(unix)]
                    unsafe {
                        use std::os::unix::io::FromRawFd;
                        Some(File::from_raw_fd(task.fd))
                    }
                    #[cfg(not(unix))]
                    {
                        File::open(&task.file_path).ok()
                    }
                } else if !task.file_path.is_empty() {
                    File::open(&task.file_path).ok()
                } else {
                    None
                };

                let Some(file) = file_opt else {
                    return NativeHashResult {
                        task_id: task.task_id,
                        file_size: 0,
                        quick_hash: None,
                        content_hash: None,
                    };
                };

                let (file_size, quick_hash, content_hash) =
                    compute_file_hashes_handle(file, task.compute_full_hash);
                NativeHashResult {
                    task_id: task.task_id,
                    file_size,
                    quick_hash,
                    content_hash,
                }
            })
            .collect()
    };

    if max_threads == 0 {
        return run_par(tasks);
    }

    let threads = (max_threads as usize).clamp(1, 16);
    match rayon::ThreadPoolBuilder::new().num_threads(threads).build() {
        Ok(pool) => pool.install(|| run_par(tasks)),
        Err(_) => run_par(tasks),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::Instant;

    #[test]
    fn test_sha256_nist_vectors() {
        assert_eq!(
            Sha256::new().finalize_hex(),
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        );
        let mut h1 = Sha256::new();
        h1.update(b"abc");
        assert_eq!(
            h1.finalize_hex(),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
        let mut h2 = Sha256::new();
        h2.update(b"abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq");
        assert_eq!(
            h2.finalize_hex(),
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1"
        );
    }

    #[test]
    fn test_quick_hash_consistency_between_full_and_fast_modes() {
        let dir = std::env::temp_dir().join("rebook_hash_test");
        let _ = fs::create_dir_all(&dir);
        for (idx, size) in [1024usize, 131_072usize, 131_073usize, 300_000usize].iter().enumerate() {
            let p = dir.join(format!("sample_{idx}.bin"));
            let data: Vec<u8> = (0..*size).map(|i| ((i * 31 + 17) & 0xff) as u8).collect();
            fs::write(&p, &data).unwrap();

            let r_full = hash_books_batch_with_threads_native(vec![NativeHashTask {
                task_id: idx as i64,
                fd: -1,
                file_path: p.to_string_lossy().into_owned(),
                compute_full_hash: true,
            }], 4);
            let r_fast = hash_books_batch_native(vec![NativeHashTask {
                task_id: idx as i64,
                fd: -1,
                file_path: p.to_string_lossy().into_owned(),
                compute_full_hash: false,
            }]);

            assert_eq!(r_full[0].file_size, *size as u64);
            assert_eq!(r_fast[0].file_size, *size as u64);
            assert!(r_full[0].quick_hash.is_some());
            assert!(r_full[0].content_hash.is_some());
            assert_eq!(r_full[0].quick_hash, r_fast[0].quick_hash);

            let mut expected_full = Sha256::new();
            expected_full.update(&data);
            assert_eq!(r_full[0].content_hash.as_deref(), Some(expected_full.finalize_hex().as_str()));
        }
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn benchmark_real_epub_if_present() {
        let epub = "/home/kenonix/gits/rebook/자본주의 사용설명서(EBS 다큐프라임) (EBS 자본주의제작팀) (z-library.sk, 1lib.sk, z-lib.sk).epub";
        if !Path::new(epub).exists() {
            return;
        }
        let t0 = Instant::now();
        let fast = parse_epub_fast(epub.to_string(), "test".to_string()).expect("fast parse failed");
        let fast_ms = t0.elapsed().as_millis();
        println!(
            "FAST parse: {}ms | title='{}' | author='{}' | cover_bytes={}",
            fast_ms,
            fast.title,
            fast.author,
            fast.cover_bytes.as_ref().map(|b| b.len()).unwrap_or(0)
        );
        assert!(fast.cover_bytes.as_ref().map(|b| b.len()).unwrap_or(0) > 10_000);

        let tmp_dir = std::env::temp_dir().join("rebook_rust_bench_imgs");
        let t1 = Instant::now();
        let full = parse_epub_full(
            epub.to_string(),
            tmp_dir.to_string_lossy().into_owned(),
            "test".to_string(),
        )
        .expect("full parse failed");
        let full_ms = t1.elapsed().as_millis();
        let depth0 = full.chapters.iter().filter(|c| !c.title.is_empty() && c.depth == 0).count();
        let depth1 = full.chapters.iter().filter(|c| !c.title.is_empty() && c.depth == 1).count();
        let paired_imgs = full.chapters.iter().filter(|c| c.content.contains("||")).count();
        println!(
            "FULL parse (Rayon): {}ms | chapters={} | depth0={} | depth1={} | paired_float_chapters={} | cover={:?}",
            full_ms,
            full.chapters.len(),
            depth0,
            depth1,
            paired_imgs,
            full.cover_image_path
        );
        assert!(full.chapters.len() >= 100);
        assert!(depth0 >= 5);
        assert!(depth1 >= 25);
        assert!(paired_imgs >= 10);
        let _ = fs::remove_dir_all(&tmp_dir);

        #[cfg(unix)]
        {
            use std::os::unix::io::IntoRawFd;
            let cover_dir = std::env::temp_dir().join("rebook_rust_cover_batch");
            let _ = fs::create_dir_all(&cover_dir);
            let tasks: Vec<NativeCoverTask> = (0..16)
                .map(|i| {
                    let f = File::open(epub).unwrap();
                    NativeCoverTask {
                        book_id: i,
                        fd: f.into_raw_fd(),
                        out_cover_path: cover_dir
                            .join(format!("cover_{i}.jpg"))
                            .to_string_lossy()
                            .into_owned(),
                    }
                })
                .collect();
            let t2 = Instant::now();
            let results = extract_epub_covers_batch(tasks);
            let batch_ms = t2.elapsed().as_millis();
            let ok_count = results.iter().filter(|r| r.cover_path.is_some()).count();
            println!(
                "BATCH cover scan (16 EPUBs via Rayon + FD): {}ms | ok={}/16",
                batch_ms, ok_count
            );
            assert_eq!(ok_count, 16);
            let _ = fs::remove_dir_all(&cover_dir);
        }
    }
}
