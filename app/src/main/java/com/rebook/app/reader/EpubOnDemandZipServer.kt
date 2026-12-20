package com.rebook.app.reader

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * High-speed on-demand EPUB ZIP server for Chromium WebView (no full-book disk unpacking):
 * - Opens EPUB directly via ParcelFileDescriptor (`/proc/self/fd/<fd>`) with zero copy when supported,
 *   falling back to a single cached `.epub` file (never unpacking thousands of files to disk).
 * - Resolves OPF spine chapter order & builds case-insensitive ZIP entry index on Dispatchers.IO.
 * - Caches CSS (sanitized), web fonts, and HTML chapters in a 16MB in-memory LruCache for 0ms turns.
 * - Sanitizes publisher CSS rules that break multi-column pagination or blow up font scale while
 *   preserving publisher styling (boxes, tables, alignment, ruby, borders, @font-face).
 */
class EpubOnDemandZipServer private constructor(
    private val zipFile: ZipFile,
    private val pfd: ParcelFileDescriptor?,
    val chapterPaths: List<String>,
    private val exactEntries: Map<String, ZipEntry>,
    private val lowerEntries: Map<String, ZipEntry>,
    private val basenameEntries: Map<String, ZipEntry>
) : Closeable {

    private val zipLock = Any()

    // 24MB in-memory LRU cache for HTML, sanitized CSS, web fonts, and chapter images
    private val memoryCache = object : LruCache<String, ByteArray>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size.coerceAtLeast(1)
    }

    fun resolveEntry(normalizedRel: String): ZipEntry? {
        if (normalizedRel.isBlank()) return null
        exactEntries[normalizedRel]?.let { return it }
        val lower = normalizedRel.lowercase(Locale.US)
        lowerEntries[lower]?.let { return it }
        val base = lower.substringAfterLast('/')
        return basenameEntries[base]
    }

    fun readEntryBytes(normalizedRel: String, sanitizeCss: Boolean = true): Pair<String, ByteArray>? {
        val entry = resolveEntry(normalizedRel) ?: return null
        val entryKey = entry.name
        val cacheKey = if (sanitizeCss) "s::$entryKey" else "r::$entryKey"
        memoryCache.get(cacheKey)?.let { return entryKey to it }

        val rawBytes = synchronized(zipLock) {
            runCatching {
                zipFile.getInputStream(entry).use { it.readBytes() }
            }.getOrNull()
        } ?: return null

        val lower = entryKey.lowercase(Locale.US)
        val processed = if (sanitizeCss && lower.endsWith(".css")) {
            sanitizePublisherCss(String(rawBytes, Charsets.UTF_8)).toByteArray(Charsets.UTF_8)
        } else {
            rawBytes
        }

        // Cache CSS, fonts, HTML, SVG (skip huge >3MB images so fonts/CSS stay hot)
        if (processed.size <= 3 * 1024 * 1024) {
            memoryCache.put(cacheKey, processed)
        }
        return entryKey to processed
    }

    suspend fun prefetchChapter(relPath: String) = withContext(Dispatchers.IO) {
        runCatching {
            val found = readEntryBytes(relPath, sanitizeCss = false) ?: return@runCatching
            val html = String(found.second, Charsets.UTF_8)
            val baseDir = relPath.replace('\\', '/').substringBeforeLast('/', "")

            fun resolveAsset(rawRef: String): String {
                val clean = Uri.decode(rawRef.substringBefore('#').substringBefore('?')).replace('\\', '/').trim()
                if (clean.isEmpty() || clean.startsWith("http:") || clean.startsWith("https:") || clean.startsWith("data:")) {
                    return ""
                }
                val combined = if (clean.startsWith("/")) clean.trimStart('/')
                else if (baseDir.isEmpty()) clean
                else "$baseDir/$clean"
                val stack = ArrayDeque<String>()
                for (seg in combined.split('/')) {
                    when {
                        seg.isEmpty() || seg == "." -> Unit
                        seg == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                        else -> stack.addLast(seg)
                    }
                }
                return stack.joinToString("/")
            }

            // Pre-cache referenced CSS stylesheets and images for this chapter into RAM LRU
            val refRegex = Regex("""(?i)(?:href|src)\s*=\s*["']([^"']+)["']""")
            var count = 0
            for (m in refRegex.findAll(html)) {
                if (count >= 24) break
                val resolved = resolveAsset(m.groupValues[1])
                if (resolved.isEmpty()) continue
                val low = resolved.lowercase(Locale.US)
                if (low.endsWith(".css") || low.endsWith(".jpg") || low.endsWith(".jpeg") ||
                    low.endsWith(".png") || low.endsWith(".webp") || low.endsWith(".svg") ||
                    low.endsWith(".woff2") || low.endsWith(".woff") || low.endsWith(".ttf") || low.endsWith(".otf")
                ) {
                    val asset = readEntryBytes(resolved, sanitizeCss = true)
                    count++
                    // Also pre-cache @font-face / url(...) assets inside CSS
                    if (asset != null && low.endsWith(".css")) {
                        val cssDir = resolved.substringBeforeLast('/', "")
                        val cssText = String(asset.second, Charsets.UTF_8)
                        val urlRegex = Regex("""(?i)url\(\s*["']?([^"')]+)["']?\s*\)""")
                        for (um in urlRegex.findAll(cssText)) {
                            val rawUrl = um.groupValues[1].trim()
                            if (rawUrl.startsWith("data:") || rawUrl.startsWith("http")) continue
                            val uClean = Uri.decode(rawUrl.substringBefore('#').substringBefore('?')).replace('\\', '/')
                            val uComb = if (uClean.startsWith("/")) uClean.trimStart('/')
                            else if (cssDir.isEmpty()) uClean
                            else "$cssDir/$uClean"
                            val st = ArrayDeque<String>()
                            for (seg in uComb.split('/')) {
                                when {
                                    seg.isEmpty() || seg == "." -> Unit
                                    seg == ".." -> if (st.isNotEmpty()) st.removeLast()
                                    else -> st.addLast(seg)
                                }
                            }
                            val fontPath = st.joinToString("/")
                            if (fontPath.isNotEmpty()) {
                                readEntryBytes(fontPath, sanitizeCss = false)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun close() {
        synchronized(zipLock) {
            runCatching { zipFile.close() }
            runCatching { pfd?.close() }
            runCatching { memoryCache.evictAll() }
        }
    }

    companion object {
        private val RE_FIXED_HEIGHT_BODY = Regex(
            """(?i)(html|body)\s*\{([^}]*)\}"""
        )
        private val RE_DECL_OVERFLOW_HIDDEN = Regex(
            """(?i)\boverflow(?:-[xy])?\s*:\s*hidden\s*(?:!important)?\s*;?"""
        )
        private val RE_DECL_FIXED_HEIGHT = Regex(
            """(?i)\b(?:min-|max-)?height\s*:\s*\d+(?:\.\d+)?(?:px|pt|vh|%|cm|mm|in)\s*(?:!important)?\s*;?"""
        )
        private val RE_DECL_FIXED_WIDTH = Regex(
            """(?i)\b(?:min-|max-)?width\s*:\s*\d+(?:\.\d+)?(?:px|pt|vw|cm|mm|in)\s*(?:!important)?\s*;?"""
        )
        private val RE_DECL_ABS_POSITION = Regex(
            """(?i)\bposition\s*:\s*fixed\s*(?:!important)?\s*;?"""
        )
        private val RE_DECL_BG_COLOR = Regex(
            """(?i)\bbackground(?:-color)?\s*:\s*(?:#(?:fff|ffffff|fefefe|fafafa|f8f8f8|000|000000)|white|black|rgb\(\s*255\s*,\s*255\s*,\s*255\s*\))\s*(?:!important)?\s*;?"""
        )
        private val RE_LARGE_PX_FONT = Regex(
            """(?i)\bfont-size\s*:\s*(\d+(?:\.\d+)?)\s*(px|pt)\s*(!important)?"""
        )

        /**
         * Selectively sanitizes publisher CSS rules that break multi-column pagination, blow up
         * font sizes, or paint opaque white/black backgrounds over reader themes, while preserving
         * publisher design (tables, quotes, borders, boxes, ruby, indentation, @font-face).
         */
        fun sanitizePublisherCss(css: String): String {
            if (css.isBlank()) return css
            var out = css

            // 1. Strip fixed height/width/overflow:hidden and opaque white/black backgrounds on html/body
            out = RE_FIXED_HEIGHT_BODY.replace(out) { m ->
                val sel = m.groupValues[1]
                var body = m.groupValues[2]
                body = RE_DECL_OVERFLOW_HIDDEN.replace(body, "")
                body = RE_DECL_FIXED_HEIGHT.replace(body, "")
                body = RE_DECL_FIXED_WIDTH.replace(body, "")
                body = RE_DECL_BG_COLOR.replace(body, "")
                "$sel{$body}"
            }

            // 2. Neutralize position: fixed which causes elements to overlap across paginated columns
            out = RE_DECL_ABS_POSITION.replace(out, "position: relative;")

            // 3. Strip plain white/black background-color overrides so Sepia / Dark / Custom themes show cleanly
            out = RE_DECL_BG_COLOR.replace(out, "")

            // 4. Normalize absolute px/pt font-size declarations to proportional rem (16px = 1rem)
            // so root html font-size scales publisher typography cleanly without giant blow-ups
            out = RE_LARGE_PX_FONT.replace(out) { m ->
                val num = m.groupValues[1].toFloatOrNull() ?: return@replace m.value
                val unit = m.groupValues[2].lowercase(Locale.US)
                val px = if (unit == "pt") num * 1.333f else num
                val rem = (px / 16f).coerceIn(0.65f, 2.2f)
                String.format(Locale.US, "font-size: %.3frem", rem)
            }

            return out
        }

        suspend fun open(
            context: Context,
            bookId: Long,
            sourceUri: String?
        ): EpubOnDemandZipServer? = withContext(Dispatchers.IO) {
            if (sourceUri.isNullOrBlank()) return@withContext null

            var pfd: ParcelFileDescriptor? = null
            var zipFile: ZipFile? = null

            try {
                if (!sourceUri.startsWith("content://") && !sourceUri.startsWith("file://")) {
                    val direct = File(sourceUri)
                    if (!direct.isFile) return@withContext null
                    zipFile = ZipFile(direct)
                } else if (sourceUri.startsWith("file://")) {
                    val path = Uri.parse(sourceUri).path ?: return@withContext null
                    val direct = File(path)
                    if (!direct.isFile) return@withContext null
                    zipFile = ZipFile(direct)
                } else {
                    val uri = Uri.parse(sourceUri)
                    // Fast path: zero-copy direct ZipFile over /proc/self/fd/<fd>
                    val openedPfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
                    if (openedPfd != null) {
                        val fdZip = runCatching { ZipFile(File("/proc/self/fd/${openedPfd.fd}")) }.getOrNull()
                        if (fdZip != null) {
                            pfd = openedPfd
                            zipFile = fdZip
                        } else {
                            runCatching { openedPfd.close() }
                        }
                    }

                    // Fallback: single cached .epub copy (still zero file unpacking!)
                    if (zipFile == null) {
                        val cacheDir = File(context.cacheDir, "epub_zip_cache").apply { mkdirs() }
                        val cachedEpub = File(cacheDir, "book_$bookId.epub")
                        if (!cachedEpub.isFile || cachedEpub.length() == 0L) {
                            val ins = context.contentResolver.openInputStream(uri) ?: return@withContext null
                            ins.use { input ->
                                FileOutputStream(cachedEpub).use { fos ->
                                    input.copyTo(fos, bufferSize = 128 * 1024)
                                }
                            }
                        }
                        if (!cachedEpub.isFile || cachedEpub.length() == 0L) return@withContext null
                        zipFile = ZipFile(cachedEpub)
                    }
                }

                val zf = zipFile ?: return@withContext null
                val exact = HashMap<String, ZipEntry>(256)
                val lower = HashMap<String, ZipEntry>(256)
                val base = HashMap<String, ZipEntry>(256)
                val fallbackHtmls = ArrayList<String>(64)

                val entries = zf.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    if (e.isDirectory) continue
                    val norm = e.name.replace('\\', '/').trimStart('/')
                    if (norm.isEmpty() || norm.startsWith("__MACOSX/")) continue
                    exact[norm] = e
                    val low = norm.lowercase(Locale.US)
                    lower[low] = e
                    base.putIfAbsent(low.substringAfterLast('/'), e)
                    if ((low.endsWith(".xhtml") || low.endsWith(".html") || low.endsWith(".htm")) &&
                        !low.contains("toc") && !low.contains("nav")
                    ) {
                        fallbackHtmls.add(norm)
                    }
                }

                val spinePaths = resolveSpineFromZip(zf, exact, lower)
                    .ifEmpty { fallbackHtmls.sorted() }
                if (spinePaths.isEmpty()) {
                    runCatching { zf.close() }
                    runCatching { pfd?.close() }
                    return@withContext null
                }

                EpubOnDemandZipServer(
                    zipFile = zf,
                    pfd = pfd,
                    chapterPaths = spinePaths,
                    exactEntries = exact,
                    lowerEntries = lower,
                    basenameEntries = base
                )
            } catch (_: Throwable) {
                runCatching { zipFile?.close() }
                runCatching { pfd?.close() }
                null
            }
        }

        private fun resolveSpineFromZip(
            zf: ZipFile,
            exact: Map<String, ZipEntry>,
            lower: Map<String, ZipEntry>
        ): List<String> {
            // 1. Find OPF path via META-INF/container.xml
            val containerEntry = exact["META-INF/container.xml"] ?: lower["meta-inf/container.xml"]
            var opfPath: String? = null
            if (containerEntry != null) {
                val xml = runCatching { zf.getInputStream(containerEntry).bufferedReader().use { it.readText() } }.getOrNull()
                if (!xml.isNullOrBlank()) {
                    val m = Regex("""full-path\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(xml)
                    opfPath = m?.groupValues?.get(1)?.replace('\\', '/')?.trimStart('/')
                }
            }
            if (opfPath == null) {
                opfPath = exact.keys.firstOrNull { it.lowercase(Locale.US).endsWith(".opf") }
            }
            val opfEntry = opfPath?.let { exact[it] ?: lower[it.lowercase(Locale.US)] } ?: return emptyList()
            val opfXml = runCatching { zf.getInputStream(opfEntry).bufferedReader().use { it.readText() } }.getOrNull()
                ?: return emptyList()

            val opfDir = opfEntry.name.replace('\\', '/').substringBeforeLast('/', "")
            fun resolveRel(href: String): String {
                val cleanHref = Uri.decode(href.substringBefore('#').substringBefore('?')).replace('\\', '/')
                val combined = if (opfDir.isEmpty()) cleanHref else "$opfDir/$cleanHref"
                val parts = ArrayDeque<String>()
                for (seg in combined.split('/')) {
                    when {
                        seg.isEmpty() || seg == "." -> Unit
                        seg == ".." -> if (parts.isNotEmpty()) parts.removeLast()
                        else -> parts.addLast(seg)
                    }
                }
                return parts.joinToString("/")
            }

            // 2. Parse <item id="..." href="..."/> in manifest
            val idToPath = HashMap<String, String>()
            val itemRegex = Regex("""<item\b([^>]+)/?>""", RegexOption.IGNORE_CASE)
            val idAttr = Regex("""\bid\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            val hrefAttr = Regex("""\bhref\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            for (m in itemRegex.findAll(opfXml)) {
                val attrs = m.groupValues[1]
                val id = idAttr.find(attrs)?.groupValues?.get(1) ?: continue
                val href = hrefAttr.find(attrs)?.groupValues?.get(1) ?: continue
                idToPath[id] = resolveRel(href)
            }

            // 3. Parse <itemref idref="..."/> in spine order
            val spineResult = ArrayList<String>()
            val itemrefRegex = Regex("""<itemref\b[^>]*\bidref\s*=\s*["']([^"']+)["'][^>]*>""", RegexOption.IGNORE_CASE)
            for (m in itemrefRegex.findAll(opfXml)) {
                val idref = m.groupValues[1]
                val resolved = idToPath[idref] ?: continue
                val entry = exact[resolved] ?: lower[resolved.lowercase(Locale.US)] ?: continue
                spineResult.add(entry.name.replace('\\', '/').trimStart('/'))
            }
            return spineResult
        }
    }
}
