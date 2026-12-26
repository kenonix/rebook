package com.rebook.app.data.parser

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.rebook.app.domain.model.BookFormat
import java.io.InputStream

data class ParsedChapter(
    val index: Int,
    val title: String,
    val content: String,
    val wordCount: Int,
    val depth: Int = 0
)

data class ParsedBook(
    val title: String,
    val author: String,
    val format: BookFormat,
    val fileSizeBytes: Long,
    val chapters: List<ParsedChapter>,
    val coverPath: String? = null,
    val pageCountOverride: Int? = null
) {
    val totalWords: Int get() = chapters.sumOf { it.wordCount }
}

data class FastBookMetadata(
    val title: String,
    val author: String,
    val format: BookFormat,
    val fileSizeBytes: Long,
    val estimatedChapters: Int,
    val coverPath: String? = null
)

object BookImportDispatcher {
    fun parseMetadataFast(context: Context, file: ScannedBookFile): FastBookMetadata {
        return when (file.format) {
            BookFormat.EPUB -> {
                runCatching {
                    context.contentResolver.openInputStream(file.uri)?.use { stream ->
                        EpubParser.parseMetadataAndCoverFast(
                            context = context,
                            inputStream = stream,
                            cacheKey = file.uri.toString(),
                            fileName = file.displayName,
                            fileSizeBytes = file.sizeBytes
                        )
                    }
                }.getOrNull() ?: FastBookMetadata(
                    title = file.displayName.substringBeforeLast('.').ifBlank { "Untitled EPUB" },
                    author = "Unknown Author",
                    format = BookFormat.EPUB,
                    fileSizeBytes = file.sizeBytes,
                    estimatedChapters = 1
                )
            }
            BookFormat.PDF -> {
                val (coverPath, pages) = CoverExtractor.extractPdfCoverAndPageCount(context, file.uri)
                FastBookMetadata(
                    title = file.displayName.substringBeforeLast('.').ifBlank { "Untitled PDF" },
                    author = "PDF Document",
                    format = BookFormat.PDF,
                    fileSizeBytes = file.sizeBytes,
                    estimatedChapters = pages,
                    coverPath = coverPath
                )
            }
            BookFormat.MD -> FastBookMetadata(
                title = file.displayName.substringBeforeLast('.').ifBlank { "Untitled Note" },
                author = "Markdown",
                format = BookFormat.MD,
                fileSizeBytes = file.sizeBytes,
                estimatedChapters = 1
            )
            BookFormat.TXT -> FastBookMetadata(
                title = file.displayName.substringBeforeLast('.').ifBlank { "Untitled Document" },
                author = "Local Document",
                format = BookFormat.TXT,
                fileSizeBytes = file.sizeBytes,
                estimatedChapters = 1
            )
        }
    }

    fun parseFromUri(context: Context, uri: Uri): ParsedBook {
        val (displayName, sizeBytes) = resolveFileMeta(context, uri)
        val lower = displayName.lowercase()
        val mime = context.contentResolver.getType(uri)?.lowercase().orEmpty()

        val format = when {
            lower.endsWith(".epub") || mime.contains("epub") -> BookFormat.EPUB
            lower.endsWith(".pdf") || mime.contains("pdf") -> BookFormat.PDF
            lower.endsWith(".md") || lower.endsWith(".markdown") || mime.contains("markdown") -> BookFormat.MD
            else -> BookFormat.TXT
        }

        if (format == BookFormat.PDF) {
            val (coverPath, pageCount) = CoverExtractor.extractPdfCoverAndPageCount(context, uri)
            val title = displayName.substringBeforeLast('.').ifBlank { "Untitled PDF" }
            return ParsedBook(
                title = title,
                author = "PDF Document",
                format = BookFormat.PDF,
                fileSizeBytes = sizeBytes,
                chapters = emptyList(),
                coverPath = coverPath,
                pageCountOverride = pageCount
            )
        }

        val inputStream: InputStream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Unable to open selected file.")

        return inputStream.use { stream ->
            when (format) {
                BookFormat.EPUB -> EpubParser.parse(context, stream, uri.toString(), displayName, sizeBytes)
                BookFormat.MD -> PlainTextParser.parseMarkdown(stream, displayName, sizeBytes)
                BookFormat.TXT -> PlainTextParser.parsePlainText(stream, displayName, sizeBytes)
                BookFormat.PDF -> error("Handled above")
            }
        }
    }

    private fun resolveFileMeta(context: Context, uri: Uri): Pair<String, Long> {
        if (uri.scheme == "file") {
            val f = uri.path?.let { java.io.File(it) }
            if (f != null) {
                return (f.name.ifBlank { "Untitled" }) to (if (f.isFile) f.length() else 0L)
            }
        }
        var name = "Untitled"
        var size = 0L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: name
                if (sizeIndex >= 0) size = cursor.getLong(sizeIndex)
            }
        }
        return name to size
    }

    fun countWords(text: String): Int {
        if (text.isBlank()) return 0
        return text.trim().split(Regex("\\s+")).size
    }
}
