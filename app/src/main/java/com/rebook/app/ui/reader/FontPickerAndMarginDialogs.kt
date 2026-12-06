package com.rebook.app.ui.reader

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rebook.app.domain.model.ReaderFontFamily
import com.rebook.app.domain.model.ReaderSettings
import com.rebook.app.reader.CustomFontItem
import com.rebook.app.reader.CustomFontManager
import com.rebook.app.ui.components.RebookBadge
import com.rebook.app.ui.components.RebookCard
import com.rebook.app.ui.components.RebookChip
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.theme.RebookTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private data class FontChoiceEntry(
    val id: String,
    val displayName: String,
    val badge: String,
    val builtIn: ReaderFontFamily? = null,
    val customPath: String? = null
)

/**
 * Dedicated full-height Font Picker modal supporting 160+ external TTF/OTF fonts
 * with instant search, List/Grid toggle, and live font preview.
 */
@Composable
fun FontPickerDialog(
    settings: ReaderSettings,
    customFonts: List<CustomFontItem>,
    embeddedBookFontPath: String? = null,
    onSelectBuiltIn: (ReaderFontFamily) -> Unit,
    onSelectCustom: (String) -> Unit,
    onImportFontFolder: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors
    var query by remember { mutableStateOf("") }
    var isGrid by remember { mutableStateOf(false) }

    val allEntries = remember(customFonts, embeddedBookFontPath) {
        val builtIns = ReaderFontFamily.entries.map {
            val badgeText = if (it == ReaderFontFamily.BOOK_ORIGINAL) {
                if (!embeddedBookFontPath.isNullOrBlank()) "EPUB 내장" else "EPUB · 기본"
            } else "기본"
            FontChoiceEntry(
                id = "builtin_${it.name}",
                displayName = it.label,
                badge = badgeText,
                builtIn = it,
                customPath = if (it == ReaderFontFamily.BOOK_ORIGINAL) embeddedBookFontPath else null
            )
        }
        val customs = customFonts.map {
            FontChoiceEntry(
                id = "custom_${it.filePath}",
                displayName = it.displayName,
                badge = it.formatLabel,
                customPath = it.filePath
            )
        }
        builtIns + customs
    }

    val filtered = remember(allEntries, query) {
        val q = query.trim()
        if (q.isEmpty()) allEntries
        else allEntries.filter {
            it.displayName.contains(q, ignoreCase = true) ||
                it.badge.contains(q, ignoreCase = true)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val shape = RoundedCornerShape(14.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .padding(horizontal = 14.dp)
                .clip(shape)
                .background(colors.surfaceElevated)
                .border(1.dp, colors.borderStrong, shape)
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("폰트 선택", style = MaterialTheme.typography.titleLarge, color = colors.foreground)
                    RebookBadge(text = "${filtered.size}개")
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    RebookChip(
                        label = "폴더 추가",
                        leadingIcon = Icons.Outlined.FolderOpen,
                        onClick = onImportFontFolder
                    )
                    IconButton(onClick = { isGrid = !isGrid }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = if (isGrid) Icons.Outlined.ViewAgenda else Icons.Outlined.GridView,
                            contentDescription = "리스트/격자 전환",
                            tint = colors.foregroundMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "닫기",
                            tint = colors.foregroundMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            RebookDivider()

            // Search bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = colors.foregroundSubtle,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            text = "폰트 이름 검색 (${allEntries.size}개)…",
                            color = colors.foregroundSubtle,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.foreground),
                        cursorBrush = SolidColor(colors.foreground),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            if (isGrid) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filtered, key = { it.id }) { entry ->
                        val selected = if (entry.builtIn != null) {
                            settings.customFontPath == null && settings.fontFamily == entry.builtIn
                        } else {
                            settings.customFontPath == entry.customPath
                        }
                        FontEntryGridCard(
                            entry = entry,
                            selected = selected,
                            onClick = {
                                if (entry.builtIn != null) onSelectBuiltIn(entry.builtIn)
                                else if (entry.customPath != null) onSelectCustom(entry.customPath)
                                onDismiss()
                            }
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filtered, key = { it.id }) { entry ->
                        val selected = if (entry.builtIn != null) {
                            settings.customFontPath == null && settings.fontFamily == entry.builtIn
                        } else {
                            settings.customFontPath == entry.customPath
                        }
                        FontEntryListRow(
                            entry = entry,
                            selected = selected,
                            onClick = {
                                if (entry.builtIn != null) onSelectBuiltIn(entry.builtIn)
                                else if (entry.customPath != null) onSelectCustom(entry.customPath)
                                onDismiss()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberEntryFontFamily(entry: FontChoiceEntry): FontFamily {
    val loaded by produceState<FontFamily?>(initialValue = null, entry.customPath, entry.builtIn) {
        value = if (entry.customPath != null) {
            withContext(Dispatchers.IO) { CustomFontManager.loadFontFamily(entry.customPath) }
        } else {
            when (entry.builtIn) {
                ReaderFontFamily.BOOK_ORIGINAL -> FontFamily.Serif
                ReaderFontFamily.SANS -> FontFamily.SansSerif
                ReaderFontFamily.SERIF -> FontFamily.Serif
                ReaderFontFamily.MONO -> FontFamily.Monospace
                ReaderFontFamily.CURSIVE -> FontFamily.Cursive
                null -> FontFamily.Default
            }
        }
    }
    return loaded ?: FontFamily.Default
}

@Composable
private fun FontEntryListRow(
    entry: FontChoiceEntry,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = RebookTokens.colors
    val previewFamily = rememberEntryFontFamily(entry)

    RebookCard(
        onClick = onClick,
        borderColor = if (selected) colors.accentPrimary else colors.borderSubtle
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = entry.displayName,
                        color = colors.foreground,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    RebookBadge(text = entry.badge)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "다람쥐 헌 쳇바퀴에 타고파 · ABC 123",
                    color = colors.foregroundMuted,
                    fontFamily = previewFamily,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (selected) {
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = "Selected",
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun FontEntryGridCard(
    entry: FontChoiceEntry,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = RebookTokens.colors
    val previewFamily = rememberEntryFontFamily(entry)

    RebookCard(
        onClick = onClick,
        borderColor = if (selected) colors.accentPrimary else colors.borderSubtle
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                RebookBadge(text = entry.badge)
                if (selected) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = "Selected",
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
            Text(
                text = "가나다라 Aa",
                color = colors.foreground,
                fontFamily = previewFamily,
                fontSize = 17.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = entry.displayName,
                color = colors.foregroundMuted,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Direct numeric input modal for independent Left / Right / Top / Bottom page margins (dp).
 */
@Composable
fun MarginSettingsDialog(
    settings: ReaderSettings,
    onApply: (left: Float, right: Float, top: Float, bottom: Float) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors
    var leftStr by remember { mutableStateOf(settings.marginLeftDp.roundToInt().toString()) }
    var rightStr by remember { mutableStateOf(settings.marginRightDp.roundToInt().toString()) }
    var topStr by remember { mutableStateOf(settings.marginTopDp.roundToInt().toString()) }
    var bottomStr by remember { mutableStateOf(settings.marginBottomDp.roundToInt().toString()) }

    Dialog(onDismissRequest = onDismiss) {
        val shape = RoundedCornerShape(14.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surfaceElevated)
                .border(1.dp, colors.borderStrong, shape)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("세부 여백 설정 (dp)", style = MaterialTheme.typography.titleMedium, color = colors.foreground)
                TextButton(onClick = {
                    leftStr = "22"
                    rightStr = "22"
                    topStr = "48"
                    bottomStr = "48"
                }) {
                    Text("기본값")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = leftStr,
                    onValueChange = { leftStr = it.filter { ch -> ch.isDigit() }.take(3) },
                    label = { Text("왼쪽 (dp)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = rightStr,
                    onValueChange = { rightStr = it.filter { ch -> ch.isDigit() }.take(3) },
                    label = { Text("오른쪽 (dp)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = topStr,
                    onValueChange = { topStr = it.filter { ch -> ch.isDigit() }.take(3) },
                    label = { Text("위쪽 (dp)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = bottomStr,
                    onValueChange = { bottomStr = it.filter { ch -> ch.isDigit() }.take(3) },
                    label = { Text("아래쪽 (dp)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) { Text("취소") }
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.accentPrimary)
                        .clickable {
                            val l = (leftStr.toFloatOrNull() ?: settings.marginLeftDp).coerceIn(0f, 200f)
                            val r = (rightStr.toFloatOrNull() ?: settings.marginRightDp).coerceIn(0f, 200f)
                            val t = (topStr.toFloatOrNull() ?: settings.marginTopDp).coerceIn(0f, 200f)
                            val b = (bottomStr.toFloatOrNull() ?: settings.marginBottomDp).coerceIn(0f, 200f)
                            onApply(l, r, t, b)
                            onDismiss()
                        }
                        .padding(horizontal = 18.dp, vertical = 9.dp)
                ) {
                    Text("적용", color = colors.onAccentPrimary, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/**
 * Interactive HSV 2D Color Palette Picker modal for choosing custom reader Background or Font colors.
 */
@Composable
fun ColorPalettePickerDialog(
    title: String,
    initialColorHex: Long,
    previewBackgroundHex: Long,
    previewTextHex: Long,
    isEditingBackground: Boolean,
    onSelectColor: (Long) -> Unit,
    onSelectCompanionColor: ((Long) -> Unit)? = null,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors

    val initHsv = remember(initialColorHex) {
        FloatArray(3).also { hsv ->
            AndroidColor.colorToHSV(Color(initialColorHex).toArgb(), hsv)
        }
    }
    var hue by remember { mutableFloatStateOf(initHsv[0]) }
    var sat by remember { mutableFloatStateOf(initHsv[1]) }
    var value by remember { mutableFloatStateOf(initHsv[2]) }
    var selectedCompanionHex by remember { mutableStateOf<Long?>(null) }
    // 0 = Auto, 1 = Light tone recommendations, 2 = Dark tone recommendations
    var recommendToneMode by remember { mutableIntStateOf(0) }

    val pickedArgb = AndroidColor.HSVToColor(floatArrayOf(hue, sat, value))
    val pickedHex = (pickedArgb.toLong() and 0xFFFFFFFFL)
    val pickedColor = Color(pickedHex)

    var hexInput by remember(pickedHex) {
        mutableStateOf(String.format("#%06X", pickedArgb and 0xFFFFFF))
    }

    val recommendations = remember(pickedHex, isEditingBackground, recommendToneMode) {
        recommendHarmoniousCompanionColors(pickedHex, isEditingBackground, recommendToneMode)
    }

    val quickSwatches = if (isEditingBackground) {
        listOf(
            0xFFFFFFFFL, 0xFFFCFCFB, 0xFFF6EFE2, 0xFFFDF6E3, 0xFFEBF5EB, 0xFFE8F1FA,
            0xFF2B2D30, 0xFF1E1E22, 0xFF181A1F, 0xFF121214, 0xFF09090B, 0xFF000000
        )
    } else {
        listOf(
            0xFF000000, 0xFF18181B, 0xFF3A2E21, 0xFF263238, 0xFF1B4332, 0xFF1E3A8A,
            0xFF71717A, 0xFFA1A1AA, 0xFFD8DCE3, 0xFFE4E4E7, 0xFFF4F4F5, 0xFFFFFFFF
        )
    }

    Dialog(onDismissRequest = onDismiss) {
        val shape = RoundedCornerShape(14.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surfaceElevated)
                .border(1.dp, colors.borderStrong, shape)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = colors.foreground)
                TextButton(onClick = {
                    onReset()
                    onDismiss()
                }) {
                    Text("기본값")
                }
            }

            // Live reading sample preview with WCAG contrast ratio
            val effectiveBgHex = if (isEditingBackground) pickedHex else (selectedCompanionHex ?: previewBackgroundHex)
            val effectiveInkHex = if (isEditingBackground) (selectedCompanionHex ?: previewTextHex) else pickedHex
            val previewBg = Color(effectiveBgHex)
            val previewInk = Color(effectiveInkHex)
            val contrast = remember(effectiveBgHex, effectiveInkHex) {
                wcagContrastRatio(effectiveBgHex, effectiveInkHex)
            }
            val contrastBadge = when {
                contrast >= 7.0 -> String.format("%.1f:1 · 매우 선명", contrast)
                contrast >= 4.5 -> String.format("%.1f:1 · 양호", contrast)
                else -> String.format("%.1f:1 · 대비 낮음", contrast)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(previewBg)
                    .border(1.dp, colors.borderStrong, RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "다람쥐 헌 쳇바퀴에 타고파 · Preview Aa",
                    color = previewInk,
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = "가독성 대비 $contrastBadge",
                    color = previewInk.copy(alpha = 0.72f),
                    style = MaterialTheme.typography.labelSmall
                )
            }

            // 2D Saturation x Value (Brightness) Palette Box
            val pureHueColor = Color(AndroidColor.HSVToColor(floatArrayOf(hue, 1f, 1f)))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, colors.borderStrong, RoundedCornerShape(10.dp))
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            sat = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            value = (1f - offset.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            sat = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            value = (1f - change.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxWidth().height(170.dp)) {
                    drawRect(
                        brush = Brush.horizontalGradient(listOf(Color.White, pureHueColor))
                    )
                    drawRect(
                        brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black))
                    )
                    val cx = sat * size.width
                    val cy = (1f - value) * size.height
                    drawCircle(
                        color = Color.White,
                        radius = 10.dp.toPx(),
                        center = Offset(cx, cy),
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                    drawCircle(
                        color = Color.Black,
                        radius = 12.dp.toPx(),
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.dp.toPx())
                    )
                }
            }

            // 360-degree Rainbow Hue Slider Bar
            val rainbowColors = remember {
                listOf(
                    Color(0xFFFF0000), Color(0xFFFFFF00), Color(0xFF00FF00),
                    Color(0xFF00FFFF), Color(0xFF0000FF), Color(0xFFFF00FF), Color(0xFFFF0000)
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .border(1.dp, colors.borderStrong, RoundedCornerShape(999.dp))
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            hue = ((offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f) * 360f)
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            hue = ((change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f) * 360f)
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxWidth().height(26.dp)) {
                    drawRect(brush = Brush.horizontalGradient(rainbowColors))
                    val x = (hue / 360f) * size.width
                    drawCircle(
                        color = Color.White,
                        radius = 10.dp.toPx(),
                        center = Offset(x, size.height / 2f),
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                }
            }

            // Quick Preset Swatches (2 rows of 6)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                quickSwatches.chunked(6).forEach { rowSwatches ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        rowSwatches.forEach { hex ->
                            val isMatch = (hex and 0xFFFFFFL) == (pickedHex and 0xFFFFFFL)
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color(hex))
                                    .border(
                                        width = if (isMatch) 2.5.dp else 1.dp,
                                        color = if (isMatch) colors.accentPrimary else colors.borderStrong,
                                        shape = CircleShape
                                    )
                                    .clickable {
                                        val hsv = FloatArray(3)
                                        AndroidColor.colorToHSV(Color(hex).toArgb(), hsv)
                                        hue = hsv[0]
                                        sat = hsv[1]
                                        value = hsv[2]
                                    }
                            )
                        }
                    }
                }
            }

            // Harmonious Companion Color Recommendations (2-column grid + Auto/Light/Dark tone selector)
            if (onSelectCompanionColor != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isEditingBackground) "어울리는 추천 글씨색" else "어울리는 추천 배경색",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.foregroundMuted
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(0 to "자동", 1 to "라이트", 2 to "다크").forEach { (mode, lbl) ->
                                RebookChip(
                                    label = lbl,
                                    selected = recommendToneMode == mode,
                                    onClick = { recommendToneMode = mode }
                                )
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        recommendations.chunked(2).forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                rowItems.forEach { (label, recHex) ->
                                    val isRecSelected = selectedCompanionHex == recHex
                                    val chipBg = if (isEditingBackground) pickedColor else Color(recHex)
                                    val chipInk = if (isEditingBackground) Color(recHex) else pickedColor
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(chipBg)
                                            .border(
                                                width = if (isRecSelected) 2.dp else 1.dp,
                                                color = if (isRecSelected) colors.accentPrimary else colors.borderStrong,
                                                shape = RoundedCornerShape(8.dp)
                                            )
                                            .clickable {
                                                selectedCompanionHex = if (isRecSelected) null else recHex
                                            }
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Text(
                                            text = "Aa",
                                            color = chipInk,
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                        Text(
                                            text = label,
                                            color = chipInk.copy(alpha = 0.88f),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (rowItems.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            // Hex input + Apply
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = hexInput,
                    onValueChange = { raw ->
                        hexInput = raw.take(7)
                        val cleaned = raw.trim().removePrefix("#")
                        if (cleaned.length == 6) {
                            cleaned.toLongOrNull(16)?.let { rgb ->
                                val argb = (0xFF000000L or rgb).toInt()
                                val hsv = FloatArray(3)
                                AndroidColor.colorToHSV(argb, hsv)
                                hue = hsv[0]
                                sat = hsv[1]
                                value = hsv[2]
                            }
                        }
                    },
                    singleLine = true,
                    label = { Text("HEX") },
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onDismiss) { Text("취소") }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.accentPrimary)
                        .clickable {
                            onSelectColor(pickedHex)
                            selectedCompanionHex?.let { comp -> onSelectCompanionColor?.invoke(comp) }
                            onDismiss()
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text("적용", color = colors.onAccentPrimary, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

private fun relativeLuminance(hex: Long): Double {
    val argb = hex.toInt()
    fun linear(channel: Int): Double {
        val c = channel / 255.0
        return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
    }
    val r = linear((argb shr 16) and 0xFF)
    val g = linear((argb shr 8) and 0xFF)
    val b = linear(argb and 0xFF)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

private fun wcagContrastRatio(hexA: Long, hexB: Long): Double {
    val l1 = relativeLuminance(hexA)
    val l2 = relativeLuminance(hexB)
    val hi = maxOf(l1, l2)
    val lo = minOf(l1, l2)
    return (hi + 0.05) / (lo + 0.05)
}

private fun recommendHarmoniousCompanionColors(
    baseHex: Long,
    isBaseBackground: Boolean,
    toneMode: Int = 0 // 0 = Auto, 1 = Light, 2 = Dark
): List<Pair<String, Long>> {
    val hsv = FloatArray(3)
    AndroidColor.colorToHSV(baseHex.toInt(), hsv)
    val baseHue = hsv[0]
    val baseLum = relativeLuminance(baseHex)

    fun hsvHex(h: Float, s: Float, v: Float): Long {
        return AndroidColor.HSVToColor(floatArrayOf((h % 360f + 360f) % 360f, s.coerceIn(0f, 1f), v.coerceIn(0f, 1f)))
            .toLong() and 0xFFFFFFFFL
    }

    val wantLightCompanion = when (toneMode) {
        1 -> true
        2 -> false
        else -> if (isBaseBackground) baseLum <= 0.35 else baseLum < 0.35
    }

    val candidates = if (isBaseBackground) {
        if (!wantLightCompanion) {
            listOf(
                "동일계열 잉크" to hsvHex(baseHue, 0.26f, 0.14f),
                "딥 차콜" to 0xFF18181BL,
                "웜 세피아" to 0xFF33261AL,
                "딥 네이비" to 0xFF172554L,
                "포레스트" to 0xFF143326L,
                "에스프레소" to 0xFF2B1D14L
            )
        } else {
            listOf(
                "동일계열 라이트" to hsvHex(baseHue, 0.12f, 0.93f),
                "클린 화이트" to 0xFFF4F4F5L,
                "웜 크림" to 0xFFEDE3D2L,
                "아이스 블루" to 0xFFDCE6F2L,
                "세이지 미스트" to 0xFFD6EADFL,
                "소프트 펄" to 0xFFE5E7EBL
            )
        }
    } else {
        if (wantLightCompanion) {
            listOf(
                "동일계열 페이퍼" to hsvHex(baseHue, 0.05f, 0.98f),
                "퓨어 페이퍼" to 0xFFFCFCFBL,
                "클래식 세피아" to 0xFFF6EFE2L,
                "소프트 세이지" to 0xFFEDF6F0L,
                "쿨 미스트" to 0xFFF0F4FAL,
                "웜 아이보리" to 0xFFFDF8EEL
            )
        } else {
            listOf(
                "동일계열 딥다크" to hsvHex(baseHue, 0.22f, 0.12f),
                "슬레이트" to 0xFF181A1FL,
                "노드 미드나잇" to 0xFF242933L,
                "에스프레소" to 0xFF1E1916L,
                "AMOLED" to 0xFF09090BL,
                "딥 포레스트" to 0xFF101F18L
            )
        }
    }
    return candidates.sortedByDescending { wcagContrastRatio(baseHex, it.second) }
}
