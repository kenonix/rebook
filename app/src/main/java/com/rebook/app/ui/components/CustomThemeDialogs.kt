package com.rebook.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.rebook.app.domain.model.CustomThemeCodec
import com.rebook.app.domain.model.CustomThemePreset
import com.rebook.app.domain.model.ReaderSettings
import com.rebook.app.domain.model.ReaderTypographyPreset
import com.rebook.app.domain.model.TextAlignMode
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.reader.ColorPalettePickerDialog
import com.rebook.app.ui.theme.RebookTokens
import kotlin.math.roundToInt

fun exportCustomThemes(context: Context, presets: List<CustomThemePreset>, title: String) {
    if (presets.isEmpty()) {
        Toast.makeText(context, "내보낼 커스텀 테마가 없습니다", Toast.LENGTH_SHORT).show()
        return
    }
    val json = CustomThemeCodec.encodeList(presets)
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(title, json))
    Toast.makeText(context, "테마 JSON이 클립보드에 복사되었습니다", Toast.LENGTH_SHORT).show()
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, json)
    }
    context.startActivity(Intent.createChooser(shareIntent, title))
}

@Composable
fun CustomThemeCreatorDialog(
    isAppTheme: Boolean,
    initialBgHex: Long,
    initialTextHex: Long,
    initialAccentHex: Long = 0xFF2563EBL,
    currentSettings: ReaderSettings = ReaderSettings(),
    onSave: (CustomThemePreset) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors
    var name by remember { mutableStateOf("") }
    var bgHex by remember { mutableLongStateOf(initialBgHex) }
    var textHex by remember { mutableLongStateOf(initialTextHex) }
    var accentHex by remember { mutableLongStateOf(initialAccentHex) }
    var pickingTarget by remember { mutableStateOf<String?>(null) }

    // Optional in-book typography / spacing bundle (user freely decides whether to include or not!)
    var includeTypography by remember { mutableStateOf(false) }
    var incLetterSpacing by remember { mutableStateOf(true) }
    var incFontSize by remember { mutableStateOf(true) }
    var incLineHeight by remember { mutableStateOf(true) }
    var incParagraphSpacing by remember { mutableStateOf(true) }
    var incMargins by remember { mutableStateOf(true) }
    var incFont by remember { mutableStateOf(true) }
    var incTextStyle by remember { mutableStateOf(false) }
    var incLayout by remember { mutableStateOf(false) }

    // Editable numeric spacing values initialized from current reader settings
    var letterSpacingSp by remember { mutableFloatStateOf(currentSettings.letterSpacingSp) }
    var fontSizeSp by remember { mutableFloatStateOf(currentSettings.fontSizeSp) }
    var lineHeightMult by remember { mutableFloatStateOf(currentSettings.lineHeightMultiplier) }
    var paragraphSpacingDp by remember { mutableFloatStateOf(currentSettings.paragraphSpacingDp) }

    val activeFontLabel = remember(currentSettings.customFontPath, currentSettings.fontFamily) {
        currentSettings.customFontPath?.substringAfterLast('/')?.substringBeforeLast('.')
            ?: currentSettings.fontFamily.label
    }

    Dialog(onDismissRequest = onDismiss) {
        val shape = RoundedCornerShape(14.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .clip(shape)
                .background(colors.surfaceElevated)
                .border(1.dp, colors.borderStrong, shape)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = if (isAppTheme) tr("커스텀 앱 테마 만들기", "Create Custom App Theme")
                else tr("커스텀 책 테마 만들기", "Create Custom Reader Theme"),
                style = MaterialTheme.typography.titleMedium,
                color = colors.foreground
            )

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(24) },
                    label = { Text(tr("테마 이름", "Theme Name")) },
                    placeholder = { Text(tr("예: 따뜻한 밤", "e.g. Warm Night")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // Live theme preview (reflects colors + included spacing/typography!)
                val previewSize = if (includeTypography && incFontSize) fontSizeSp.coerceIn(12f, 24f) else 14f
                val previewLetterSpacing = if (includeTypography && incLetterSpacing) letterSpacingSp else 0f
                val previewLineHeight = if (includeTypography && incLineHeight) {
                    (previewSize * lineHeightMult).sp
                } else {
                    (previewSize * 1.55f).sp
                }
                val previewBold = includeTypography && incTextStyle && currentSettings.textBold
                val previewItalic = includeTypography && incTextStyle && currentSettings.textItalic
                val previewUnderline = includeTypography && incTextStyle && currentSettings.textUnderline

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(bgHex))
                        .border(1.dp, colors.borderStrong, RoundedCornerShape(10.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = name.ifBlank { tr("테마 미리보기 · Preview Aa", "Theme Preview · Aa") },
                        color = Color(textHex),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = "다람쥐 헌 쳇바퀴에 타고파.\n책 속 자간과 줄 간격 미리보기입니다.",
                        color = Color(textHex).copy(alpha = 0.88f),
                        fontSize = previewSize.sp,
                        letterSpacing = previewLetterSpacing.sp,
                        lineHeight = previewLineHeight,
                        fontWeight = if (previewBold) FontWeight.Bold else FontWeight.Normal,
                        fontStyle = if (previewItalic) FontStyle.Italic else FontStyle.Normal,
                        textDecoration = if (previewUnderline) TextDecoration.Underline else TextDecoration.None
                    )
                    if (isAppTheme) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(accentHex))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = tr("강조 버튼", "Accent"),
                                color = if (CustomThemeCodec.isDarkColor(accentHex)) Color.White else Color.Black,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }

                // Color picker rows
                ThemeColorPickRow(
                    label = tr("배경 색상", "Background"),
                    hex = bgHex,
                    onClick = { pickingTarget = "bg" }
                )
                ThemeColorPickRow(
                    label = tr("글씨 색상", "Text Color"),
                    hex = textHex,
                    onClick = { pickingTarget = "text" }
                )
                if (isAppTheme) {
                    ThemeColorPickRow(
                        label = tr("강조 색상", "Accent Color"),
                        hex = accentHex,
                        onClick = { pickingTarget = "accent" }
                    )
                }

                // Optional in-book typography / spacing settings section
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.surface)
                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(10.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { includeTypography = !includeTypography },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = tr("책 내부 설정 함께 저장 (선택)", "Include In-Book Settings (Optional)"),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.foreground
                            )
                            Text(
                                text = tr(
                                    "자간·글자 크기·줄 간격·여백·글꼴 등을 선택해 하나의 테마로 묶습니다",
                                    "Choose letter spacing, font size, line height, margins, font, etc."
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.foregroundMuted
                            )
                        }
                        Switch(
                            checked = includeTypography,
                            onCheckedChange = { includeTypography = it }
                        )
                    }

                    if (includeTypography) {
                        RebookDivider()

                        // Quick select presets
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            RebookChip(
                                label = tr("자간·간격만", "Spacing Only"),
                                onClick = {
                                    incLetterSpacing = true
                                    incFontSize = true
                                    incLineHeight = true
                                    incParagraphSpacing = true
                                    incMargins = false
                                    incFont = false
                                    incTextStyle = false
                                    incLayout = false
                                }
                            )
                            RebookChip(
                                label = tr("전체 선택", "Select All"),
                                onClick = {
                                    incLetterSpacing = true
                                    incFontSize = true
                                    incLineHeight = true
                                    incParagraphSpacing = true
                                    incMargins = true
                                    incFont = true
                                    incTextStyle = true
                                    incLayout = true
                                }
                            )
                            RebookChip(
                                label = tr("선택 해제", "Clear All"),
                                onClick = {
                                    incLetterSpacing = false
                                    incFontSize = false
                                    incLineHeight = false
                                    incParagraphSpacing = false
                                    incMargins = false
                                    incFont = false
                                    incTextStyle = false
                                    incLayout = false
                                }
                            )
                        }

                        // 1. Letter spacing (자간)
                        ThemeOptionSliderItem(
                            label = tr("자간 (글자 간격)", "Letter Spacing"),
                            valueText = String.format("%.1f sp", letterSpacingSp),
                            checked = incLetterSpacing,
                            onCheckedChange = { incLetterSpacing = it },
                            value = letterSpacingSp,
                            range = -0.5f..4.0f,
                            onValueChange = { letterSpacingSp = it }
                        )

                        // 2. Font size (글자 크기)
                        ThemeOptionSliderItem(
                            label = tr("글자 크기", "Font Size"),
                            valueText = "${fontSizeSp.roundToInt()} sp",
                            checked = incFontSize,
                            onCheckedChange = { incFontSize = it },
                            value = fontSizeSp,
                            range = 12f..34f,
                            onValueChange = { fontSizeSp = it }
                        )

                        // 3. Line height (줄 간격)
                        ThemeOptionSliderItem(
                            label = tr("줄 간격", "Line Height"),
                            valueText = String.format("%.2fx", lineHeightMult),
                            checked = incLineHeight,
                            onCheckedChange = { incLineHeight = it },
                            value = lineHeightMult,
                            range = 1.1f..2.4f,
                            onValueChange = { lineHeightMult = it }
                        )

                        // 4. Paragraph spacing (문단 간격)
                        ThemeOptionSliderItem(
                            label = tr("문단 간격", "Paragraph Spacing"),
                            valueText = "${paragraphSpacingDp.roundToInt()} dp",
                            checked = incParagraphSpacing,
                            onCheckedChange = { incParagraphSpacing = it },
                            value = paragraphSpacingDp.coerceIn(0f, 200f),
                            range = 0f..200f,
                            onValueChange = { paragraphSpacingDp = it }
                        )

                        // 5. Margins (현재 여백)
                        ThemeOptionCheckRow(
                            label = tr("여백 (좌/우/상/하)", "Margins (L/R/T/B)"),
                            detail = "좌${currentSettings.marginLeftDp.roundToInt()} · 우${currentSettings.marginRightDp.roundToInt()} · 상${currentSettings.marginTopDp.roundToInt()} · 하${currentSettings.marginBottomDp.roundToInt()} dp",
                            checked = incMargins,
                            onCheckedChange = { incMargins = it }
                        )

                        // 6. Font (현재 글꼴)
                        ThemeOptionCheckRow(
                            label = tr("글꼴 (폰트)", "Font Family"),
                            detail = activeFontLabel,
                            checked = incFont,
                            onCheckedChange = { incFont = it }
                        )

                        // 7. Text Style & Alignment
                        val styleSummary = buildList {
                            if (currentSettings.textAlignMode == TextAlignMode.JUSTIFY) add(tr("양쪽정렬", "Justify"))
                            else add(tr("왼쪽정렬", "Left"))
                            if (currentSettings.textBold) add(tr("굵게", "Bold"))
                            if (currentSettings.textItalic) add(tr("기울임", "Italic"))
                            if (currentSettings.textUnderline) add(tr("밑줄", "Underline"))
                            if (currentSettings.breakByCharacter) add(tr("글자줄바꿈", "CharBreak"))
                            if (currentSettings.tightSpacing) add(tr("촘촘하게", "Tight"))
                            if (currentSettings.verticalTextMode) add(tr("세로쓰기", "Vertical"))
                        }.joinToString(" · ")
                        ThemeOptionCheckRow(
                            label = tr("텍스트 스타일 · 정렬", "Text Style & Alignment"),
                            detail = styleSummary,
                            checked = incTextStyle,
                            onCheckedChange = { incTextStyle = it }
                        )

                        // 8. Reading Mode & Warmth
                        val layoutSummary = buildString {
                            append(currentSettings.readingMode.label)
                            append(" · ")
                            append(
                                when (currentSettings.epubColumnsPerScreen) {
                                    0 -> tr("자동단", "Auto cols")
                                    else -> "${currentSettings.epubColumnsPerScreen}단"
                                }
                            )
                            if (currentSettings.epubOriginalCssMode) append(" · CSS")
                            val warmthPct = (currentSettings.warmthAlpha * 100f / 0.35f).roundToInt()
                            if (warmthPct > 0) append(" · 워밍 ${warmthPct}%")
                        }
                        ThemeOptionCheckRow(
                            label = tr("보기 방식 · 단 수 · 워밍", "Layout · Columns · Warmth"),
                            detail = layoutSummary,
                            checked = incLayout,
                            onCheckedChange = { incLayout = it }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) { Text(tr("취소", "Cancel")) }
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.accentPrimary)
                        .clickable {
                            val finalName = name.trim().ifBlank {
                                if (isAppTheme) "커스텀 앱 테마" else "커스텀 책 테마"
                            }
                            val builtTypography = if (includeTypography) {
                                ReaderTypographyPreset(
                                    fontFamily = if (incFont) currentSettings.fontFamily else null,
                                    customFontName = if (incFont) currentSettings.customFontPath?.substringAfterLast('/') else null,
                                    customFontPath = if (incFont) currentSettings.customFontPath else null,
                                    fontSizeSp = if (incFontSize) fontSizeSp else null,
                                    letterSpacingSp = if (incLetterSpacing) letterSpacingSp else null,
                                    lineHeightMultiplier = if (incLineHeight) lineHeightMult else null,
                                    paragraphSpacingDp = if (incParagraphSpacing) paragraphSpacingDp else null,
                                    marginLeftDp = if (incMargins) currentSettings.marginLeftDp else null,
                                    marginRightDp = if (incMargins) currentSettings.marginRightDp else null,
                                    marginTopDp = if (incMargins) currentSettings.marginTopDp else null,
                                    marginBottomDp = if (incMargins) currentSettings.marginBottomDp else null,
                                    textAlignMode = if (incTextStyle) currentSettings.textAlignMode else null,
                                    textBold = if (incTextStyle) currentSettings.textBold else null,
                                    textItalic = if (incTextStyle) currentSettings.textItalic else null,
                                    textUnderline = if (incTextStyle) currentSettings.textUnderline else null,
                                    textShadow = if (incTextStyle) currentSettings.textShadow else null,
                                    textAntiAlias = if (incTextStyle) currentSettings.textAntiAlias else null,
                                    breakByCharacter = if (incTextStyle) currentSettings.breakByCharacter else null,
                                    tightSpacing = if (incTextStyle) currentSettings.tightSpacing else null,
                                    verticalAlignMode = if (incTextStyle) currentSettings.verticalAlignMode else null,
                                    verticalTextMode = if (incTextStyle) currentSettings.verticalTextMode else null,
                                    readingMode = if (incLayout) currentSettings.readingMode else null,
                                    epubColumnsPerScreen = if (incLayout) currentSettings.epubColumnsPerScreen else null,
                                    epubCenterEachColumn = if (incLayout) currentSettings.epubCenterEachColumn else null,
                                    epubOriginalCssMode = if (incLayout) currentSettings.epubOriginalCssMode else null,
                                    splitLongParagraphsInPaged = if (incLayout) currentSettings.splitLongParagraphsInPaged else null,
                                    warmthAlpha = if (incLayout) currentSettings.warmthAlpha else null
                                ).takeIf { it.hasAny }
                            } else null

                            onSave(
                                CustomThemePreset(
                                    name = finalName,
                                    isAppTheme = isAppTheme,
                                    backgroundHex = bgHex,
                                    textHex = textHex,
                                    accentHex = accentHex,
                                    isDark = CustomThemeCodec.isDarkColor(bgHex),
                                    typography = builtTypography,
                                    updatedAt = System.currentTimeMillis()
                                )
                            )
                            onDismiss()
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(tr("저장 및 적용", "Save & Apply"), color = colors.onAccentPrimary, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }

    when (pickingTarget) {
        "bg" -> ColorPalettePickerDialog(
            title = tr("배경 색상 선택", "Pick Background Color"),
            initialColorHex = bgHex,
            previewBackgroundHex = bgHex,
            previewTextHex = textHex,
            isEditingBackground = true,
            onSelectColor = { bgHex = it },
            onSelectCompanionColor = { textHex = it },
            onReset = { bgHex = initialBgHex },
            onDismiss = { pickingTarget = null }
        )
        "text" -> ColorPalettePickerDialog(
            title = tr("글씨 색상 선택", "Pick Text Color"),
            initialColorHex = textHex,
            previewBackgroundHex = bgHex,
            previewTextHex = textHex,
            isEditingBackground = false,
            onSelectColor = { textHex = it },
            onSelectCompanionColor = { bgHex = it },
            onReset = { textHex = initialTextHex },
            onDismiss = { pickingTarget = null }
        )
        "accent" -> ColorPalettePickerDialog(
            title = tr("강조 색상 선택", "Pick Accent Color"),
            initialColorHex = accentHex,
            previewBackgroundHex = bgHex,
            previewTextHex = accentHex,
            isEditingBackground = false,
            onSelectColor = { accentHex = it },
            onReset = { accentHex = initialAccentHex },
            onDismiss = { pickingTarget = null }
        )
    }
}

