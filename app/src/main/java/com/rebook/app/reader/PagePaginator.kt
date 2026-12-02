package com.rebook.app.reader

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints

data class PageTextSlice(
    val originalParagraphIndex: Int,
    val text: String
)

data class MeasuredPage(
    val pageIndex: Int,
    val showChapterTitle: Boolean,
    val slices: List<PageTextSlice>
)

/**
 * Pixel-accurate screen-height EPUB/TXT paginator using Compose [TextMeasurer].
 * Packs text naturally to fill each screen page top-to-bottom like a physical book,
 * cleanly splitting paragraphs at exact rendered line boundaries when [splitParagraphAcrossPages] is enabled.
 */
object PagePaginator {

    fun paginate(
        chapterTitle: String,
        paragraphs: List<String>,
        textMeasurer: TextMeasurer,
        bodyStyle: TextStyle,
        titleStyle: TextStyle,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
        paragraphSpacingPx: Int,
        titleBottomSpacingPx: Int,
        splitParagraphAcrossPages: Boolean
    ): List<MeasuredPage> {
        if (viewportWidthPx <= 40 || viewportHeightPx <= 40) {
            return listOf(
                MeasuredPage(
                    pageIndex = 0,
                    showChapterTitle = true,
                    slices = paragraphs.mapIndexed { idx, p -> PageTextSlice(idx, p) }
                )
            )
        }

        val constraints = Constraints(maxWidth = viewportWidthPx)
        val pages = mutableListOf<MeasuredPage>()
        val currentSlices = mutableListOf<PageTextSlice>()
        var isFirstPage = true

        val titleHeight = if (chapterTitle.isNotBlank()) {
            textMeasurer.measure(text = chapterTitle, style = titleStyle, constraints = constraints).size.height + titleBottomSpacingPx
        } else 0

        var remainingHeight = (viewportHeightPx - titleHeight).coerceAtLeast(120)

        fun finishCurrentPage() {
            if (currentSlices.isNotEmpty() || isFirstPage) {
                pages.add(
                    MeasuredPage(
                        pageIndex = pages.size,
                        showChapterTitle = isFirstPage,
                        slices = currentSlices.toList()
                    )
                )
                currentSlices.clear()
                isFirstPage = false
                remainingHeight = viewportHeightPx
            }
        }

        paragraphs.forEachIndexed { pIdx, rawParagraph ->
            var pending = rawParagraph.trim()
            var guard = 0
            while (pending.isNotEmpty() && guard < 200) {
                guard++
                val layout = textMeasurer.measure(
                    text = pending,
                    style = bodyStyle,
                    constraints = constraints
                )
                val fullHeight = layout.size.height

                // Entire remaining paragraph fits on current page
                if (fullHeight <= remainingHeight) {
                    currentSlices.add(PageTextSlice(pIdx, pending))
                    remainingHeight -= (fullHeight + paragraphSpacingPx)
                    pending = ""
                    break
                }

                // If we shouldn't split paragraphs across pages and this page already has content, move whole paragraph to next page
                if (!splitParagraphAcrossPages && currentSlices.isNotEmpty()) {
                    finishCurrentPage()
                    continue
                }

                // Find the last rendered line whose bottom fits inside remainingHeight
                var lastFittingLine = -1
                for (lineIdx in 0 until layout.lineCount) {
                    if (layout.getLineBottom(lineIdx) <= remainingHeight) {
                        lastFittingLine = lineIdx
                    } else {
                        break
                    }
                }

                if (lastFittingLine < 0) {
                    if (currentSlices.isNotEmpty()) {
                        // Nothing fits on current page; advance to fresh page and retry
                        finishCurrentPage()
                        continue
                    } else {
                        // Even on a fresh page, force at least 1 line so we always make forward progress
                        lastFittingLine = 0
                    }
                }

                val cutOffset = layout.getLineEnd(lastFittingLine, visibleEnd = true)
                    .coerceIn(1, pending.length)
                val head = pending.substring(0, cutOffset).trimEnd()
                val tail = pending.substring(cutOffset).trimStart()

                if (head.isNotEmpty()) {
                    currentSlices.add(PageTextSlice(pIdx, head))
                }
                finishCurrentPage()
                pending = tail
            }
        }

        if (currentSlices.isNotEmpty() || pages.isEmpty()) {
            pages.add(
                MeasuredPage(
                    pageIndex = pages.size,
                    showChapterTitle = isFirstPage,
                    slices = currentSlices.toList()
                )
            )
        }

        return pages
    }
}
