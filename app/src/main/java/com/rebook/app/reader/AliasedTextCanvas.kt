package com.rebook.app.reader

import android.graphics.Paint
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import com.rebook.app.domain.model.ReaderSettings
import com.rebook.app.domain.model.TextAlignMode

/**
 * Renders horizontal paragraph text directly via Android [StaticLayout] + [TextPaint] with
 * [Paint.isAntiAlias] = false (true 1-bit crisp aliased edges, e.g. for sharp E-Ink look),
 * since Jetpack Compose's built-in Text always hardcodes ANTI_ALIAS_FLAG = true.
 */
@Composable
fun AliasedParagraphText(
    text: String,
    settings: ReaderSettings,
    inkColor: Color,
    isDarkSurface: Boolean,
    modifier: Modifier = Modifier,
    effectiveCustomFontPath: String? = settings.customFontPath
) {
    val density = LocalDensity.current
    val fontSizePx = with(density) { settings.fontSizeSp.sp.toPx() }
    val effectiveLetterSpacingSp = settings.letterSpacingSp + if (settings.tightSpacing) -0.20f else 0f
    val letterSpacingEm = if (settings.fontSizeSp > 0f) effectiveLetterSpacingSp / settings.fontSizeSp else 0f
    val effectiveLineMult = settings.lineHeightMultiplier * if (settings.tightSpacing) 0.90f else 1f
    val inkArgb = inkColor.toArgb()
    val shadowArgb = inkColor.copy(alpha = if (isDarkSurface) 0.45f else 0.26f).toArgb()

    val typeface = remember(settings.fontFamily, effectiveCustomFontPath, settings.textBold, settings.textItalic) {
        CustomFontManager.resolveAndroidTypeface(
            builtIn = settings.fontFamily,
            customFontPath = effectiveCustomFontPath,
            bold = settings.textBold,
            italic = settings.textItalic
        )
    }

    val textPaint = remember(
        typeface,
        fontSizePx,
        letterSpacingEm,
        inkArgb,
        shadowArgb,
        settings.textBold,
        settings.textItalic,
        settings.textUnderline,
        settings.textShadow
    ) {
        TextPaint(0).apply {
            isAntiAlias = false
            isSubpixelText = false
            isFilterBitmap = false
            isDither = false
            hinting = Paint.HINTING_ON
            this.typeface = typeface
            textSize = fontSizePx
            color = inkArgb
            letterSpacing = letterSpacingEm
            isFakeBoldText = settings.textBold
            textSkewX = if (settings.textItalic) -0.22f else 0f
            isUnderlineText = settings.textUnderline
            if (settings.textShadow) {
                setShadowLayer(1f, 1.5f, 1.5f, shadowArgb)
            }
        }
    }

    val displayText = remember(text, settings.breakByCharacter) {
        if (settings.breakByCharacter) TextFormatter.insertCharBreakOpportunities(text) else text
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val widthPx = with(density) { maxWidth.toPx().toInt() }.coerceAtLeast(16)
        val staticLayout = remember(
            displayText,
            widthPx,
            textPaint,
            effectiveLineMult,
            settings.textAlignMode
        ) {
            StaticLayout.Builder.obtain(displayText, 0, displayText.length, textPaint, widthPx)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, effectiveLineMult)
                .setIncludePad(false)
                .apply {
                    if (settings.textAlignMode == TextAlignMode.JUSTIFY && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        setJustificationMode(Layout.JUSTIFICATION_MODE_INTER_WORD)
                    }
                }
                .build()
        }

        val heightDp = with(density) { staticLayout.height.toDp() }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(heightDp)
        ) {
            drawIntoCanvas { canvas ->
                staticLayout.draw(canvas.nativeCanvas)
            }
        }
    }
}
