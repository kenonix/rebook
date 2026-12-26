package com.rebook.app.data.parser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import com.rebook.app.domain.model.BookFormat
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

enum class EpubImageAlign { LEFT, CENTER, RIGHT }

data class EpubImageSpec(
    val path: String,
    val align: EpubImageAlign = EpubImageAlign.CENTER,
    val widthPercent: Int? = null,
    val widthPx: Int? = null,
    val floatSide: EpubImageAlign? = null,
    val isCover: Boolean = false
)

/**
 * Pure-Kotlin EPUB 2/3 parser using ZipFile (Central Directory) and XmlPullParser.
 * Extracts metadata, accurate embedded cover image, spine order, nested TOC depth,
 * and CSS-aware inline image & paragraph-structured text.
 */
object EpubParser {

    /**
     * Stage-1 fast metadata & cover extraction: reads container.xml, OPF package,
     * and ONLY the exact resolved cover image via ZipFile Central Directory (never
     * truncating after 16 images or relying on arbitrary zip order).
     */
    private fun epubStagingDir(context: Context): File =
        File(context.filesDir, "epub_staging").apply { mkdirs() }

    fun parseMetadataAndCoverFast(
        context: Context,
        inputStream: InputStream,
        cacheKey: String,
        fileName: String,
        fileSizeBytes: Long
    ): FastBookMetadata {
        val fallbackTitle = fileName.substringBeforeLast('.').ifBlank { "Untitled EPUB" }
        val tempZip = File.createTempFile("rebook_fast_", ".epub", epubStagingDir(context))
        var opfMeta: OpfData? = null
        var coverPath: String? = null

        try {
            FileOutputStream(tempZip).use { fos ->
                inputStream.copyTo(fos, bufferSize = 64 * 1024)
            }

            // Fast path: Rust + UniFFI native EPUB metadata & cover parser
            val nativeFast = runCatching {
                uniffi.rebook_core.parseEpubFast(tempZip.absolutePath, fallbackTitle)
            }.getOrNull()
            if (nativeFast != null) {
                val nativeCoverPath = nativeFast.coverBytes?.let {
                    CoverExtractor.saveCoverBytes(context, cacheKey, it)
                }
                return FastBookMetadata(
                    title = nativeFast.title.ifBlank { fallbackTitle },
                    author = nativeFast.author.ifBlank { "Unknown Author" },
                    format = BookFormat.EPUB,
                    fileSizeBytes = fileSizeBytes,
                    estimatedChapters = nativeFast.estimatedChapters.toInt().coerceAtLeast(1),
                    coverPath = nativeCoverPath
                )
            }

            ZipFile(tempZip).use { zip ->
                val allEntries = mutableMapOf<String, ZipEntry>()
                val lowerMap = mutableMapOf<String, String>()
                val entriesEnum = zip.entries()
                while (entriesEnum.hasMoreElements()) {
                    val e = entriesEnum.nextElement()
                    if (!e.isDirectory) {
                        allEntries[e.name] = e
                        lowerMap[e.name.lowercase().trimStart('/')] = e.name
                    }
                }

                fun readZipBytes(baseDir: String, rawHref: String): Pair<String, ByteArray>? {
                    val clean = rawHref.substringBefore('#').substringBefore('?').trim()
                    if (clean.isEmpty()) return null
                    val decoded = runCatching { URLDecoder.decode(clean, "UTF-8") }.getOrDefault(clean)
                    val candidates = listOf(
                        resolveZipPath(baseDir, clean),
                        resolveZipPath(baseDir, decoded),
                        clean.trimStart('/'),
                        decoded.trimStart('/')
                    )
                    for (c in candidates) {
                        val exact = allEntries[c] ?: lowerMap[c.lowercase().trimStart('/')]?.let { allEntries[it] }
                        if (exact != null && exact.size <= 8_000_000L) {
                            val bytes = runCatching { zip.getInputStream(exact).use { it.readBytes() } }.getOrNull()
                            if (bytes != null) return exact.name to bytes
                        }
                    }
                    val fileOnly = decoded.substringAfterLast('/').lowercase()
                    if (fileOnly.isNotBlank()) {
                        val matchedName = allEntries.keys.firstOrNull {
                            it.substringAfterLast('/').equals(fileOnly, ignoreCase = true)
                        }
                        val matched = matchedName?.let { allEntries[it] }
                        if (matched != null && matched.size <= 8_000_000L) {
                            val bytes = runCatching { zip.getInputStream(matched).use { it.readBytes() } }.getOrNull()
                            if (bytes != null) return matched.name to bytes
                        }
                    }
                    return null
                }

                val containerBytes = readZipBytes("", "META-INF/container.xml")?.second
                val opfPath = containerBytes?.let { parseRootFilePath(it) }
                    ?: allEntries.keys.firstOrNull { it.endsWith(".opf", ignoreCase = true) }
                val opfBytes = opfPath?.let { readZipBytes("", it)?.second }
                val opfBaseDir = opfPath?.substringBeforeLast('/', "")?.let {
                    if (it.isEmpty()) "" else "$it/"
                }.orEmpty()

                opfMeta = opfBytes?.let { parseOpf(it) }

                val coverBytes = resolveCoverBytesFromZip(
                    opfMeta = opfMeta,
                    opfBaseDir = opfBaseDir,
                    allEntryNames = allEntries.keys,
                    readEntry = ::readZipBytes
                )
                coverPath = coverBytes?.let { CoverExtractor.saveCoverBytes(context, cacheKey, it) }
            }
        } catch (_: Throwable) {
            // Fall back to filename metadata if EPUB is malformed
        } finally {
            tempZip.delete()
        }

        return FastBookMetadata(
            title = opfMeta?.title?.ifBlank { null } ?: fallbackTitle,
            author = opfMeta?.author?.ifBlank { null } ?: "Unknown Author",
            format = BookFormat.EPUB,
            fileSizeBytes = fileSizeBytes,
            estimatedChapters = (opfMeta?.spineIds?.size ?: 1).coerceAtLeast(1),
            coverPath = coverPath
        )
    }

    const val IMAGE_TOKEN_PREFIX = "[[IMG:"
    const val IMAGE_TOKEN_SUFFIX = "]]"