@Composable
private fun ThemeOptionSliderItem(
    label: String,
    valueText: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    val colors = RebookTokens.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onCheckedChange(!checked) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = checked,
                    onCheckedChange = onCheckedChange,
                    modifier = Modifier.size(32.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (checked) colors.foreground else colors.foregroundMuted
                )
            }
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall,
                color = if (checked) colors.accentPrimary else colors.foregroundSubtle
            )
        }
        if (checked) {
            Slider(
                value = value.coerceIn(range.start, range.endInclusive),
                onValueChange = onValueChange,
                valueRange = range,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 28.dp)
            )
        }
    }
}

@Composable
private fun ThemeOptionCheckRow(
    label: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = RebookTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.size(32.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = if (checked) colors.foreground else colors.foregroundMuted
            )
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.foregroundSubtle,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ThemeColorPickRow(
    label: String,
    hex: Long,
    onClick: () -> Unit
) {
    val colors = RebookTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surface)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.foreground)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color(hex))
                    .border(1.dp, colors.borderStrong, CircleShape)
            )
            RebookChip(label = tr("팔레트", "Palette"), leadingIcon = Icons.Outlined.Palette, onClick = onClick)
        }
    }
}

@Composable
fun ThemeImportDialog(
    title: String,
    onImportJson: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var jsonText by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = jsonText,
                onValueChange = { jsonText = it },
                label = { Text(tr("테마 JSON 붙여넣기", "Paste Theme JSON")) },
                minLines = 4,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = {
                onImportJson(jsonText)
                onDismiss()
            }) {
                Text(tr("가져오기", "Import"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("취소", "Cancel"))
            }
        }
    )
}
