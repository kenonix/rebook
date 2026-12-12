package com.rebook.app.reader

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import com.rebook.app.data.parser.EpubImageSpec
import com.rebook.app.data.parser.EpubParser
import java.io.File

data class PageTextSlice(
    val originalParagraphIndex: Int,
    val text: String,
    val imageSpecs: List<EpubImageSpec> = emptyList(),
    val startCharOffset: Int = 0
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

    private val pageCache = LruCache<String, List<MeasuredPage>>(32)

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
        splitParagraphAcrossPages: Boolean,
        density: Float = 2.5f,
        breakByCharacter: Boolean = false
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

        val cacheKey = "${chapterTitle.hashCode()}|${paragraphs.size}|${paragraphs.firstOrNull().hashCode()}|${paragraphs.lastOrNull().hashCode()}|$viewportWidthPx|$viewportHeightPx|$paragraphSpacingPx|$splitParagraphAcrossPages|$breakByCharacter|${bodyStyle.hashCode()}"
        pageCache.get(cacheKey)?.let { return it }

        val constraints = Constraints(maxWidth = viewportWidthPx)
        val pages = mutableListOf<MeasuredPage>()
        val currentSlices = mutableListOf<PageTextSlice>()
        var isFirstPage = true

        // Do NOT stamp a synthetic title header on image-only pages (e.g. cover/illustrations)
        // or when the EPUB body itself already starts with that heading.
        val firstPara = paragraphs.firstOrNull()?.trim().orEmpty()
        val isFirstParaImage = firstPara.startsWith(EpubParser.IMAGE_TOKEN_PREFIX) && firstPara.endsWith(EpubParser.IMAGE_TOKEN_SUFFIX)
        val bodyAlreadyHasTitle = chapterTitle.isNotBlank() && firstPara.startsWith(chapterTitle, ignoreCase = true)
        val shouldShowTitleHeader = chapterTitle.isNotBlank() && !isFirstParaImage && !bodyAlreadyHasTitle && !chapterTitle.startsWith("섹션 ")

        val titleHeight = if (shouldShowTitleHeader) {
            textMeasurer.measure(text = chapterTitle, style = titleStyle, constraints = constraints).size.height + titleBottomSpacingPx
        } else 0

        var remainingHeight = (viewportHeightPx - titleHeight).coerceAtLeast(120)

        fun finishCurrentPage() {
            if (currentSlices.isNotEmpty() || isFirstPage) {
                pages.add(
                    MeasuredPage(
                        pageIndex = pages.size,
                        showChapterTitle = isFirstPage && shouldShowTitleHeader,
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
            val imageSpecs = EpubParser.parseImageToken(pending)
            if (imageSpecs.isNotEmpty()) {
                val imgHeight = estimateImageBlockHeightPx(imageSpecs, viewportWidthPx, viewportHeightPx, density)
                if (imgHeight > remainingHeight && currentSlices.isNotEmpty()) {
                    finishCurrentPage()
                }
                currentSlices.add(PageTextSlice(pIdx, "", imageSpecs = imageSpecs))
                remainingHeight -= (imgHeight + paragraphSpacingPx)
                if (remainingHeight < 90) {
                    finishCurrentPage()
                }
                return@forEachIndexed
            }

            var guard = 0
            var consumedOffset = 0
            while (pending.isNotEmpty() && guard < 200) {
                guard++
                val measureText = if (breakByCharacter) TextFormatter.insertCharBreakOpportunities(pending) else pending
                val layout = textMeasurer.measure(
                    text = measureText,
                    style = bodyStyle,
                    constraints = constraints
                )
                val fullHeight = layout.size.height

                // Entire remaining paragraph fits on current page
                if (fullHeight <= remainingHeight) {
                    currentSlices.add(PageTextSlice(pIdx, pending, startCharOffset = consumedOffset))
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

                val rawCutOffset = layout.getLineEnd(lastFittingLine, visibleEnd = true)
                    .coerceIn(1, measureText.length)
                val cutOffset = if (breakByCharacter) {
                    measureText.substring(0, rawCutOffset).count { it != '\u200B' }.coerceIn(1, pending.length)
                } else {
                    rawCutOffset.coerceIn(1, pending.length)
                }
                val head = pending.substring(0, cutOffset).trimEnd()
                val rawTail = pending.substring(cutOffset)
                val trimmedLeading = rawTail.length - rawTail.trimStart().length
                val tail = rawTail.trimStart()

                if (head.isNotEmpty()) {
                    currentSlices.add(PageTextSlice(pIdx, head, startCharOffset = consumedOffset))
                }
                consumedOffset += cutOffset + trimmedLeading
                finishCurrentPage()
                pending = tail
            }
        }

        if (currentSlices.isNotEmpty() || pages.isEmpty()) {
            pages.add(
                MeasuredPage(
                    pageIndex = pages.size,
                    showChapterTitle = isFirstPage && shouldShowTitleHeader,
                    slices = currentSlices.toList()
                )
            )
        }

        pageCache.put(cacheKey, pages)
        return pages
    }

    private fun estimateImageBlockHeightPx(
        specs: List<EpubImageSpec>,
        maxWidthPx: Int,
        maxHeightPx: Int,
        density: Float
    ): Int {
        val perItemMaxW = if (specs.size >= 2) (maxWidthPx / 2).coerceAtLeast(40) else maxWidthPx
        val maxH = specs.maxOfOrNull { spec ->
            estimateSingleImageHeightPx(spec, perItemMaxW, maxHeightPx, density)
        } ?: (maxHeightPx * 0.35f).toInt()
        return maxH.coerceIn(48, (maxHeightPx * 0.88f).toInt().coerceAtLeast(160))
    }

    private fun estimateSingleImageHeightPx(
        spec: EpubImageSpec,
        maxWidthPx: Int,
        maxHeightPx: Int,
        density: Float
    ): Int {
        val file = File(spec.path)
        if (!file.exists()) return (maxHeightPx * 0.35f).toInt()
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(spec.path, opts)
        val w = opts.outWidth
        val h = opts.outHeight
        if (w <= 0 || h <= 0) return (maxHeightPx * 0.4f).toInt()

        val targetWidthPx = when {
            spec.isCover -> maxWidthPx.toFloat()
            spec.widthPercent != null -> maxWidthPx.toFloat() * (spec.widthPercent / 100f)
            spec.widthPx != null -> (spec.widthPx * density).coerceAtMost(maxWidthPx.toFloat())
            else -> (w * density).coerceAtMost(maxWidthPx.toFloat())
        }
        return (targetWidthPx * (h.toFloat() / w.toFloat())).toInt()
    }
}
