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
        isDarkSurface: Boolean = false,
        breakByCharacter: Boolean = false
    ): AnnotatedString {
        val displayText = if (breakByCharacter) insertCharBreakOpportunities(text) else text
        if (!bionicReading && highlightQuery.isBlank() && annotations.isEmpty()) {
            return AnnotatedString(displayText)
        }

        return buildAnnotatedString {
            if (bionicReading) {
                val tokens = Regex("\\S+|\\s+").findAll(displayText)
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
                append(displayText)
            }

            // Apply saved substring highlights (UNDERLINE is drawn as a colored stroke without block background fill)
            for (ann in annotations) {
                if (ann.type != AnnotationType.HIGHLIGHT && ann.type != AnnotationType.NOTE) {
                    continue
                }
                val excerpt = if (breakByCharacter) insertCharBreakOpportunities(ann.excerpt.trim()) else ann.excerpt.trim()
                if (excerpt.isEmpty()) continue
                val startIdx = displayText.indexOf(excerpt, ignoreCase = false)
                val (s, e) = if (startIdx >= 0) {
                    startIdx to (startIdx + excerpt.length).coerceAtMost(displayText.length)
                } else {
                    0 to displayText.length
                }
                val toneColor = Color(if (isDarkSurface) ann.tone.hexDark else ann.tone.hexLight)
                addStyle(style = SpanStyle(background = toneColor), start = s, end = e)
            }

            if (highlightQuery.isNotBlank()) {
                val q = if (breakByCharacter) insertCharBreakOpportunities(highlightQuery) else highlightQuery
                var start = displayText.indexOf(q, ignoreCase = true)
                while (start >= 0) {
                    val end = start + q.length
                    addStyle(
                        style = SpanStyle(background = highlightBg, fontWeight = FontWeight.SemiBold),
                        start = start,
                        end = end
                    )
                    start = displayText.indexOf(q, startIndex = end, ignoreCase = true)
                }
            }
        }
    }

    fun insertCharBreakOpportunities(text: String): String {
        if (text.length <= 1) return text
        val sb = StringBuilder(text.length * 2)
        for (i in text.indices) {
            val ch = text[i]
            sb.append(ch)
            if (i + 1 < text.length && !ch.isWhitespace() && !text[i + 1].isWhitespace()) {
                sb.append('\u200B')
            }
        }
        return sb.toString()
    }
}