    fun parseImageToken(raw: String): List<EpubImageSpec> {
        val trimmed = raw.trim()
        if (!trimmed.startsWith(IMAGE_TOKEN_PREFIX) || !trimmed.endsWith(IMAGE_TOKEN_SUFFIX)) {
            return emptyList()
        }
        val inner = trimmed
            .removePrefix(IMAGE_TOKEN_PREFIX)
            .removeSuffix(IMAGE_TOKEN_SUFFIX)
            .trim()
        if (inner.isEmpty()) return emptyList()
        return inner.split("||").mapNotNull { part ->
            val segments = part.trim().split("|")
            val path = segments.firstOrNull()?.trim().orEmpty()
            if (path.isEmpty()) return@mapNotNull null
            var align = EpubImageAlign.CENTER
            var widthPercent: Int? = null
            var widthPx: Int? = null
            var floatSide: EpubImageAlign? = null
            var isCover = false
            segments.drop(1).forEach { kv ->
                val eq = kv.indexOf('=')
                if (eq > 0) {
                    val k = kv.substring(0, eq).trim().lowercase()
                    val v = kv.substring(eq + 1).trim().lowercase()
                    when (k) {
                        "align" -> align = when (v) {
                            "left" -> EpubImageAlign.LEFT
                            "right" -> EpubImageAlign.RIGHT
                            else -> EpubImageAlign.CENTER
                        }
                        "float" -> floatSide = when (v) {
                            "left" -> EpubImageAlign.LEFT
                            "right" -> EpubImageAlign.RIGHT
                            else -> null
                        }
                        "w" -> widthPercent = v.toIntOrNull()?.coerceIn(5, 100)
                        "px" -> widthPx = v.toIntOrNull()?.coerceIn(12, 2400)
                        "cover" -> isCover = (v == "1" || v == "true")
                    }
                }
            }
            EpubImageSpec(
                path = path,
                align = align,
                widthPercent = widthPercent,
                widthPx = widthPx,
                floatSide = floatSide,
                isCover = isCover
            )
        }
    }

    private fun encodeImageSpec(spec: EpubImageSpec): String {
        val parts = mutableListOf(spec.path)
        if (spec.align != EpubImageAlign.CENTER) {
            parts.add("align=${spec.align.name.lowercase()}")
        }
        spec.floatSide?.let { parts.add("float=${it.name.lowercase()}") }
        spec.widthPercent?.let { parts.add("w=$it") }
        spec.widthPx?.let { parts.add("px=$it") }
        if (spec.isCover) parts.add("cover=1")
        return parts.joinToString("|")
    }

