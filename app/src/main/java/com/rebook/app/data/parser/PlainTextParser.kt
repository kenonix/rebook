package com.rebook.app.data.parser

import com.rebook.app.domain.model.BookFormat
import java.io.InputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * Parses TXT and Markdown files with UTF-8 / EUC-KR fallback detection
 * and smart chapter splitting.
 */
object PlainTextParser {

    fun parsePlainText(inputStream: InputStream, fileName: String, fileSizeBytes: Long): ParsedBook {
        val rawBytes = inputStream.readBytes()
        val text = decodeTextSmart(rawBytes)
        val title = fileName.substringBeforeLast('.').ifBlank { "Untitled Document" }
        val chapters = splitIntoChapters(text, defaultTitle = title)

        return ParsedBook(
            title = title,
            author = "Local Document",
            format = BookFormat.TXT,
            fileSizeBytes = if (fileSizeBytes > 0) fileSizeBytes else rawBytes.size.toLong(),
            chapters = chapters
        )
    }

    fun parseMarkdown(inputStream: InputStream, fileName: String, fileSizeBytes: Long): ParsedBook {
        val rawBytes = inputStream.readBytes()
        val text = decodeTextSmart(rawBytes)
        val fallbackTitle = fileName.substringBeforeLast('.').ifBlank { "Untitled Note" }

        val lines = text.replace("\r\n", "\n").lines()
        val chapters = mutableListOf<ParsedChapter>()
        var currentTitle = fallbackTitle
        val buffer = StringBuilder()

        fun flushChapter() {
            val cleaned = cleanMarkdownBody(buffer.toString())
            if (cleaned.isNotBlank()) {
                chapters.add(
                    ParsedChapter(
                        index = chapters.size,
                        title = currentTitle,
                        content = cleaned,
                        wordCount = BookImportDispatcher.countWords(cleaned)
                    )
                )
            }
            buffer.clear()
        }

        for (line in lines) {
            val headingMatch = Regex("^#{1,2}\\s+(.+)$").matchEntire(line.trim())
            if (headingMatch != null) {
                flushChapter()
                currentTitle = headingMatch.groupValues[1].trim()
            } else {
                buffer.appendLine(line)
            }
        }
        flushChapter()

        if (chapters.isEmpty()) {
            chapters.add(
                ParsedChapter(
                    index = 0,
                    title = fallbackTitle,
                    content = cleanMarkdownBody(text).ifBlank { "(Empty document)" },
                    wordCount = BookImportDispatcher.countWords(text)
                )
            )
        }

        val resolvedTitle = chapters.firstOrNull()?.title?.takeIf { it != fallbackTitle } ?: fallbackTitle
        return ParsedBook(
            title = resolvedTitle,
            author = "Markdown",
            format = BookFormat.MD,
            fileSizeBytes = if (fileSizeBytes > 0) fileSizeBytes else rawBytes.size.toLong(),
            chapters = chapters
        )
    }

    private fun decodeTextSmart(bytes: ByteArray): String {
        val utf8 = bytes.toString(StandardCharsets.UTF_8)
        // Heuristic: if replacement characters dominate, retry with EUC-KR / CP949
        val replacementCount = utf8.count { it == '\uFFFD' }
        return if (replacementCount > 4) {
            runCatching { bytes.toString(Charset.forName("MS949")) }.getOrDefault(utf8)
        } else {
            utf8.removePrefix("\uFEFF")
        }
    }

    private fun splitIntoChapters(rawText: String, defaultTitle: String): List<ParsedChapter> {
        val normalized = rawText.replace("\r\n", "\n").trim()
        if (normalized.isBlank()) {
            return listOf(ParsedChapter(0, defaultTitle, "(Empty document)", 0))
        }

        val chapterRegex = Regex(
            "(?m)^(?:제\\s*\\d+\\s*[장화부편절]|Chapter\\s+\\d+|CHAPTER\\s+\\d+|Part\\s+\\d+|\\d+\\.\\s+).{0,60}$"
        )
        val matches = chapterRegex.findAll(normalized).toList()

        if (matches.size >= 2) {
            val result = mutableListOf<ParsedChapter>()
            matches.forEachIndexed { idx, match ->
                val start = match.range.last + 1
                val end = if (idx + 1 < matches.size) matches[idx + 1].range.first else normalized.length
                val body = normalized.substring(start, end).trim()
                if (body.isNotBlank()) {
                    result.add(
                        ParsedChapter(
                            index = result.size,
                            title = match.value.trim(),
                            content = body,
                            wordCount = BookImportDispatcher.countWords(body)
                        )
                    )
                }
            }
            if (result.isNotEmpty()) return result
        }

        // Otherwise chunk into readable sections (~1,500 words each) so navigation stays snappy
        val paragraphs = normalized.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }
        val result = mutableListOf<ParsedChapter>()
        val chunk = mutableListOf<String>()
        var chunkWords = 0

        for (p in paragraphs) {
            val w = BookImportDispatcher.countWords(p)
            if (chunkWords + w > 1400 && chunk.isNotEmpty()) {
                val content = chunk.joinToString("\n\n")
                result.add(
                    ParsedChapter(
                        index = result.size,
                        title = if (result.isEmpty()) defaultTitle else "Section ${result.size + 1}",
                        content = content,
                        wordCount = chunkWords
                    )
                )
                chunk.clear()
                chunkWords = 0
            }
            chunk.add(p)
            chunkWords += w
        }
        if (chunk.isNotEmpty()) {
            val content = chunk.joinToString("\n\n")
            result.add(
                ParsedChapter(
                    index = result.size,
                    title = if (result.isEmpty()) defaultTitle else "Section ${result.size + 1}",
                    content = content,
                    wordCount = chunkWords
                )
            )
        }
        return result
    }

    private fun cleanMarkdownBody(md: String): String {
        return md
            .replace(Regex("^#{3,6}\\s+", RegexOption.MULTILINE), "")
            .replace(Regex("\\*\\*(.*?)\\*\\*"), "$1")
            .replace(Regex("__(.*?)__"), "$1")
            .replace(Regex("`([^`]+)`"), "$1")
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }
}
