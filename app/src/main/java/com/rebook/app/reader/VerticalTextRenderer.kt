package com.rebook.app.reader

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.rebook.app.data.parser.EpubImageSpec
import com.rebook.app.data.parser.EpubParser
import com.rebook.app.domain.model.ReaderSettings

data class VerticalColumn(
    val originalParagraphIndex: Int,
    val chars: List<Char>,
    val isTitle: Boolean = false,
    val extraTrailingGapPx: Float = 0f
)

data class VerticalPage(
    val pageIndex: Int,
    val columns: List<VerticalColumn>,
    val columnXCentersPx: List<Float>,
    val imageSpecs: List<EpubImageSpec> = emptyList(),
    val originalParagraphIndex: Int = 0
)

private sealed class VerticalFlowItem {
    data class TextCol(val column: VerticalColumn) : VerticalFlowItem()
    data class ImageBlock(val originalParagraphIndex: Int, val specs: List<EpubImageSpec>) : VerticalFlowItem()
}

/**
 * Traditional East Asian vertical writing (세로쓰기 / Tategaki) paginator and renderer.
 * Characters flow top-to-bottom within each column; columns progress right-to-left.
 */
object VerticalTextPaginator {

    fun paginate(
        chapterTitle: String,
        paragraphs: List<String>,
        viewportWidthPx: Float,
        viewportHeightPx: Float,
        fontSizePx: Float,
        letterSpacingPx: Float,
        lineHeightMultiplier: Float,
        paragraphSpacingPx: Float,
        tightSpacing: Boolean
    ): List<VerticalPage> {
        if (viewportWidthPx <= 40f || viewportHeightPx <= 40f) {
            return listOf(VerticalPage(0, emptyList(), emptyList()))
        }

        val flowItems = buildFlowItems(
            chapterTitle = chapterTitle,
            paragraphs = paragraphs,
            viewportHeightPx = viewportHeightPx,
            fontSizePx = fontSizePx,
            letterSpacingPx = letterSpacingPx,
            paragraphSpacingPx = paragraphSpacingPx,
            tightSpacing = tightSpacing
        )
        if (flowItems.isEmpty()) {
            return listOf(VerticalPage(0, emptyList(), emptyList()))
        }

        val colStepPx = computeColumnStepPx(fontSizePx, lineHeightMultiplier, tightSpacing)
        val halfCol = colStepPx * 0.5f

        val pages = mutableListOf<VerticalPage>()
        var currentCols = mutableListOf<VerticalColumn>()
        var currentXs = mutableListOf<Float>()
        var cursorX = viewportWidthPx - halfCol

        fun flushTextPage(isFullPage: Boolean) {
            if (currentCols.isNotEmpty()) {
                val firstPara = currentCols.first().originalParagraphIndex
                // Balance left and right margins symmetrically on full pages so tightSpacing / columnStep
                // never leaves all remainder whitespace on the left edge only.
                val balancedXs = if (isFullPage && currentXs.size >= 2) {
                    val leftMarginRemainder = (currentXs.last() - halfCol).coerceAtLeast(0f)
                    val shiftLeft = leftMarginRemainder * 0.5f
                    if (shiftLeft > 0.5f) currentXs.map { it - shiftLeft } else currentXs
                } else {
                    currentXs
                }
                pages.add(VerticalPage(pages.size, currentCols, balancedXs, originalParagraphIndex = firstPara))
                currentCols = mutableListOf()
                currentXs = mutableListOf()
                cursorX = viewportWidthPx - halfCol
            }
        }

        for (item in flowItems) {
            when (item) {
                is VerticalFlowItem.ImageBlock -> {
                    flushTextPage(isFullPage = false)
                    pages.add(
                        VerticalPage(
                            pageIndex = pages.size,
                            columns = emptyList(),
                            columnXCentersPx = emptyList(),
                            imageSpecs = item.specs,
                            originalParagraphIndex = item.originalParagraphIndex
                        )
                    )
                }
                is VerticalFlowItem.TextCol -> {
                    val col = item.column
                    if (currentCols.isNotEmpty() && cursorX < halfCol) {
                        flushTextPage(isFullPage = true)
                    }
                    currentCols.add(col)
                    currentXs.add(cursorX)
                    cursorX -= (colStepPx + col.extraTrailingGapPx)
                }
            }
        }

        flushTextPage(isFullPage = cursorX < halfCol)
        return pages.ifEmpty { listOf(VerticalPage(0, emptyList(), emptyList())) }
    }