    fun parse(
        context: Context,
        inputStream: InputStream,
        cacheKey: String,
        fileName: String,
        fileSizeBytes: Long
    ): ParsedBook {
        val textEntries = mutableMapOf<String, ByteArray>()
        val savedImagePaths = mutableMapOf<String, String>()
        val bookImageDir = imageDirForBook(context, cacheKey)
        // Clean old extracted images for this book to avoid stale/corrupt collisions on re-parse
        bookImageDir.listFiles()?.forEach { it.delete() }

        // Copy EPUB stream to a temp file inside filesDir (never cacheDir, which Android OS can evict mid-read)
        // and read via java.util.zip.ZipFile (Central Directory).
        val tempZip = File.createTempFile("rebook_epub_", ".epub", epubStagingDir(context))
        try {
            FileOutputStream(tempZip).use { fos ->
                inputStream.copyTo(fos, bufferSize = 64 * 1024)
            }
            if (!tempZip.isFile || tempZip.length() == 0L) {
                throw IllegalStateException("EPUB 파일이 비어 있거나(0바이트) 원본을 읽을 수 없습니다.")
            }

            // Fast path: Rust + UniFFI + Rayon multithreaded EPUB parser
            val fallbackTitle = fileName.substringBeforeLast('.').ifBlank { "Untitled EPUB" }
            val nativeFull = runCatching {
                uniffi.rebook_core.parseEpubFull(
                    tempZip.absolutePath,
                    bookImageDir.absolutePath,
                    fallbackTitle
                )
            }.getOrNull()
            if (nativeFull != null && nativeFull.chapters.isNotEmpty()) {
                val coverPath = nativeFull.coverImagePath?.let { resolvedImg ->
                    runCatching { File(resolvedImg).readBytes() }.getOrNull()?.let { bytes ->
                        CoverExtractor.saveCoverBytes(context, cacheKey, bytes)
                    } ?: resolvedImg
                }
                val parsedChapters = nativeFull.chapters.map { ch ->
                    ParsedChapter(
                        index = ch.index.toInt(),
                        title = ch.title,
                        content = ch.content,
                        wordCount = ch.wordCount.toInt(),
                        depth = ch.depth.toInt().coerceIn(0, 3)
                    )
                }
                return ParsedBook(
                    title = nativeFull.title.ifBlank { fallbackTitle },
                    author = nativeFull.author.ifBlank { "Unknown Author" },
                    format = BookFormat.EPUB,
                    fileSizeBytes = fileSizeBytes,
                    chapters = parsedChapters,
                    coverPath = coverPath
                )
            }

            ZipFile(tempZip).use { zip ->
                var imageCounter = 0
                val entriesEnum = zip.entries()
                while (entriesEnum.hasMoreElements()) {
                    val entry = entriesEnum.nextElement()
                    if (entry.isDirectory) continue
                    val name = entry.name
                    val lower = name.lowercase()
                    when {
                        isTextOrXmlEntry(lower) -> {
                            if (entry.size <= 6_000_000L) {
                                zip.getInputStream(entry).use { es ->
                                    textEntries[name] = es.readBytes()
                                }
                            }
                        }
                        isImageEntry(lower) -> {
                            val rawBytes = runCatching {
                                zip.getInputStream(entry).use { es -> es.readBytes() }
                            }.getOrNull() ?: continue
                            if (rawBytes.isEmpty()) continue
                            val outFile = File(bookImageDir, "img_${imageCounter++}.jpg")
                            if (decodeAndSaveCleanImage(rawBytes, outFile)) {
                                savedImagePaths[name] = outFile.absolutePath
                            }
                        }
                    }
                }
            }
        } finally {
            tempZip.delete()
        }

        val lowerLookup = textEntries.keys.associateBy { it.lowercase().trimStart('/') }
        val lowerImageLookup = savedImagePaths.keys.associateBy { it.lowercase().trimStart('/') }

        fun findEntryWithKey(baseDir: String, rawHref: String): Pair<String, ByteArray>? {
            val clean = rawHref.substringBefore('#').substringBefore('?')
            val decoded = runCatching { URLDecoder.decode(clean, "UTF-8") }.getOrDefault(clean)
            val candidates = listOf(
                resolveZipPath(baseDir, clean),
                resolveZipPath(baseDir, decoded),
                clean.trimStart('/'),
                decoded.trimStart('/')
            )
            for (c in candidates) {
                textEntries[c]?.let { return c to it }
                lowerLookup[c.lowercase().trimStart('/')]?.let { key ->
                    textEntries[key]?.let { return key to it }
                }
            }
            val fileNameOnly = decoded.substringAfterLast('/').lowercase()
            if (fileNameOnly.isNotBlank()) {
                val matchedKey = textEntries.keys.firstOrNull {
                    it.substringAfterLast('/').equals(fileNameOnly, ignoreCase = true)
                }
                if (matchedKey != null) return matchedKey to textEntries[matchedKey]!!
            }
            return null
        }

        fun findImageFilePath(baseDir: String, rawSrc: String): String? {
            val clean = rawSrc.substringBefore('#').substringBefore('?').trim()
            if (clean.isEmpty() || clean.startsWith("http://") || clean.startsWith("https://") || clean.startsWith("data:")) {
                return null
            }
            val decoded = runCatching { URLDecoder.decode(clean, "UTF-8") }.getOrDefault(clean)
            val candidates = listOf(
                resolveZipPath(baseDir, clean),
                resolveZipPath(baseDir, decoded),
                clean.trimStart('/'),
                decoded.trimStart('/')
            )
            for (c in candidates) {
                savedImagePaths[c]?.let { return it }
                lowerImageLookup[c.lowercase().trimStart('/')]?.let { key ->
                    savedImagePaths[key]?.let { return it }
                }
            }
            val fileNameOnly = decoded.substringAfterLast('/').lowercase()
            if (fileNameOnly.isNotBlank()) {
                val matchedKey = savedImagePaths.keys.firstOrNull {
                    it.substringAfterLast('/').equals(fileNameOnly, ignoreCase = true)
                }
                if (matchedKey != null) return savedImagePaths[matchedKey]
            }
            return null
        }

        val containerXml = textEntries["META-INF/container.xml"]
            ?: lowerLookup["meta-inf/container.xml"]?.let { textEntries[it] }
        val opfPath = containerXml?.let { parseRootFilePath(it) }
            ?: textEntries.keys.firstOrNull { it.endsWith(".opf", ignoreCase = true) }

        val opfBytes = opfPath?.let { findEntryWithKey("", it)?.second }
        val opfBaseDir = opfPath?.substringBeforeLast('/', "")?.let {
            if (it.isEmpty()) "" else "$it/"
        }.orEmpty()

        var title = fileName.substringBeforeLast('.').ifBlank { "Untitled EPUB" }
        var author = "Unknown Author"
        val manifest = mutableMapOf<String, String>()
        val spineIds = mutableListOf<String>()

        val opfMeta = opfBytes?.let { parseOpf(it) }
        if (opfMeta != null) {
            if (opfMeta.title.isNotBlank()) title = opfMeta.title
            if (opfMeta.author.isNotBlank()) author = opfMeta.author
            manifest.putAll(opfMeta.manifest)
            spineIds.addAll(opfMeta.spineIds)
        }

        // Parse official EPUB Table of Contents (EPUB 3 nav.xhtml + EPUB 2 toc.ncx) with nesting depth
        val tocEntries = mutableMapOf<String, TocEntry>()
        opfMeta?.navHref?.let { navHref ->
            findEntryWithKey(opfBaseDir, navHref)?.let { (navPath, navBytes) ->
                val navDir = navPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
                parseNavToc(navBytes.toString(StandardCharsets.UTF_8), navDir, tocEntries)
            }
        }
        val ncxHref = opfMeta?.ncxHref
            ?: manifest.values.firstOrNull { it.endsWith(".ncx", ignoreCase = true) }
        if (ncxHref != null) {
            findEntryWithKey(opfBaseDir, ncxHref)?.let { (ncxPath, ncxBytes) ->
                val ncxDir = ncxPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
                parseNcxToc(ncxBytes, ncxDir, tocEntries)
            }
        } else {
            textEntries.entries.firstOrNull { it.key.endsWith(".ncx", ignoreCase = true) }?.let { (ncxPath, ncxBytes) ->
                val ncxDir = ncxPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
                parseNcxToc(ncxBytes, ncxDir, tocEntries)
            }
        }

        fun resolveTocEntry(entryPath: String): TocEntry? {
            val norm = entryPath.trimStart('/').lowercase()
            tocEntries[norm]?.let { return it }
            val decoded = runCatching { URLDecoder.decode(norm, "UTF-8") }.getOrDefault(norm)
            tocEntries[decoded]?.let { return it }
            val fileOnly = decoded.substringAfterLast('/')
            return tocEntries.entries.firstOrNull { it.key.substringAfterLast('/') == fileOnly }?.value
        }

        val coverPath = resolveCoverPathFromParsed(
            opfMeta = opfMeta,
            opfBaseDir = opfBaseDir,
            savedImagePaths = savedImagePaths,
            findImageFilePath = ::findImageFilePath,
            findEntryWithKey = ::findEntryWithKey
        )?.let { resolvedLocalImg ->
            // Also refresh CoverExtractor thumbnail so library grid/list immediately reflects the accurate cover
            runCatching { File(resolvedLocalImg).readBytes() }.getOrNull()?.let { bytes ->
                CoverExtractor.saveCoverBytes(context, cacheKey, bytes)
            } ?: resolvedLocalImg
        }

        val cssHints = parseCssStyleHints(textEntries)
        val chapters = mutableListOf<ParsedChapter>()
        val spineHrefs = spineIds.mapNotNull { manifest[it] }

        fun appendHtmlChapters(hrefs: List<String>, useBaseDir: Boolean) {
            hrefs.forEach { href ->
                val found = if (useBaseDir) findEntryWithKey(opfBaseDir, href) else textEntries[href]?.let { href to it }
                if (found == null) return@forEach
                val (entryPath, bytes) = found
                val chapterDir = entryPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
                val html = bytes.toString(StandardCharsets.UTF_8)
                val tocEntry = resolveTocEntry(entryPath)
                val htmlHeading = extractHtmlHeadingWithDepth(html)
                val cleanedText = stripHtmlToParagraphs(html, cssHints) { src ->
                    findImageFilePath(chapterDir, src)
                }
                if (cleanedText.isNotBlank()) {
                    val chapterIdx = chapters.size
                    val resolvedTitle = tocEntry?.title
                        ?: htmlHeading?.first?.takeIf { it.isNotBlank() && !it.equals(title, ignoreCase = true) }
                        ?: ""
                    val resolvedDepth = tocEntry?.depth
                        ?: htmlHeading?.second
                        ?: 0
                    chapters.add(
                        ParsedChapter(
                            index = chapterIdx,
                            title = resolvedTitle,
                            content = cleanedText,
                            wordCount = BookImportDispatcher.countWords(cleanedText),
                            depth = resolvedDepth.coerceIn(0, 3)
                        )
                    )
                }
            }
        }

        if (spineHrefs.isNotEmpty()) {
            appendHtmlChapters(spineHrefs, useBaseDir = true)
        }

        if (chapters.isEmpty()) {
            val htmlKeys = textEntries.keys
                .filter {
                    val l = it.lowercase()
                    l.endsWith(".xhtml") || l.endsWith(".html") || l.endsWith(".htm")
                }
                .sorted()
            appendHtmlChapters(htmlKeys, useBaseDir = false)
        }

        if (chapters.isEmpty()) {
            chapters.add(
                ParsedChapter(
                    index = 0,
                    title = title,
                    content = "이 EPUB 파일에서 읽을 수 있는 본문을 찾지 못했습니다. (DRM 보호 EPUB일 수 있습니다.)",
                    wordCount = 12
                )
            )
        }

        // Preserve exact original EPUB spine order & chapters without arbitrary modification
        return ParsedBook(
            title = title,
            author = author,
            format = BookFormat.EPUB,
            fileSizeBytes = fileSizeBytes,
            chapters = chapters,
            coverPath = coverPath
        )
    }

