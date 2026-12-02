package com.rebook.app.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import com.rebook.app.domain.model.AnnotationType
import com.rebook.app.domain.model.BookAnnotation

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
        highlightBg: Color = Color(0x66F59E0B),
        annotations: List<BookAnnotation> = emptyList(),
        isDarkSurface: Boolean = false
    ): AnnotatedString {
        if (!bionicReading && highlightQuery.isBlank() && annotations.isEmpty()) {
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

            // Apply saved substring highlights & underlines
            for (ann in annotations) {
                if (ann.type != AnnotationType.HIGHLIGHT && ann.type != AnnotationType.UNDERLINE && ann.type != AnnotationType.NOTE) {
                    continue
                }
                val excerpt = ann.excerpt.trim()
                if (excerpt.isEmpty()) continue
                val startIdx = text.indexOf(excerpt, ignoreCase = false)
                val (s, e) = if (startIdx >= 0) {
                    startIdx to (startIdx + excerpt.length).coerceAtMost(text.length)
                } else {
                    0 to text.length
                }
                val toneColor = Color(if (isDarkSurface) ann.tone.hexDark else ann.tone.hexLight)
                val style = when (ann.type) {
                    AnnotationType.UNDERLINE -> SpanStyle(
                        textDecoration = TextDecoration.Underline,
                        background = toneColor.copy(alpha = 0.25f)
                    )
                    else -> SpanStyle(background = toneColor)
                }
                addStyle(style = style, start = s, end = e)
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
