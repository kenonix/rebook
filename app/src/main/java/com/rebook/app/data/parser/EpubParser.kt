package com.rebook.app.data.parser

import android.content.Context
import com.rebook.app.domain.model.BookFormat
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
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

    fun parse(
        context: Context,
        inputStream: InputStream,
        cacheKey: String,
        fileName: String,
        fileSizeBytes: Long
    ): ParsedBook {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(inputStream).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    entries[entry.name] = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val containerXml = entries["META-INF/container.xml"]
        val opfPath = containerXml?.let { parseRootFilePath(it) }
            ?: entries.keys.firstOrNull { it.endsWith(".opf", ignoreCase = true) }

        val opfBytes = opfPath?.let { entries[it] }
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

        val coverBytes = findCoverBytes(opfMeta, opfBaseDir, entries)
        val coverPath = coverBytes?.let { CoverExtractor.saveCoverBytes(context, cacheKey, it) }

        val chapters = mutableListOf<ParsedChapter>()
        val orderedHrefs = if (spineIds.isNotEmpty()) {
            spineIds.mapNotNull { manifest[it] }
        } else {
            entries.keys
                .filter { it.endsWith(".xhtml", true) || it.endsWith(".html", true) || it.endsWith(".htm", true) }
                .sorted()
        }

        orderedHrefs.forEach { href ->
            val cleanHref = href.substringBefore('#')
            val resolvedPath = resolveZipPath(opfBaseDir, cleanHref)
            val bytes = entries[resolvedPath] ?: entries[cleanHref] ?: return@forEach
            val html = bytes.toString(StandardCharsets.UTF_8)
            val extractedTitle = extractHtmlTitle(html)
            val cleanedText = stripHtmlToParagraphs(html)
            if (cleanedText.isNotBlank()) {
                val chapterIdx = chapters.size
                chapters.add(
                    ParsedChapter(
                        index = chapterIdx,
                        title = extractedTitle?.ifBlank { null } ?: "Chapter ${chapterIdx + 1}",
                        content = cleanedText,
                        wordCount = BookImportDispatcher.countWords(cleanedText)
                    )
                )
            }
        }

        if (chapters.isEmpty()) {
            chapters.add(
                ParsedChapter(
                    index = 0,
                    title = title,
                    content = "No readable text content was found in this EPUB archive.",
                    wordCount = 10
                )
            )
        }

        return ParsedBook(
            title = title,
            author = author,
            format = BookFormat.EPUB,
            fileSizeBytes = fileSizeBytes,
            chapters = chapters,
            coverPath = coverPath
        )
    }

    private data class OpfData(
        val title: String,
        val author: String,
        val manifest: Map<String, String>,
        val spineIds: List<String>,
        val coverHref: String?
    )

    private fun isImageEntry(lowerName: String): Boolean {
        return lowerName.endsWith(".jpg") ||
            lowerName.endsWith(".jpeg") ||
            lowerName.endsWith(".png") ||
            lowerName.endsWith(".webp")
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
                            if (!id.isNullOrBlank() && !href.isNullOrBlank()) {
                                manifest[id] = href
                                if (props.contains("cover-image", ignoreCase = true)) {
                                    coverPropHref = href
                                }
                            }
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

        val resolvedCoverHref = coverPropHref ?: coverMetaId?.let { manifest[it] }
        return OpfData(title, author, manifest, spine, resolvedCoverHref)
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

    private fun extractHtmlTitle(html: String): String? {
        val h1Match = Regex("<h[1-3][^>]*>(.*?)</h[1-3]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)
        val raw = h1Match?.groupValues?.getOrNull(1)
            ?: Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.getOrNull(1)
            ?: return null
        return decodeHtmlEntities(raw.replace(Regex("<[^>]+>"), "")).trim().take(80)
    }

    private fun stripHtmlToParagraphs(html: String): String {
        val body = Regex("<body[^>]*>(.*)</body>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1) ?: html

        val withoutScripts = body
            .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")

        val withBreaks = withoutScripts
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</(p|div|h[1-6]|li|blockquote|section|article)>", RegexOption.IGNORE_CASE), "\n\n")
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
            .replace(Regex("&#(\\d+);")) { match ->
                match.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: match.value
            }
    }
}