    private fun buildFlowItems(
        chapterTitle: String,
        paragraphs: List<String>,
        viewportHeightPx: Float,
        fontSizePx: Float,
        letterSpacingPx: Float,
        paragraphSpacingPx: Float,
        tightSpacing: Boolean
    ): List<VerticalFlowItem> {
        val charStepPx = computeCharStepPx(fontSizePx, letterSpacingPx, tightSpacing)
        val charsPerCol = ((viewportHeightPx - fontSizePx * 0.4f) / charStepPx).toInt().coerceAtLeast(1)
        val paraGap = (paragraphSpacingPx * 0.55f).coerceIn(0f, fontSizePx * 4f)

        val result = mutableListOf<VerticalFlowItem>()

        val firstPara = paragraphs.firstOrNull()?.trim().orEmpty()
        val isFirstImage = firstPara.startsWith(EpubParser.IMAGE_TOKEN_PREFIX) && firstPara.endsWith(EpubParser.IMAGE_TOKEN_SUFFIX)
        val bodyHasTitle = chapterTitle.isNotBlank() && firstPara.startsWith(chapterTitle, ignoreCase = true)
        val showTitle = chapterTitle.isNotBlank() && !isFirstImage && !bodyHasTitle && !chapterTitle.startsWith("섹션 ")

        if (showTitle) {
            val titleChars = chapterTitle.trim().toList()
            val chunks = titleChars.chunked(charsPerCol)
            chunks.forEachIndexed { idx, chunk ->
                result.add(
                    VerticalFlowItem.TextCol(
                        VerticalColumn(
                            originalParagraphIndex = 0,
                            chars = chunk,
                            isTitle = true,
                            extraTrailingGapPx = if (idx == chunks.lastIndex) fontSizePx * 0.9f else 0f
                        )
                    )
                )
            }
        }

        paragraphs.forEachIndexed { pIdx, raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return@forEachIndexed
            val imageSpecs = EpubParser.parseImageToken(trimmed)
            if (imageSpecs.isNotEmpty()) {
                result.add(VerticalFlowItem.ImageBlock(pIdx, imageSpecs))
                return@forEachIndexed
            }

            val chars = trimmed.toList()
            val chunks = chars.chunked(charsPerCol)
            chunks.forEachIndexed { cIdx, chunk ->
                result.add(
                    VerticalFlowItem.TextCol(
                        VerticalColumn(
                            originalParagraphIndex = pIdx,
                            chars = chunk,
                            isTitle = false,
                            extraTrailingGapPx = if (cIdx == chunks.lastIndex) paraGap else 0f
                        )
                    )
                )
            }
        }
        return result
    }

    fun computeCharStepPx(fontSizePx: Float, letterSpacingPx: Float, tightSpacing: Boolean): Float {
        val tightDelta = if (tightSpacing) -fontSizePx * 0.08f else 0f
        return (fontSizePx * 1.08f + letterSpacingPx + tightDelta).coerceAtLeast(fontSizePx * 0.78f)
    }

    fun computeColumnStepPx(fontSizePx: Float, lineHeightMultiplier: Float, tightSpacing: Boolean): Float {
        val factor = lineHeightMultiplier * if (tightSpacing) 0.88f else 1f
        return (fontSizePx * factor).coerceAtLeast(fontSizePx * 1.15f)
    }
}

