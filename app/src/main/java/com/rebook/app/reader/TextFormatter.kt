package com.rebook.app.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

data class PagedChunk(
    val originalParagraphIndex: Int,
    val text: String
)

object TextFormatter {

    /**
     * Splits a chapter's paragraphs into horizontal-page slices.
     * When [splitLongParagraphs] is true, long paragraphs (>320 chars) are split at sentence boundaries
     * so each horizontal page fits comfortably without clipping.
     */
    fun buildPagedChunks(
        paragraphs: List<String>,
        splitLongParagraphs: Boolean,
        maxChunkChars: Int = 320
    ): List<PagedChunk> {
        if (!splitLongParagraphs) {
            return paragraphs.mapIndexed { idx, p -> PagedChunk(idx, p) }
        }
        val chunks = mutableListOf<PagedChunk>()
        paragraphs.forEachIndexed { idx, paragraph ->
            if (paragraph.length <= maxChunkChars) {
                chunks.add(PagedChunk(idx, paragraph))
            } else {
                val sentences = paragraph.split(Regex("(?<=[.!?。！？])\\s+"))
                val buf = StringBuilder()
                for (sentence in sentences) {
                    if (buf.isNotEmpty() && buf.length + sentence.length > maxChunkChars) {
                        chunks.add(PagedChunk(idx, buf.toString().trim()))
                        buf.clear()
                    }
                    if (buf.isNotEmpty()) buf.append(' ')
                    buf.append(sentence)
                }
                if (buf.isNotEmpty()) {
                    chunks.add(PagedChunk(idx, buf.toString().trim()))
                }
            }
        }
        return chunks
    }

    /**
     * Builds styled text with optional Bionic Reading prefix bolding
     * and optional search query highlighting.
     */
    fun formatParagraph(
        text: String,
        bionicReading: Boolean,
        highlightQuery: String = "",
        highlightBg: Color = Color(0x66F59E0B)
    ): AnnotatedString {
        if (!bionicReading && highlightQuery.isBlank()) {
            return AnnotatedString(text)
        }

        return buildAnnotatedString {
            if (bionicReading) {
                val tokens = Regex("\\S+|\\s+").findAll(text)
                for (token in tokens) {
                    val value = token.value
                    if (value.isBlank()) {
                        append(value)
                    } else {
                        val splitAt = when {
                            value.length <= 1 -> 1
                            value.length <= 3 -> 1
                            value.length <= 6 -> 2
                            else -> (value.length * 0.42f).toInt().coerceAtLeast(2)
                        }
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                            append(value.substring(0, splitAt))
                        }
                        append(value.substring(splitAt))
                    }
                }
            } else {
                append(text)
            }

            if (highlightQuery.isNotBlank()) {
                var start = text.indexOf(highlightQuery, ignoreCase = true)
                while (start >= 0) {
                    val end = start + highlightQuery.length
                    addStyle(
                        style = SpanStyle(background = highlightBg, fontWeight = FontWeight.SemiBold),
                        start = start,
                        end = end
                    )
                    start = text.indexOf(highlightQuery, startIndex = end, ignoreCase = true)
                }
            }
        }
    }
}