    private fun decodeAndSaveCleanImage(rawBytes: ByteArray, outFile: File): Boolean {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false

            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 1600) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                ?: return false

            // Composite onto opaque white ARGB_8888 canvas so transparent PNG/WebP or non-standard color profiles render cleanly
            val cleanBitmap = Bitmap.createBitmap(decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(cleanBitmap)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(decoded, 0f, 0f, null)
            decoded.recycle()

            FileOutputStream(outFile).use { fos ->
                cleanBitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            }
            cleanBitmap.recycle()
            outFile.exists() && outFile.length() > 0L
        }.getOrDefault(false)
    }

    private fun imageDirForBook(context: Context, cacheKey: String): File {
        val hash = MessageDigest.getInstance("SHA-1")
            .digest(cacheKey.toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(20)
        return File(File(context.filesDir, "epub_images"), hash).apply { if (!exists()) mkdirs() }
    }

    private fun mergeShortChapters(raw: List<ParsedChapter>): List<ParsedChapter> {
        if (raw.size <= 1) return raw
        val merged = mutableListOf<ParsedChapter>()
        var accTitle: String? = null
        val accContent = StringBuilder()

        fun flush() {
            val text = accContent.toString().trim()
            if (text.isNotEmpty()) {
                val idx = merged.size
                merged.add(
                    ParsedChapter(
                        index = idx,
                        title = accTitle?.ifBlank { null } ?: "Chapter ${idx + 1}",
                        content = text,
                        wordCount = BookImportDispatcher.countWords(text)
                    )
                )
            }
            accTitle = null
            accContent.clear()
        }

        for (ch in raw) {
            val trimmed = ch.content.trim()
            if (trimmed.isEmpty()) continue

            if (accContent.isEmpty()) {
                accTitle = ch.title
                accContent.append(trimmed)
                if (accContent.length >= 600) {
                    flush()
                }
            } else {
                // If accumulated chunk is still very short (< 600 chars), attach next fragment
                if (accContent.length < 600 || trimmed.length < 350) {
                    accContent.append("\n\n")
                    if (ch.title.isNotBlank() && !ch.title.startsWith("Chapter ") && !trimmed.startsWith(ch.title)) {
                        accContent.append(ch.title).append("\n\n")
                    }
                    accContent.append(trimmed)
                    if (accContent.length >= 900) {
                        flush()
                    }
                } else {
                    flush()
                    accTitle = ch.title
                    accContent.append(trimmed)
                    if (accContent.length >= 600) {
                        flush()
                    }
                }
            }
        }
        flush()
        return if (merged.isNotEmpty()) merged else raw
    }

    private fun isTextOrXmlEntry(lowerName: String): Boolean {
        return lowerName.endsWith(".xml") ||
            lowerName.endsWith(".opf") ||
            lowerName.endsWith(".ncx") ||
            lowerName.endsWith(".xhtml") ||
            lowerName.endsWith(".html") ||
            lowerName.endsWith(".htm") ||
            lowerName.endsWith(".css") ||
            lowerName.endsWith(".txt")
    }

    private data class OpfData(
        val title: String,
        val author: String,
        val manifest: LinkedHashMap<String, String>,
        val spineIds: List<String>,
        val coverHref: String?,
        val coverHtmlHref: String? = null,
        val navHref: String? = null,
        val ncxHref: String? = null
    )

    private fun isImageEntry(lowerName: String): Boolean {
        return lowerName.endsWith(".jpg") ||
            lowerName.endsWith(".jpeg") ||
            lowerName.endsWith(".png") ||
            lowerName.endsWith(".webp") ||
            lowerName.endsWith(".gif")
    }

    private fun isHtmlEntry(lowerName: String): Boolean {
        return lowerName.endsWith(".xhtml") || lowerName.endsWith(".html") || lowerName.endsWith(".htm")
    }

    private fun isCoverSizedImage(bytes: ByteArray): Boolean {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        return opts.outWidth >= 120 && opts.outHeight >= 120
    }

    private fun isCoverSizedFile(path: String): Boolean {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        return opts.outWidth >= 120 && opts.outHeight >= 120
    }

    private fun extractFirstImageSrcFromHtml(html: String): String? {
        // Prefer an <img> explicitly marked as cover via id/class, otherwise first <img>/<image>
        val coverImgRegex = Regex(
            "<(?:img|image)[^>]*?(?:id|class)\\s*=\\s*[\"'][^\"']*cover[^\"']*[\"'][^>]*?(?:src|xlink:href|href)\\s*=\\s*[\"']([^\"']+)[\"'][^>]*?>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        coverImgRegex.find(html)?.groupValues?.getOrNull(1)?.let { return it }

        val anyImgRegex = Regex(
            "<(?:img|image)[^>]*?(?:src|xlink:href|href)\\s*=\\s*[\"']([^\"']+)[\"'][^>]*?>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        return anyImgRegex.find(html)?.groupValues?.getOrNull(1)
    }

    private fun resolveCoverBytesFromZip(
        opfMeta: OpfData?,
        opfBaseDir: String,
        allEntryNames: Set<String>,
        readEntry: (baseDir: String, rawHref: String) -> Pair<String, ByteArray>?
    ): ByteArray? {
        fun tryHtmlCover(baseDir: String, htmlHref: String): ByteArray? {
            val (htmlPath, htmlBytes) = readEntry(baseDir, htmlHref) ?: return null
            val html = htmlBytes.toString(StandardCharsets.UTF_8)
            val imgSrc = extractFirstImageSrcFromHtml(html) ?: return null
            val htmlDir = htmlPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
            return readEntry(htmlDir, imgSrc)?.second
        }

        // 1. Official OPF cover image (EPUB3 properties="cover-image" or EPUB2 <meta name="cover">)
        opfMeta?.coverHref?.let { href ->
            readEntry(opfBaseDir, href)?.second?.let { return it }
        }
        // 2. OPF cover HTML page (<guide type="cover"> or <meta name="cover"> pointing to XHTML)
        opfMeta?.coverHtmlHref?.let { htmlHref ->
            tryHtmlCover(opfBaseDir, htmlHref)?.let { return it }
        }
        // 3. First spine HTML page (many Korean/Japanese EPUBs put the cover in page-1.html / cover.xhtml)
        val firstSpineHref = opfMeta?.spineIds?.firstOrNull()?.let { opfMeta.manifest[it] }
        if (firstSpineHref != null) {
            val (htmlPath, htmlBytes) = readEntry(opfBaseDir, firstSpineHref) ?: (null to null)
            if (htmlPath != null && htmlBytes != null) {
                val html = htmlBytes.toString(StandardCharsets.UTF_8)
                val plainTextLen = html
                    .replace(Regex("<head[^>]*>.*?</head>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
                    .replace(Regex("<[^>]+>"), "")
                    .replace(Regex("\\s+"), "")
                    .length
                val looksLikeCoverPage = plainTextLen < 120 ||
                    htmlPath.lowercase().contains("cover") ||
                    html.contains("cover", ignoreCase = true)
                if (looksLikeCoverPage) {
                    val imgSrc = extractFirstImageSrcFromHtml(html)
                    if (imgSrc != null) {
                        val htmlDir = htmlPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
                        readEntry(htmlDir, imgSrc)?.second?.takeIf { isCoverSizedImage(it) }?.let { return it }
                    }
                }
            }
        }
        // 4. Filename heuristic ("cover" or "표지", excluding backcover)
        val imageNames = allEntryNames.filter { isImageEntry(it.lowercase()) }
        val namedCover = imageNames
            .filter {
                val file = it.substringAfterLast('/').lowercase()
                (file.contains("cover") || file.contains("표지")) &&
                    !file.contains("back") && !file.contains("inside")
            }
            .sortedBy { it.substringAfterLast('/').length }
            .firstOrNull()
        if (namedCover != null) {
            readEntry("", namedCover)?.second?.let { return it }
        }
        // 5. Manifest-ordered image fallback (skipping tiny decorative icons < 120x120)
        opfMeta?.manifest?.values?.forEach { href ->
            if (isImageEntry(href.lowercase())) {
                readEntry(opfBaseDir, href)?.second?.takeIf { isCoverSizedImage(it) }?.let { return it }
            }
        }
        // 6. Last resort: any reasonably sized image in the archive
        for (name in imageNames.sorted()) {
            readEntry("", name)?.second?.takeIf { isCoverSizedImage(it) }?.let { return it }
        }
        return null
    }

    private fun resolveCoverPathFromParsed(
        opfMeta: OpfData?,
        opfBaseDir: String,
        savedImagePaths: Map<String, String>,
        findImageFilePath: (baseDir: String, rawSrc: String) -> String?,
        findEntryWithKey: (baseDir: String, rawHref: String) -> Pair<String, ByteArray>?
    ): String? {
        fun tryHtmlCover(baseDir: String, htmlHref: String): String? {
            val (htmlPath, htmlBytes) = findEntryWithKey(baseDir, htmlHref) ?: return null
            val html = htmlBytes.toString(StandardCharsets.UTF_8)
            val imgSrc = extractFirstImageSrcFromHtml(html) ?: return null
            val htmlDir = htmlPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
            return findImageFilePath(htmlDir, imgSrc)
        }

        opfMeta?.coverHref?.let { href ->
            findImageFilePath(opfBaseDir, href)?.let { return it }
        }
        opfMeta?.coverHtmlHref?.let { htmlHref ->
            tryHtmlCover(opfBaseDir, htmlHref)?.let { return it }
        }
        val firstSpineHref = opfMeta?.spineIds?.firstOrNull()?.let { opfMeta.manifest[it] }
        if (firstSpineHref != null) {
            val (htmlPath, htmlBytes) = findEntryWithKey(opfBaseDir, firstSpineHref) ?: (null to null)
            if (htmlPath != null && htmlBytes != null) {
                val html = htmlBytes.toString(StandardCharsets.UTF_8)
                val plainTextLen = html
                    .replace(Regex("<head[^>]*>.*?</head>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
                    .replace(Regex("<[^>]+>"), "")
                    .replace(Regex("\\s+"), "")
                    .length
                val looksLikeCoverPage = plainTextLen < 120 ||
                    htmlPath.lowercase().contains("cover") ||
                    html.contains("cover", ignoreCase = true)
                if (looksLikeCoverPage) {
                    val imgSrc = extractFirstImageSrcFromHtml(html)
                    if (imgSrc != null) {
                        val htmlDir = htmlPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
                        findImageFilePath(htmlDir, imgSrc)?.takeIf { isCoverSizedFile(it) }?.let { return it }
                    }
                }
            }
        }
        val namedCover = savedImagePaths.entries
            .filter {
                val file = it.key.substringAfterLast('/').lowercase()
                (file.contains("cover") || file.contains("표지")) &&
                    !file.contains("back") && !file.contains("inside")
            }
            .minByOrNull { it.key.substringAfterLast('/').length }
            ?.value
        if (namedCover != null) return namedCover

        opfMeta?.manifest?.values?.forEach { href ->
            if (isImageEntry(href.lowercase())) {
                findImageFilePath(opfBaseDir, href)?.takeIf { isCoverSizedFile(it) }?.let { return it }
            }
        }
        return savedImagePaths.values.firstOrNull { isCoverSizedFile(it) } ?: savedImagePaths.values.firstOrNull()
    }

    private fun parseRootFilePath(containerBytes: ByteArray): String? {
        return runCatching {
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(ByteArrayInputStream(containerBytes), "UTF-8")
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name.equals("rootfile", ignoreCase = true)) {
                    val path = parser.getAttributeValue(null, "full-path")
                    if (!path.isNullOrBlank()) return path
                }
                event = parser.next()
            }
            null
        }.getOrNull()
    }

    private fun parseOpf(opfBytes: ByteArray): OpfData {
        var title = ""
        var author = ""
        val manifest = LinkedHashMap<String, String>()
        val spine = mutableListOf<String>()
        var coverMetaId: String? = null
        var coverPropHref: String? = null
        var coverGuideHref: String? = null
        var navHref: String? = null
        var ncxHref: String? = null
        var spineTocId: String? = null

        runCatching {
            val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
            val parser = factory.newPullParser()
            parser.setInput(ByteArrayInputStream(opfBytes), "UTF-8")

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    val tag = parser.name.lowercase()
                    when (tag) {
                        "title" -> if (title.isBlank()) title = parser.nextText().trim()
                        "creator" -> if (author.isBlank()) author = parser.nextText().trim()
                        "meta" -> {
                            val metaName = parser.getAttributeValue(null, "name")
                            val metaContent = parser.getAttributeValue(null, "content")
                            if (metaName.equals("cover", ignoreCase = true) && !metaContent.isNullOrBlank()) {
                                coverMetaId = metaContent
                            }
                        }
                        "item" -> {
                            val id = parser.getAttributeValue(null, "id")
                            val href = parser.getAttributeValue(null, "href")
                            val props = parser.getAttributeValue(null, "properties").orEmpty()
                            val mediaType = parser.getAttributeValue(null, "media-type").orEmpty()
                            if (!id.isNullOrBlank() && !href.isNullOrBlank()) {
                                manifest[id] = href
                                if (props.contains("cover-image", ignoreCase = true)) {
                                    coverPropHref = href
                                }
                                if (props.contains("nav", ignoreCase = true)) {
                                    navHref = href
                                }
                                if (mediaType.contains("dtbncx", ignoreCase = true) || href.endsWith(".ncx", ignoreCase = true)) {
                                    ncxHref = href
                                }
                            }
                        }
                        "reference" -> {
                            val refType = parser.getAttributeValue(null, "type")
                            val refHref = parser.getAttributeValue(null, "href")
                            if (refType.equals("cover", ignoreCase = true) && !refHref.isNullOrBlank()) {
                                coverGuideHref = refHref
                            }
                        }
                        "spine" -> {
                            val tocAttr = parser.getAttributeValue(null, "toc")
                            if (!tocAttr.isNullOrBlank()) spineTocId = tocAttr
                        }
                        "itemref" -> {
                            val idref = parser.getAttributeValue(null, "idref")
                            if (!idref.isNullOrBlank()) spine.add(idref)
                        }
                    }
                }
                event = parser.next()
            }
        }

        val metaTarget = coverMetaId?.let { manifest[it] } ?: coverMetaId
        val candidateCoverHref = coverPropHref
            ?: metaTarget?.takeIf { isImageEntry(it.lowercase()) }
            ?: coverGuideHref?.takeIf { isImageEntry(it.lowercase()) }
        val resolvedCoverHref = candidateCoverHref?.takeIf { isImageEntry(it.lowercase()) }
        val resolvedCoverHtmlHref = metaTarget?.takeIf { isHtmlEntry(it.lowercase()) }
            ?: coverGuideHref?.takeIf { isHtmlEntry(it.lowercase()) }
        val resolvedNcxHref = spineTocId?.let { manifest[it] } ?: ncxHref
        return OpfData(title, author, manifest, spine, resolvedCoverHref, resolvedCoverHtmlHref, navHref, resolvedNcxHref)
    }

    private data class TocEntry(
        val title: String,
        val depth: Int
    )

    private fun parseNcxToc(ncxBytes: ByteArray, ncxBaseDir: String, outMap: MutableMap<String, TocEntry>) {
        runCatching {
            val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
            val parser = factory.newPullParser()
            parser.setInput(ByteArrayInputStream(ncxBytes), "UTF-8")

            val labelStack = ArrayDeque<String?>()
            var inNavLabel = false
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        when (parser.name.lowercase()) {
                            "navpoint" -> labelStack.addLast(null)
                            "navlabel" -> inNavLabel = true
                            "text" -> if (inNavLabel && labelStack.isNotEmpty()) {
                                labelStack[labelStack.lastIndex] = parser.nextText().trim()
                            }
                            "content" -> {
                                val src = parser.getAttributeValue(null, "src")
                                val label = labelStack.lastOrNull()
                                val depth = (labelStack.size - 1).coerceAtLeast(0)
                                if (!src.isNullOrBlank() && !label.isNullOrBlank()) {
                                    val cleanSrc = src.substringBefore('#').substringBefore('?')
                                    val decodedSrc = runCatching { URLDecoder.decode(cleanSrc, "UTF-8") }.getOrDefault(cleanSrc)
                                    val resolved = resolveZipPath(ncxBaseDir, decodedSrc).trimStart('/').lowercase()
                                    if (resolved.isNotBlank() && resolved !in outMap) {
                                        outMap[resolved] = TocEntry(label, depth)
                                    }
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        when (parser.name.lowercase()) {
                            "navlabel" -> inNavLabel = false
                            "navpoint" -> if (labelStack.isNotEmpty()) labelStack.removeLast()
                        }
                    }
                }
                event = parser.next()
            }
        }
    }

    private fun parseNavToc(navHtml: String, navBaseDir: String, outMap: MutableMap<String, TocEntry>) {
        val navBlock = Regex(
            "<nav[^>]*epub:type\\s*=\\s*[\"']toc[\"'][^>]*>(.*?)</nav>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(navHtml)?.groupValues?.getOrNull(1) ?: navHtml

        val tokenRegex = Regex(
            "<(/?(?:ol|ul))\\b[^>]*>|<a[^>]*href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        var listDepth = 0
        tokenRegex.findAll(navBlock).forEach { match ->
            val listTag = match.groupValues[1].lowercase()
            if (listTag.isNotEmpty()) {
                if (listTag.startsWith("/")) {
                    listDepth = (listDepth - 1).coerceAtLeast(0)
                } else {
                    listDepth++
                }
            } else {
                val rawHref = match.groupValues[2].substringBefore('#').substringBefore('?').trim()
                val label = decodeHtmlEntities(match.groupValues[3].replace(Regex("<[^>]+>"), "")).trim()
                val depth = (listDepth - 1).coerceAtLeast(0)
                if (rawHref.isNotBlank() && label.isNotBlank()) {
                    val decodedHref = runCatching { URLDecoder.decode(rawHref, "UTF-8") }.getOrDefault(rawHref)
                    val resolved = resolveZipPath(navBaseDir, decodedHref).trimStart('/').lowercase()
                    if (resolved.isNotBlank() && resolved !in outMap) {
                        outMap[resolved] = TocEntry(label, depth)
                    }
                }
            }
        }
    }

    private fun resolveZipPath(baseDir: String, href: String): String {
        val raw = (baseDir + href).replace("\\", "/")
        val parts = mutableListOf<String>()
        raw.split("/").forEach { segment ->
            when (segment) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts.add(segment)
            }
        }
        return parts.joinToString("/")
    }

    private fun extractHtmlHeadingWithDepth(html: String): Pair<String, Int>? {
        val hMatch = Regex("<h([1-3])[^>]*>(.*?)</h[1-3]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html) ?: return null
        val level = (hMatch.groupValues[1].toIntOrNull() ?: 1) - 1
        val text = decodeHtmlEntities(hMatch.groupValues[2].replace(Regex("<[^>]+>"), ""))
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(80)
        return if (text.isNotBlank()) text to level.coerceIn(0, 2) else null
    }

    private data class CssStyleHint(
        val align: EpubImageAlign? = null,
        val floatSide: EpubImageAlign? = null,
        val widthPercent: Int? = null,
        val widthPx: Int? = null
    )

    private fun parseCssStyleHints(textEntries: Map<String, ByteArray>): Map<String, CssStyleHint> {
        val hints = mutableMapOf<String, CssStyleHint>()
        val ruleRegex = Regex("([^{}]+)\\{([^}]*)\\}", RegexOption.DOT_MATCHES_ALL)
        textEntries.forEach { (name, bytes) ->
            if (!name.endsWith(".css", ignoreCase = true)) return@forEach
            val css = bytes.toString(StandardCharsets.UTF_8)
                .replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
            ruleRegex.findAll(css).forEach { match ->
                val selectors = match.groupValues[1].split(",")
                val decls = match.groupValues[2]
                val hint = parseCssDeclarations(decls)
                if (hint.align != null || hint.floatSide != null || hint.widthPercent != null || hint.widthPx != null) {
                    selectors.forEach { rawSel ->
                        val sel = rawSel.trim().lowercase()
                        // Match .className, tag.className, #idName, tag#idName
                        val classOrId = Regex("([.#][a-z0-9_-]+)\\s*$").find(sel)?.groupValues?.getOrNull(1)
                        if (classOrId != null) {
                            val prev = hints[classOrId]
                            hints[classOrId] = CssStyleHint(
                                align = hint.align ?: prev?.align,
                                floatSide = hint.floatSide ?: prev?.floatSide,
                                widthPercent = hint.widthPercent ?: prev?.widthPercent,
                                widthPx = hint.widthPx ?: prev?.widthPx
                            )
                        }
                    }
                }
            }
        }
        return hints
    }

    private fun parseCssDeclarations(decls: String): CssStyleHint {
        var align: EpubImageAlign? = null
        var floatSide: EpubImageAlign? = null
        var widthPercent: Int? = null
        var widthPx: Int? = null
        decls.split(";").forEach { rawProp ->
            val colon = rawProp.indexOf(':')
            if (colon <= 0) return@forEach
            val key = rawProp.substring(0, colon).trim().lowercase()
            val value = rawProp.substring(colon + 1)
                .replace("!important", "", ignoreCase = true)
                .trim()
                .lowercase()
            when (key) {
                "float" -> when {
                    value.startsWith("left") -> {
                        floatSide = EpubImageAlign.LEFT
                        align = EpubImageAlign.LEFT
                    }
                    value.startsWith("right") -> {
                        floatSide = EpubImageAlign.RIGHT
                        align = EpubImageAlign.RIGHT
                    }
                }
                "text-align" -> when {
                    value.startsWith("center") -> align = EpubImageAlign.CENTER
                    value.startsWith("left") -> align = EpubImageAlign.LEFT
                    value.startsWith("right") -> align = EpubImageAlign.RIGHT
                }
                "width", "max-width" -> {
                    when {
                        value.endsWith("%") -> value.removeSuffix("%").trim().toFloatOrNull()?.toInt()?.let {
                            widthPercent = it.coerceIn(5, 100)
                        }
                        value.endsWith("px") -> value.removeSuffix("px").trim().toFloatOrNull()?.toInt()?.let {
                            widthPx = it.coerceIn(12, 2400)
                        }
                    }
                }
            }
        }
        return CssStyleHint(align, floatSide, widthPercent, widthPx)
    }

    private fun extractHintFromTagAttrs(
        tagAttrs: String,
        cssHints: Map<String, CssStyleHint>
    ): CssStyleHint {
        var align: EpubImageAlign? = null
        var floatSide: EpubImageAlign? = null
        var widthPercent: Int? = null
        var widthPx: Int? = null

        fun merge(h: CssStyleHint?) {
            if (h == null) return
            h.align?.let { align = it }
            h.floatSide?.let { floatSide = it }
            h.widthPercent?.let { widthPercent = it }
            h.widthPx?.let { widthPx = it }
        }

        // Class selectors
        Regex("class\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
            .find(tagAttrs)?.groupValues?.getOrNull(1)
            ?.split(Regex("\\s+"))
            ?.forEach { cls ->
                val lower = cls.trim().lowercase()
                if (lower.isNotEmpty()) {
                    merge(cssHints[".$lower"])
                    when {
                        lower.contains("float-left") || lower == "floatleft" || lower == "alignleft" -> {
                            floatSide = EpubImageAlign.LEFT
                            align = EpubImageAlign.LEFT
                        }
                        lower.contains("float-right") || lower == "floatright" || lower == "alignright" -> {
                            floatSide = EpubImageAlign.RIGHT
                            align = EpubImageAlign.RIGHT
                        }
                        lower.contains("center") -> if (align == null) align = EpubImageAlign.CENTER
                    }
                }
            }

        // ID selector
        Regex("id\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
            .find(tagAttrs)?.groupValues?.getOrNull(1)
            ?.trim()?.lowercase()?.let { id ->
                if (id.isNotEmpty()) merge(cssHints["#$id"])
            }

        // Inline style="..."
        Regex("style\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
            .find(tagAttrs)?.groupValues?.getOrNull(1)
            ?.let { merge(parseCssDeclarations(it)) }

        // HTML width="..." attribute (e.g. width="100%", width="80%", width="300")
        Regex("\\bwidth\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
            .find(tagAttrs)?.groupValues?.getOrNull(1)
            ?.trim()?.lowercase()?.let { w ->
                when {
                    w.endsWith("%") -> w.removeSuffix("%").trim().toFloatOrNull()?.toInt()?.let {
                        widthPercent = it.coerceIn(5, 100)
                    }
                    w.endsWith("px") -> w.removeSuffix("px").trim().toFloatOrNull()?.toInt()?.let {
                        widthPx = it.coerceIn(12, 2400)
                    }
                    else -> w.toFloatOrNull()?.toInt()?.let {
                        widthPx = it.coerceIn(12, 2400)
                    }
                }
            }

        return CssStyleHint(align, floatSide, widthPercent, widthPx)
    }

    private fun stripHtmlToParagraphs(
        html: String,
        cssHints: Map<String, CssStyleHint> = emptyMap(),
        resolveImagePath: (String) -> String? = { null }
    ): String {
        val body = Regex("<body[^>]*>(.*)</body>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)
            ?: html.replace(Regex("<head[^>]*>.*?</head>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")

        // Preserve <img src="..."> and SVG <image xlink:href="..." / href="..."> as CSS-aware image tokens BEFORE stripping tags.
        // Deduplicate consecutive identical images (e.g. SVG wrapper + fallback <img> pointing to the same cover image).
        val imgRegex = Regex(
            "<(?:img|image)([^>]*?(?:src|xlink:href|href)\\s*=\\s*[\"']([^\"']+)[\"'][^>]*?)>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val openBlockRegex = Regex(
            "<(?:p|div|figure|span|td|h[1-6])\\b([^>]*)>(?:\\s|<a\\b[^>]*>.*?</a>)*$",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        var lastEmittedImage: String? = null
        val withImages = imgRegex.replace(body) { match ->
            val imgAttrs = match.groupValues[1]
            val rawSrc = match.groupValues[2]
            val localPath = resolveImagePath(rawSrc)
            if (localPath != null && localPath != lastEmittedImage) {
                lastEmittedImage = localPath
                val prefixWindow = body.substring((match.range.first - 260).coerceAtLeast(0), match.range.first)
                val parentAttrs = openBlockRegex.find(prefixWindow)?.groupValues?.getOrNull(1).orEmpty()
                val parentHint = extractHintFromTagAttrs(parentAttrs, cssHints)
                val imgHint = extractHintFromTagAttrs(imgAttrs, cssHints)
                val isCover = imgAttrs.contains("cover", ignoreCase = true) ||
                    parentAttrs.contains("cover", ignoreCase = true)
                val floatSide = imgHint.floatSide ?: parentHint.floatSide
                val align = floatSide ?: imgHint.align ?: parentHint.align ?: EpubImageAlign.CENTER
                val widthPercent = imgHint.widthPercent ?: parentHint.widthPercent
                val widthPx = imgHint.widthPx ?: parentHint.widthPx
                val spec = EpubImageSpec(
                    path = localPath,
                    align = align,
                    widthPercent = widthPercent,
                    widthPx = widthPx,
                    floatSide = floatSide,
                    isCover = isCover
                )
                "\n\n$IMAGE_TOKEN_PREFIX${encodeImageSpec(spec)}$IMAGE_TOKEN_SUFFIX\n\n"
            } else {
                ""
            }
        }

        val withoutNoise = withImages
            .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("<rt[^>]*>.*?</rt>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("<rp[^>]*>.*?</rp>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")

        val withBreaks = withoutNoise
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</(p|div|h[1-6]|li|tr|blockquote|section|article|figure)>", RegexOption.IGNORE_CASE), "\n\n")
            .replace(Regex("<[^>]+>"), "")

        val decoded = decodeHtmlEntities(withBreaks)
        val rawParagraphs = decoded
            .replace("\r\n", "\n")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .split("\n\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        // Pair consecutive float-left + float-right decorative images into a single side-by-side row token
        val combined = mutableListOf<String>()
        var i = 0
        while (i < rawParagraphs.size) {
            val cur = rawParagraphs[i]
            val curSpecs = parseImageToken(cur)
            if (curSpecs.size == 1 && curSpecs[0].floatSide == EpubImageAlign.LEFT && i + 1 < rawParagraphs.size) {
                val nextSpecs = parseImageToken(rawParagraphs[i + 1])
                if (nextSpecs.size == 1 && nextSpecs[0].floatSide == EpubImageAlign.RIGHT) {
                    combined.add(
                        "$IMAGE_TOKEN_PREFIX${encodeImageSpec(curSpecs[0])}||${encodeImageSpec(nextSpecs[0])}$IMAGE_TOKEN_SUFFIX"
                    )
                    i += 2
                    continue
                }
            }
            combined.add(cur)
            i++
        }
        return combined.joinToString("\n\n")
    }

    private fun decodeHtmlEntities(text: String): String {
        return text
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&hellip;", "…")
            .replace(Regex("&#x([0-9a-fA-F]+);")) { match ->
                match.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: match.value
            }
            .replace(Regex("&#(\\d+);")) { match ->
                match.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: match.value
            }
    }
}