@Composable
fun VerticalTextPageCanvas(
    page: VerticalPage,
    settings: ReaderSettings,
    inkColor: Color,
    isDarkSurface: Boolean,
    fontSizePx: Float,
    letterSpacingPx: Float,
    modifier: Modifier = Modifier,
    effectiveCustomFontPath: String? = settings.customFontPath
) {
    val typeface = remember(settings.fontFamily, effectiveCustomFontPath, settings.textBold, settings.textItalic) {
        CustomFontManager.resolveAndroidTypeface(
            builtIn = settings.fontFamily,
            customFontPath = effectiveCustomFontPath,
            bold = settings.textBold,
            italic = settings.textItalic
        )
    }
    val titleTypeface = remember(settings.fontFamily, effectiveCustomFontPath, settings.textItalic) {
        CustomFontManager.resolveAndroidTypeface(
            builtIn = settings.fontFamily,
            customFontPath = effectiveCustomFontPath,
            bold = true,
            italic = settings.textItalic
        )
    }

    val inkArgb = inkColor.toArgb()
    val shadowArgb = inkColor.copy(alpha = if (isDarkSurface) 0.45f else 0.28f).toArgb()
    val charStepPx = VerticalTextPaginator.computeCharStepPx(fontSizePx, letterSpacingPx, settings.tightSpacing)

    val bodyPaint = remember(
        typeface, fontSizePx, inkArgb, settings.textBold, settings.textItalic,
        settings.textShadow, settings.textAntiAlias, shadowArgb
    ) {
        createVerticalPaint(
            typeface = typeface,
            textSizePx = fontSizePx,
            colorArgb = inkArgb,
            bold = settings.textBold,
            italic = settings.textItalic,
            shadow = settings.textShadow,
            shadowArgb = shadowArgb,
            antiAlias = settings.textAntiAlias
        )
    }

    val titlePaint = remember(
        titleTypeface, fontSizePx, inkArgb, settings.textItalic,
        settings.textShadow, settings.textAntiAlias, shadowArgb
    ) {
        createVerticalPaint(
            typeface = titleTypeface,
            textSizePx = fontSizePx * 1.15f,
            colorArgb = inkArgb,
            bold = true,
            italic = settings.textItalic,
            shadow = settings.textShadow,
            shadowArgb = shadowArgb,
            antiAlias = settings.textAntiAlias
        )
    }

    val underlinePaint = remember(inkArgb, settings.textAntiAlias, fontSizePx) {
        Paint().apply {
            isAntiAlias = settings.textAntiAlias
            color = inkArgb
            strokeWidth = (fontSizePx * 0.06f).coerceAtLeast(1.5f)
            style = Paint.Style.STROKE
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        drawIntoCanvas { canvas ->
            val nativeCanvas = canvas.nativeCanvas
            page.columns.forEachIndexed { idx, col ->
                val xCenter = page.columnXCentersPx.getOrNull(idx) ?: return@forEachIndexed
                val paint = if (col.isTitle) titlePaint else bodyPaint
                val fm = paint.fontMetrics
                val baselineOffset = -(fm.ascent + fm.descent) / 2f

                col.chars.forEachIndexed { charIdx, rawCh ->
                    val yCenter = (charStepPx * 0.55f) + charIdx * charStepPx
                    drawVerticalChar(
                        canvas = nativeCanvas,
                        rawCh = rawCh,
                        xCenter = xCenter,
                        yCenter = yCenter,
                        baselineOffset = baselineOffset,
                        fontSizePx = fontSizePx,
                        paint = paint
                    )
                }

                if (settings.textUnderline && col.chars.isNotEmpty()) {
                    val lineX = xCenter + fontSizePx * 0.54f
                    val startY = charStepPx * 0.15f
                    val endY = (col.chars.size * charStepPx).coerceAtMost(size.height)
                    nativeCanvas.drawLine(lineX, startY, lineX, endY, underlinePaint)
                }
            }
        }
    }
}

private fun createVerticalPaint(
    typeface: Typeface,
    textSizePx: Float,
    colorArgb: Int,
    bold: Boolean,
    italic: Boolean,
    shadow: Boolean,
    shadowArgb: Int,
    antiAlias: Boolean
): Paint {
    return Paint().apply {
        isAntiAlias = antiAlias
        isSubpixelText = antiAlias
        this.typeface = typeface
        textSize = textSizePx
        color = colorArgb
        textAlign = Paint.Align.CENTER
        isFakeBoldText = bold
        textSkewX = if (italic) -0.22f else 0f
        if (shadow) {
            setShadowLayer(if (antiAlias) 4f else 1.5f, 2f, 2f, shadowArgb)
        }
    }
}

private fun drawVerticalChar(
    canvas: android.graphics.Canvas,
    rawCh: Char,
    xCenter: Float,
    yCenter: Float,
    baselineOffset: Float,
    fontSizePx: Float,
    paint: Paint
) {
    if (rawCh.isWhitespace()) return

    val mapped = mapVerticalPresentationChar(rawCh)
    if (mapped != null) {
        canvas.drawText(mapped.toString(), xCenter, yCenter + baselineOffset, paint)
        return
    }

    if (shouldRotate90(rawCh)) {
        canvas.save()
        canvas.rotate(90f, xCenter, yCenter)
        canvas.drawText(rawCh.toString(), xCenter, yCenter + baselineOffset, paint)
        canvas.restore()
        return
    }

    // Small punctuation (period / comma) nudged upper-right like traditional vertical print
    if (rawCh == '.' || rawCh == ',' || rawCh == '。' || rawCh == '、') {
        val dx = fontSizePx * 0.26f
        val dy = -fontSizePx * 0.24f
        canvas.drawText(rawCh.toString(), xCenter + dx, yCenter + baselineOffset + dy, paint)
        return
    }

    canvas.drawText(rawCh.toString(), xCenter, yCenter + baselineOffset, paint)
}

private fun mapVerticalPresentationChar(ch: Char): Char? = when (ch) {
    '(' -> '\uFE35' // ︵
    ')' -> '\uFE36' // ︶
    '{' -> '\uFE37' // ︷
    '}' -> '\uFE38' // ︸
    '[' -> '\uFE47' // ﹇
    ']' -> '\uFE48' // ﹈
    '「' -> '\uFE41' // ﹁
    '」' -> '\uFE42' // ﹂
    '『' -> '\uFE43' // ﹃
    '』' -> '\uFE44' // ﹄
    '《' -> '\uFE3D' // ︽
    '》' -> '\uFE3E' // ︾
    '〈' -> '\uFE3F' // ︿
    '〉' -> '\uFE40' // ﹀
    '【' -> '\uFE3B' // ︻
    '】' -> '\uFE3C' // ︼
    '—', '―', '─' -> '\uFE31' // ︱
    '…', '⋯' -> '\uFE19' // ︙
    else -> null
}

private fun shouldRotate90(ch: Char): Boolean =
    ch == '-' || ch == '~' || ch == '∼' || ch == '～' || ch == '=' || ch == ':' || ch == ';' || ch == '–'
