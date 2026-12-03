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
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Pure-Kotlin EPUB 2/3 parser using ZipInputStream and XmlPullParser.
 * Extracts metadata, embedded cover image, spine order, and clean paragraph-structured text.
 */
object EpubParser {

    /**
     * Stage-1 fast metadata & cover extraction: reads container.xml, OPF package,
     * and the embedded cover image (skipping XHTML chapters) for high-throughput indexing.
     */
    fun parseMetadataAndCoverFast(
        context: Context,
        inputStream: InputStream,
        cacheKey: String,
        fileName: String,
        fileSizeBytes: Long
    ): FastBookMetadata {
        val fallbackTitle = fileName.substringBeforeLast('.').ifBlank { "Untitled EPUB" }
        var opfPath: String? = null
        var opfBytes: ByteArray? = null
        val imageEntries = mutableMapOf<String, ByteArray>()

        ZipInputStream(inputStream).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name
                if (!entry.isDirectory) {
                    val lower = name.lowercase()
                    when {
                        lower == "meta-inf/container.xml" -> {
                            opfPath = parseRootFilePath(zis.readBytes())
                        }
                        (opfPath != null && name == opfPath) || (opfPath == null && lower.endsWith(".opf")) -> {
                            opfBytes = zis.readBytes()
                        }
                        isImageEntry(lower) && imageEntries.size < 16 -> {
                            // Keep candidate cover images (typically < 4MB)
                            if (entry.size <= 4_000_000L) {
                                imageEntries[name] = zis.readBytes()
                            }
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val opfMeta = opfBytes?.let { parseOpf(it) }
        val opfBaseDir = opfPath?.substringBeforeLast('/', "")?.let {
            if (it.isEmpty()) "" else "$it/"
        }.orEmpty()

        val coverBytes = findCoverBytes(opfMeta, opfBaseDir, imageEntries)
        val coverPath = coverBytes?.let { CoverExtractor.saveCoverBytes(context, cacheKey, it) }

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

        // Copy EPUB stream to a temp file and read via java.util.zip.ZipFile (Central Directory)
        // to eliminate ZipInputStream local-header / data-descriptor corruption on real-world EPUBs.
        val tempZip = File.createTempFile("rebook_epub_", ".epub", context.cacheDir)
        try {
            FileOutputStream(tempZip).use { fos ->
                inputStream.copyTo(fos, bufferSize = 64 * 1024)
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

        val coverPath = opfMeta?.coverHref?.let { findImageFilePath(opfBaseDir, it) }
            ?: savedImagePaths.entries.firstOrNull { it.key.lowercase().contains("cover") }?.value
            ?: savedImagePaths.values.firstOrNull()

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
                val cleanedText = stripHtmlToParagraphs(html) { src ->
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
            lowerName.endsWith(".txt")
    }

    private data class OpfData(
        val title: String,
        val author: String,
        val manifest: Map<String, String>,
        val spineIds: List<String>,
        val coverHref: String?,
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

    private fun findCoverBytes(
        opfMeta: OpfData?,
        opfBaseDir: String,
        entries: Map<String, ByteArray>
    ): ByteArray? {
        opfMeta?.coverHref?.let { href ->
            val clean = href.substringBefore('#')
            val resolved = resolveZipPath(opfBaseDir, clean)
            entries[resolved]?.let { return it }
            entries[clean]?.let { return it }
        }
        val heuristicKey = entries.keys.firstOrNull { key ->
            val lower = key.lowercase()
            isImageEntry(lower) && lower.contains("cover")
        } ?: entries.keys.firstOrNull { isImageEntry(it.lowercase()) }
        return heuristicKey?.let { entries[it] }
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
        val manifest = mutableMapOf<String, String>()
        val spine = mutableListOf<String>()
        var coverMetaId: String? = null
        var coverPropHref: String? = null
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

        val candidateCoverHref = coverPropHref
            ?: coverMetaId?.let { manifest[it] }
            ?: coverMetaId?.takeIf { isImageEntry(it.lowercase()) }
        val resolvedCoverHref = candidateCoverHref?.takeIf { isImageEntry(it.lowercase()) }
        val resolvedNcxHref = spineTocId?.let { manifest[it] } ?: ncxHref
        return OpfData(title, author, manifest, spine, resolvedCoverHref, navHref, resolvedNcxHref)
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

    private fun stripHtmlToParagraphs(
        html: String,
        resolveImagePath: (String) -> String? = { null }
    ): String {
        val body = Regex("<body[^>]*>(.*)</body>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)
            ?: html.replace(Regex("<head[^>]*>.*?</head>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")

        // Preserve <img src="..."> and SVG <image xlink:href="..." / href="..."> as dedicated image tokens BEFORE stripping tags.
        // Deduplicate consecutive identical images (e.g. SVG wrapper + fallback <img> pointing to the same cover image).
        val imgRegex = Regex(
            "<(?:img|image)[^>]*?(?:src|xlink:href|href)\\s*=\\s*[\"']([^\"']+)[\"'][^>]*?>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        var lastEmittedImage: String? = null
        val withImages = imgRegex.replace(body) { match ->
            val rawSrc = match.groupValues[1]
            val localPath = resolveImagePath(rawSrc)
            if (localPath != null && localPath != lastEmittedImage) {
                lastEmittedImage = localPath
                "\n\n$IMAGE_TOKEN_PREFIX$localPath$IMAGE_TOKEN_SUFFIX\n\n"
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
        return decoded
            .replace("\r\n", "\n")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .split("\n\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")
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
