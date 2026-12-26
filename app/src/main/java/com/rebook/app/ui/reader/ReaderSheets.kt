package com.rebook.app.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import android.widget.Toast
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rebook.app.domain.model.AnnotationType
import com.rebook.app.domain.model.AppLanguage
import com.rebook.app.domain.model.BookAnnotation
import com.rebook.app.domain.model.CustomThemePreset
import com.rebook.app.domain.model.HighlightTone
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.domain.model.ReaderFontFamily
import com.rebook.app.domain.model.ReaderSettings
import com.rebook.app.domain.model.ReaderTheme
import com.rebook.app.domain.model.ReadingMode
import com.rebook.app.domain.model.TextAlignMode
import com.rebook.app.domain.model.VerticalAlignMode
import com.rebook.app.reader.CustomFontItem
import com.rebook.app.reader.TtsState
import com.rebook.app.ui.components.CustomThemeCreatorDialog
import com.rebook.app.ui.components.RebookBadge
import com.rebook.app.ui.components.RebookCard
import com.rebook.app.ui.components.RebookChip
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.components.RebookExpandableSection
import com.rebook.app.ui.components.RebookSectionHeader
import com.rebook.app.ui.components.ThemeImportDialog
import com.rebook.app.ui.components.exportCustomThemes
import com.rebook.app.ui.i18n.localizedLabel
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.theme.RebookTokens
import com.rebook.app.ui.theme.toSurfaceColors
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TypographySettingsSheet(
    settings: ReaderSettings,
    customFonts: List<CustomFontItem>,
    embeddedBookFontPath: String? = null,
    customReaderThemes: List<CustomThemePreset> = emptyList(),
    isAutoScrolling: Boolean,
    onUpdateSettings: ((ReaderSettings) -> ReaderSettings) -> Unit,
    onSaveCustomReaderTheme: (CustomThemePreset) -> Unit = {},
    onDeleteCustomReaderTheme: (String) -> Unit = {},
    onImportCustomReaderThemes: (String, (Int) -> Unit) -> Unit = { _, _ -> },
    onImportFontFolder: () -> Unit,
    onPickBackgroundImage: () -> Unit,
    onClearBackgroundImage: () -> Unit,
    onToggleAutoScroll: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors
    val context = LocalContext.current
    var isExpanded by remember { mutableStateOf(false) }
    val heightFraction by animateFloatAsState(
        targetValue = if (isExpanded) 0.94f else 0.50f,
        label = "settings_sheet_height"
    )
    var showReaderThemeCreator by remember { mutableStateOf(false) }
    var showReaderThemeImport by remember { mutableStateOf(false) }

    BackHandler(onBack = onDismiss)

    Box(modifier = Modifier.fillMaxSize()) {
        // Transparent top scrim so live book changes remain 100% visible; tap outside sheet to dismiss
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        )

        val sheetShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(heightFraction)
                .clip(sheetShape)
                .background(colors.surface)
                .border(1.dp, colors.borderStrong, sheetShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .navigationBarsPadding()
        ) {
            // Fixed draggable header bar ONLY — scrolling options below NEVER moves the sheet
            var headerDragAccum = 0f
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(isExpanded) {
                        detectVerticalDragGestures(
                            onDragStart = { headerDragAccum = 0f },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                headerDragAccum += dragAmount
                            },
                            onDragEnd = {
                                when {
                                    headerDragAccum < -45f -> isExpanded = true
                                    headerDragAccum > 70f && isExpanded -> isExpanded = false
                                    headerDragAccum > 90f && !isExpanded -> onDismiss()
                                }
                                headerDragAccum = 0f
                            }
                        )
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(colors.borderStrong)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = tr("화면 및 글꼴 설정", "Appearance & Typography"),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.foreground
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RebookChip(
                            label = if (isExpanded) tr("미리보기", "Preview") else tr("전체 보기", "Expand"),
                            selected = isExpanded,
                            onClick = { isExpanded = !isExpanded }
                        )
                        IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = tr("닫기", "Close"),
                                tint = colors.foregroundMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            RebookDivider()

            // Independently scrollable options container — stays pinned at current sheet height
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {

            // App Language Switcher
            RebookCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(tr("언어 / Language", "Language / 언어"), style = MaterialTheme.typography.bodyMedium, color = colors.foreground)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppLanguage.entries.forEach { lang ->
                            RebookChip(
                                label = lang.label,
                                selected = settings.appLanguage == lang,
                                onClick = { onUpdateSettings { it.copy(appLanguage = lang) } }
                            )
                        }
                    }
                }
            }

            // Paper Themes
            RebookSectionHeader(title = tr("배경 테마", "Reading Surface"))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReaderTheme.entries.forEach { theme ->
                    val surface = theme.toSurfaceColors()
                    val selected = settings.readerTheme == theme
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(surface.background)
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) colors.accentPrimary else surface.chromeBorder,
                                shape = RoundedCornerShape(8.dp)
                            )
                            .clickable {
                                onUpdateSettings {
                                    it.copy(
                                        readerTheme = theme,
                                        customBackgroundHex = null,
                                        customTextColorHex = null
                                    )
                                }
                            }
                            .padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Aa",
                            color = surface.ink,
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = theme.localizedLabel(),
                            color = surface.mutedInk,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp)
                        )
                    }
                }
            }

            // Custom Background Color, Font Color (with full HSV Color Palette Picker) & Background Image
            var showBgColorPalette by remember { mutableStateOf(false) }
            var showTextColorPalette by remember { mutableStateOf(false) }
            val currentThemeSurface = settings.readerTheme.toSurfaceColors()
            val effectiveBgHex = settings.customBackgroundHex ?: (currentThemeSurface.background.toArgb().toLong() and 0xFFFFFFFFL)
            val effectiveInkHex = settings.customTextColorHex ?: (currentThemeSurface.ink.toArgb().toLong() and 0xFFFFFFFFL)

            RebookCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val bgSwatches = listOf(0xFFFCFCFB, 0xFFF6EFE2, 0xFFE8F5E9, 0xFF181A1F, 0xFF09090B)
                    val inkSwatches = listOf(0xFF18181B, 0xFF3A2E21, 0xFF1E3A8A, 0xFFD8DCE3, 0xFFF4F4F5)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("배경 색상", style = MaterialTheme.typography.bodyMedium, color = colors.foreground)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            bgSwatches.forEach { hex ->
                                val selected = settings.customBackgroundHex == hex
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(Color(hex))
                                        .border(if (selected) 2.dp else 1.dp, if (selected) colors.foreground else colors.borderStrong, CircleShape)
                                        .clickable { onUpdateSettings { it.copy(customBackgroundHex = hex) } }
                                )
                            }
                            RebookChip(
                                label = "팔레트",
                                leadingIcon = Icons.Outlined.Palette,
                                onClick = { showBgColorPalette = true }
                            )
                        }
                    }

                    RebookDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("글씨 색상", style = MaterialTheme.typography.bodyMedium, color = colors.foreground)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            inkSwatches.forEach { hex ->
                                val selected = settings.customTextColorHex == hex
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(Color(hex))
                                        .border(if (selected) 2.dp else 1.dp, if (selected) colors.accentPrimary else colors.borderStrong, CircleShape)
                                        .clickable { onUpdateSettings { it.copy(customTextColorHex = hex) } }
                                )
                            }
                            RebookChip(
                                label = "팔레트",
                                leadingIcon = Icons.Outlined.Palette,
                                onClick = { showTextColorPalette = true }
                            )
                        }
                    }

                    RebookDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("배경 이미지", style = MaterialTheme.typography.bodyMedium, color = colors.foreground)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            RebookChip(
                                label = if (settings.backgroundImagePath != null) "이미지 변경" else "이미지 선택",
                                leadingIcon = Icons.Outlined.Image,
                                onClick = onPickBackgroundImage
                            )
                            if (settings.backgroundImagePath != null) {
                                RebookChip(label = "제거", onClick = onClearBackgroundImage)
                            }
                        }
                    }
                }
            }

            if (showBgColorPalette) {
                ColorPalettePickerDialog(
                    title = tr("배경 색상 팔레트", "Background Color Palette"),
                    initialColorHex = effectiveBgHex,
                    previewBackgroundHex = effectiveBgHex,
                    previewTextHex = effectiveInkHex,
                    isEditingBackground = true,
                    onSelectColor = { hex -> onUpdateSettings { it.copy(customBackgroundHex = hex) } },
                    onSelectCompanionColor = { inkHex -> onUpdateSettings { it.copy(customTextColorHex = inkHex) } },
                    onReset = { onUpdateSettings { it.copy(customBackgroundHex = null) } },
                    onDismiss = { showBgColorPalette = false }
                )
            }

            if (showTextColorPalette) {
                ColorPalettePickerDialog(
                    title = tr("글씨 색상 팔레트", "Text Color Palette"),
                    initialColorHex = effectiveInkHex,
                    previewBackgroundHex = effectiveBgHex,
                    previewTextHex = effectiveInkHex,
                    isEditingBackground = false,
                    onSelectColor = { hex -> onUpdateSettings { it.copy(customTextColorHex = hex) } },
                    onSelectCompanionColor = { bgHex -> onUpdateSettings { it.copy(customBackgroundHex = bgHex) } },
                    onReset = { onUpdateSettings { it.copy(customTextColorHex = null) } },
                    onDismiss = { showTextColorPalette = false }
                )
            }

            // Custom Reader Themes (Create / Save / Apply / Delete / Import / Export)
            RebookCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(tr("내 책 테마", "Custom Reader Themes"), style = MaterialTheme.typography.bodyMedium, color = colors.foreground)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            RebookChip(
                                label = tr("만들기", "Create"),
                                leadingIcon = Icons.Outlined.Add,
                                onClick = { showReaderThemeCreator = true }
                            )
                            RebookChip(
                                label = tr("가져오기", "Import"),
                                leadingIcon = Icons.Outlined.Download,
                                onClick = { showReaderThemeImport = true }
                            )
                            RebookChip(
                                label = tr("내보내기", "Export"),
                                leadingIcon = Icons.Outlined.IosShare,
                                onClick = { exportCustomThemes(context, customReaderThemes, "Rebook Reader Themes") }
                            )
                        }
                    }
                    if (customReaderThemes.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            customReaderThemes.chunked(2).forEach { rowPresets ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    rowPresets.forEach { preset ->
                                        val isSel = settings.customBackgroundHex == preset.backgroundHex &&
                                            settings.customTextColorHex == preset.textHex
                                        val typoSummary = preset.typography?.shortSummary(
                                            isEnglish = settings.appLanguage == AppLanguage.EN
                                        ).orEmpty()
                                        Row(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(Color(preset.backgroundHex))
                                                .border(
                                                    if (isSel) 2.dp else 1.dp,
                                                    if (isSel) colors.accentPrimary else colors.borderStrong,
                                                    RoundedCornerShape(8.dp)
                                                )
                                                .clickable {
                                                    onUpdateSettings { current ->
                                                        val withColors = current.copy(
                                                            customBackgroundHex = preset.backgroundHex,
                                                            customTextColorHex = preset.textHex
                                                        )
                                                        preset.typography?.applyTo(withColors) { fileName ->
                                                            com.rebook.app.reader.CustomFontManager.resolveInstalledFontByFileName(context, fileName)
                                                        } ?: withColors
                                                    }
                                                }
                                                .padding(horizontal = 10.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f).padding(end = 4.dp)) {
                                                Text(
                                                    text = preset.name,
                                                    color = Color(preset.textHex),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (typoSummary.isNotBlank()) {
                                                    Text(
                                                        text = typoSummary,
                                                        color = Color(preset.textHex).copy(alpha = 0.72f),
                                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            Icon(
                                                imageVector = Icons.Outlined.Close,
                                                contentDescription = "Delete",
                                                tint = Color(preset.textHex).copy(alpha = 0.7f),
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .clickable { onDeleteCustomReaderTheme(preset.id) }
                                            )
                                        }
                                    }
                                    if (rowPresets.size == 1) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (showReaderThemeCreator) {
                CustomThemeCreatorDialog(
                    isAppTheme = false,
                    initialBgHex = effectiveBgHex,
                    initialTextHex = effectiveInkHex,
                    currentSettings = settings,
                    onSave = { preset -> onSaveCustomReaderTheme(preset) },
                    onDismiss = { showReaderThemeCreator = false }
                )
            }

            if (showReaderThemeImport) {
                ThemeImportDialog(
                    title = tr("책 테마 가져오기 (JSON)", "Import Reader Theme (JSON)"),
                    onImportJson = { json ->
                        onImportCustomReaderThemes(json) { count ->
                            Toast.makeText(
                                context,
                                if (count > 0) "${count}개 책 테마를 가져왔습니다" else "유효한 테마 JSON이 아닙니다",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    onDismiss = { showReaderThemeImport = false }
                )
            }

            // Font Picker Launcher (dedicated modal for 160+ fonts) & Reading Mode
            var showFontPicker by remember { mutableStateOf(false) }
            var showMarginDialog by remember { mutableStateOf(false) }

            val activeFontName = remember(settings.customFontPath, settings.fontFamily, customFonts) {
                if (settings.customFontPath != null) {
                    customFonts.firstOrNull { it.filePath == settings.customFontPath }?.displayName
                        ?: settings.customFontPath.substringAfterLast('/').substringBeforeLast('.')
                } else {
                    settings.fontFamily.label
                }
            }

            RebookCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("폰트", style = MaterialTheme.typography.bodyMedium, color = colors.foreground)
                            Text(
                                text = "$activeFontName · 총 ${customFonts.size + ReaderFontFamily.entries.size}개",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.foregroundSubtle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            RebookChip(
                                label = tr("책 내장 원본", "Original"),
                                selected = settings.customFontPath == null && settings.fontFamily == ReaderFontFamily.BOOK_ORIGINAL,
                                onClick = {
                                    onUpdateSettings {
                                        it.copy(fontFamily = ReaderFontFamily.BOOK_ORIGINAL, customFontPath = null)
                                    }
                                }
                            )
                            RebookChip(
                                label = "폰트 선택",
                                selected = true,
                                onClick = { showFontPicker = true }
                            )
                            RebookChip(
                                label = "폴더 추가",
                                leadingIcon = Icons.Outlined.FolderOpen,
                                onClick = onImportFontFolder
                            )
                        }
                    }

                    RebookDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("보기 방식", style = MaterialTheme.typography.bodyMedium, color = colors.foreground)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ReadingMode.entries.forEach { mode ->
                                RebookChip(
                                    label = mode.label,
                                    selected = settings.readingMode == mode,
                                    onClick = { onUpdateSettings { it.copy(readingMode = mode) } }
                                )
                            }
                        }
                    }

                    RebookDivider()

                    ToggleRow(
                        label = tr("EPUB 원본 CSS 모드 (출판사 디자인)", "EPUB Original CSS Mode"),
                        checked = settings.epubOriginalCssMode,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(epubOriginalCssMode = v) } }
                    )
                }
            }

            if (showFontPicker) {
                FontPickerDialog(
                    settings = settings,
                    customFonts = customFonts,
                    embeddedBookFontPath = embeddedBookFontPath,
                    onSelectBuiltIn = { family ->
                        onUpdateSettings { it.copy(fontFamily = family, customFontPath = null) }
                    },
                    onSelectCustom = { path ->
                        onUpdateSettings { it.copy(customFontPath = path) }
                    },
                    onImportFontFolder = onImportFontFolder,
                    onDismiss = { showFontPicker = false }
                )
            }

            if (showMarginDialog) {
                MarginSettingsDialog(
                    settings = settings,
                    onApply = { l, r, t, b ->
                        onUpdateSettings {
                            it.copy(
                                marginLeftDp = l,
                                marginRightDp = r,
                                marginTopDp = t,
                                marginBottomDp = b,
                                horizontalMarginDp = (l + r) / 2f,
                                verticalMarginDp = (t + b) / 2f
                            )
                        }
                    },
                    onDismiss = { showMarginDialog = false }
                )
            }

            // Core typography & margin sliders
            RebookCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SliderRow(
                        label = "글자 크기",
                        valueText = "${settings.fontSizeSp.roundToInt()} sp",
                        value = settings.fontSizeSp,
                        range = 12f..34f,
                        onValueChange = { v -> onUpdateSettings { it.copy(fontSizeSp = v) } }
                    )
                    RebookDivider()
                    SliderRow(
                        label = "자간 (글자 간격)",
                        valueText = String.format("%.1f sp", settings.letterSpacingSp),
                        value = settings.letterSpacingSp,
                        range = -0.5f..4.0f,
                        onValueChange = { v -> onUpdateSettings { it.copy(letterSpacingSp = v) } }
                    )
                    RebookDivider()
                    SliderRow(
                        label = "줄 간격",
                        valueText = String.format("%.2fx", settings.lineHeightMultiplier),
                        value = settings.lineHeightMultiplier,
                        range = 1.1f..2.4f,
                        onValueChange = { v -> onUpdateSettings { it.copy(lineHeightMultiplier = v) } }
                    )
                    RebookDivider()
                    SliderRow(
                        label = tr("문단 간격", "Paragraph Spacing"),
                        valueText = "${settings.paragraphSpacingDp.roundToInt()} dp",
                        value = settings.paragraphSpacingDp.coerceIn(0f, 200f),
                        range = 0f..200f,
                        step = 1f,
                        onValueChange = { v -> onUpdateSettings { it.copy(paragraphSpacingDp = v) } }
                    )
                    RebookDivider()
                    SliderRow(
                        label = "좌우 여백",
                        valueText = "좌 ${settings.marginLeftDp.roundToInt()} / 우 ${settings.marginRightDp.roundToInt()} dp",
                        value = settings.horizontalMarginDp.coerceIn(0f, 200f),
                        range = 0f..200f,
                        onValueChange = { v ->
                            onUpdateSettings {
                                it.copy(horizontalMarginDp = v, marginLeftDp = v, marginRightDp = v)
                            }
                        }
                    )
                    RebookDivider()
                    SliderRow(
                        label = "상하 여백",
                        valueText = "상 ${settings.marginTopDp.roundToInt()} / 하 ${settings.marginBottomDp.roundToInt()} dp",
                        value = settings.verticalMarginDp.coerceIn(0f, 200f),
                        range = 0f..200f,
                        onValueChange = { v ->
                            onUpdateSettings {
                                it.copy(verticalMarginDp = v, marginTopDp = v, marginBottomDp = v)
                            }
                        }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        RebookChip(
                            label = "좌/우/상/하 개별 숫자 입력",
                            onClick = { showMarginDialog = true }
                        )
                    }
                    RebookDivider()
                    SliderRow(
                        label = "워밍 필터 (블루라이트)",
                        valueText = "${(settings.warmthAlpha * 100 / 0.35f).roundToInt()}%",
                        value = settings.warmthAlpha,
                        range = 0f..0.35f,
                        onValueChange = { v -> onUpdateSettings { it.copy(warmthAlpha = v) } }
                    )
                    RebookDivider()
                    SliderRow(
                        label = "밝기",
                        valueText = if (settings.brightness < 0f) "Auto" else "${(settings.brightness * 100).roundToInt()}%",
                        value = if (settings.brightness < 0f) 0.5f else settings.brightness,
                        range = 0.05f..1f,
                        onValueChange = { v -> onUpdateSettings { it.copy(brightness = v) } }
                    )
                }
            }

            // Text Style & Typesetting Options (9 controls)
            RebookCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = tr("텍스트 스타일 · 정렬", "Text Style & Typesetting"),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.foreground
                    )
                    // 2-row quick style chips (굵게 / 기울임꼴 / 밑줄 / 그림자)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        RebookChip(
                            label = tr("굵게", "Bold"),
                            selected = settings.textBold,
                            onClick = { onUpdateSettings { it.copy(textBold = !it.textBold) } },
                            modifier = Modifier.weight(1f)
                        )
                        RebookChip(
                            label = tr("기울임꼴", "Italic"),
                            selected = settings.textItalic,
                            onClick = { onUpdateSettings { it.copy(textItalic = !it.textItalic) } },
                            modifier = Modifier.weight(1f)
                        )
                        RebookChip(
                            label = tr("밑줄", "Underline"),
                            selected = settings.textUnderline,
                            onClick = { onUpdateSettings { it.copy(textUnderline = !it.textUnderline) } },
                            modifier = Modifier.weight(1f)
                        )
                        RebookChip(
                            label = tr("그림자", "Shadow"),
                            selected = settings.textShadow,
                            onClick = { onUpdateSettings { it.copy(textShadow = !it.textShadow) } },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    RebookDivider()
                    ToggleRow(
                        label = tr("부드럽게 (안티에일리어싱)", "Smooth Text (Anti-Aliasing)"),
                        checked = settings.textAntiAlias,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(textAntiAlias = v) } }
                    )
                    ToggleRow(
                        label = tr("텍스트 양쪽 정렬", "Justify Text"),
                        checked = settings.textAlignMode == TextAlignMode.JUSTIFY,
                        onCheckedChange = { v ->
                            onUpdateSettings {
                                it.copy(textAlignMode = if (v) TextAlignMode.JUSTIFY else TextAlignMode.LEFT)
                            }
                        }
                    )
                    ToggleRow(
                        label = tr("단어가 아닌 글자 단위로 줄 나누기", "Break Lines by Character"),
                        checked = settings.breakByCharacter,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(breakByCharacter = v) } }
                    )
                    ToggleRow(
                        label = tr("촘촘하게 정렬", "Compact / Tight Spacing"),
                        checked = settings.tightSpacing,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(tightSpacing = v) } }
                    )
                    RebookDivider()
                    ToggleRow(
                        label = tr("텍스트 세로 쓰기 (전통 세로 읽기)", "Vertical Writing (Traditional)"),
                        checked = settings.verticalTextMode,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(verticalTextMode = v) } }
                    )
                }
            }

            // Paged Reading (가로 페이지 문단 분할 & 넘김 방향 설정)
            RebookCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("책 넘김 방향", style = MaterialTheme.typography.bodyMedium, color = colors.foreground)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PageTurnDirection.entries.forEach { dir ->
                                RebookChip(
                                    label = dir.label,
                                    selected = settings.pageTurnDirection == dir,
                                    onClick = { onUpdateSettings { it.copy(pageTurnDirection = dir) } }
                                )
                            }
                        }
                    }
                    RebookDivider()
                    ToggleRow(
                        label = "페이지 끝 문단 이어쓰기 (문단 나누기)",
                        checked = settings.splitLongParagraphsInPaged,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(splitLongParagraphsInPaged = v) } }
                    )
                    RebookDivider()
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = tr("한 화면 가로 페이지(단) 수", "Horizontal Pages (Columns)"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.foreground
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                0 to tr("자동(가로 2쪽)", "Auto (2P)"),
                                1 to tr("1쪽", "1P"),
                                2 to tr("2쪽", "2P"),
                                3 to tr("3쪽", "3P")
                            ).forEach { (cols, label) ->
                                RebookChip(
                                    label = label,
                                    selected = settings.epubColumnsPerScreen == cols,
                                    onClick = { onUpdateSettings { it.copy(epubColumnsPerScreen = cols) } }
                                )
                            }
                        }
                    }
                    RebookDivider()
                    ToggleRow(
                        label = tr("각 단을 영역 중앙에 균등 배치", "Center Each Column in Its Slot"),
                        checked = settings.epubCenterEachColumn,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(epubCenterEachColumn = v) } }
                    )
                    RebookDivider()
                    ToggleRow(
                        label = tr("PDF 가로 2페이지 양면 보기", "PDF Two-Page Spread in Landscape"),
                        checked = settings.pdfTwoPageInLandscape,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(pdfTwoPageInLandscape = v) } }
                    )
                }
            }

            // Quick Auto-Scroll toggle card
            RebookCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(tr("자동 스크롤", "Auto-Scroll (Teleprompter)"), style = MaterialTheme.typography.titleSmall)
                    RebookChip(
                        label = if (isAutoScrolling) tr("실행 중 · ${String.format("%.1fx", settings.autoScrollSpeed)}", "Running · ${String.format("%.1fx", settings.autoScrollSpeed)}") else tr("시작", "Start"),
                        selected = isAutoScrolling,
                        mono = true,
                        onClick = onToggleAutoScroll
                    )
                }
            }

            // Rebook Rule P3: Progressive Disclosure for Advanced Controls
            RebookExpandableSection(
                title = tr("고급 레이아웃 및 읽기 보조", "Advanced Layout & Assist"),
                statusLabel = buildString {
                    if (settings.bionicReading) append(tr("바이오닉 ", "Bionic "))
                    if (settings.focusMode) append(tr("집중 ", "Focus "))
                    if (isEmpty()) append(tr("기본값", "Default"))
                }.trim()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SliderRow(
                        label = tr("좌우 여백", "Side Margins"),
                        valueText = "${settings.horizontalMarginDp.roundToInt()} dp",
                        value = settings.horizontalMarginDp.coerceIn(0f, 200f),
                        range = 0f..200f,
                        onValueChange = { v -> onUpdateSettings { it.copy(horizontalMarginDp = v, marginLeftDp = v, marginRightDp = v) } }
                    )
                    SliderRow(
                        label = tr("문단 간격", "Paragraph Gap"),
                        valueText = "${settings.paragraphSpacingDp.roundToInt()} dp",
                        value = settings.paragraphSpacingDp.coerceIn(0f, 200f),
                        range = 0f..200f,
                        step = 1f,
                        onValueChange = { v -> onUpdateSettings { it.copy(paragraphSpacingDp = v) } }
                    )
                    SliderRow(
                        label = tr("자동 스크롤 속도", "Auto-Scroll Speed"),
                        valueText = String.format("%.1fx", settings.autoScrollSpeed),
                        value = settings.autoScrollSpeed,
                        range = 0.5f..3.0f,
                        onValueChange = { v -> onUpdateSettings { it.copy(autoScrollSpeed = v) } }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(tr("문단 정렬", "Alignment"), style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextAlignMode.entries.forEach { align ->
                                RebookChip(
                                    label = align.localizedLabel(),
                                    selected = settings.textAlignMode == align,
                                    onClick = { onUpdateSettings { it.copy(textAlignMode = align) } }
                                )
                            }
                        }
                    }

                    ToggleRow(
                        label = tr("바이오닉 리딩 (어절 첫머리 강조)", "Bionic Reading (Word Anchors)"),
                        checked = settings.bionicReading,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(bionicReading = v) } }
                    )
                    ToggleRow(
                        label = tr("집중 모드 (주변 문단 흐리게)", "Focus Mode (Dim Context)"),
                        checked = settings.focusMode,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(focusMode = v) } }
                    )
                    ToggleRow(
                        label = tr("볼륨 키로 페이지 넘김", "Volume Keys Turn Page"),
                        checked = settings.volumeKeyNavigation,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(volumeKeyNavigation = v) } }
                    )
                    ToggleRow(
                        label = tr("PDF 두 번 터치로 확대", "PDF Double-Tap to Zoom"),
                        checked = settings.pdfDoubleTapZoom,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(pdfDoubleTapZoom = v) } }
                    )
                    ToggleRow(
                        label = tr("읽는 중 화면 꺼짐 방지", "Keep Screen On"),
                        checked = settings.keepScreenOn,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(keepScreenOn = v) } }
                    )
                }
            }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TtsControlSheet(
    ttsState: TtsState,
    settings: ReaderSettings,
    onToggleTts: () -> Unit,
    onSkipParagraph: (Int) -> Unit,
    onUpdateSettings: ((ReaderSettings) -> ReaderSettings) -> Unit,
    onSetSleepTimer: (Int?) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        contentColor = colors.foreground
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(tr("음성 읽기 (TTS)", "Read Aloud (TTS)"), style = MaterialTheme.typography.titleLarge)
                RebookBadge(
                    text = when {
                        !ttsState.isReady -> tr("초기화 중", "INITIALIZING")
                        ttsState.isSpeaking -> tr("재생 중", "SPEAKING")
                        else -> tr("준비됨", "READY")
                    },
                    textColor = if (ttsState.isSpeaking) colors.statusSuccess else colors.foregroundMuted,
                    backgroundColor = if (ttsState.isSpeaking) colors.statusSuccessBg else colors.surfaceMuted
                )
            }

            // Playback controls
            RebookCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { onSkipParagraph(-1) }) {
                        Icon(Icons.Outlined.SkipPrevious, contentDescription = "Previous paragraph")
                    }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(colors.accentPrimary)
                            .clickable(onClick = onToggleTts),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (ttsState.isSpeaking) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = colors.onAccentPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    IconButton(onClick = { onSkipParagraph(1) }) {
                        Icon(Icons.Outlined.SkipNext, contentDescription = "Next paragraph")
                    }
                }
            }

            // Rate & Pitch
            RebookCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SliderRow(
                        label = tr("읽기 속도", "Speech Rate"),
                        valueText = String.format("%.2fx", settings.ttsRate),
                        value = settings.ttsRate,
                        range = 0.5f..2.2f,
                        onValueChange = { v -> onUpdateSettings { it.copy(ttsRate = v) } }
                    )
                    RebookDivider()
                    SliderRow(
                        label = tr("목소리 톤", "Voice Pitch"),
                        valueText = String.format("%.2f", settings.ttsPitch),
                        value = settings.ttsPitch,
                        range = 0.6f..1.6f,
                        onValueChange = { v -> onUpdateSettings { it.copy(ttsPitch = v) } }
                    )
                }
            }

            // Sleep Timer
            RebookSectionHeader(
                title = tr("취침 타이머", "Sleep Timer"),
                trailing = ttsState.sleepTimerMinutesRemaining?.let { tr("${it}분 남음", "${it}m remaining") } ?: tr("꺼짐", "Off")
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val options: List<Pair<String, Int?>> = listOf(
                    tr("꺼짐", "Off") to null,
                    tr("15분", "15m") to 15,
                    tr("30분", "30m") to 30,
                    tr("45분", "45m") to 45,
                    tr("60분", "60m") to 60
                )
                options.forEach { (label, mins) ->
                    RebookChip(
                        label = label,
                        selected = ttsState.sleepTimerMinutesRemaining == mins,
                        mono = true,
                        onClick = { onSetSleepTimer(mins) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParagraphActionSheet(
    paragraphIndex: Int,
    paragraphText: String,
    onHighlightOrUnderline: (selectedText: String, tone: HighlightTone, note: String, asUnderline: Boolean) -> Unit,
    onOpenPostIt: () -> Unit,
    onBookmark: () -> Unit,
    onSpeakFromHere: () -> Unit,
    onCopy: (String) -> Unit,
    onLookup: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors
    var selectedTone by remember { mutableStateOf(HighlightTone.AMBER) }
    var asUnderline by remember { mutableStateOf(true) }
    var noteText by remember { mutableStateOf("") }

    val words = remember(paragraphText) {
        paragraphText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    }
    var startWord by remember(paragraphText) { mutableStateOf(0f) }
    var endWord by remember(paragraphText) { mutableStateOf((words.lastIndex).coerceAtLeast(0).toFloat()) }

    val selectedBlock = remember(words, startWord, endWord) {
        if (words.isEmpty()) paragraphText
        else {
            val s = startWord.roundToInt().coerceIn(0, words.lastIndex)
            val e = endWord.roundToInt().coerceIn(s, words.lastIndex)
            words.subList(s, e + 1).joinToString(" ")
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        contentColor = colors.foreground
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("블록 선택 & 밑줄 / 메모", style = MaterialTheme.typography.titleMedium)
                RebookBadge(text = "${selectedBlock.length}자 선택")
            }

            // Live selected text block preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(selectedTone.hexLight).copy(alpha = if (asUnderline) 0.22f else 0.45f))
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                    .padding(10.dp)
            ) {
                Text(
                    text = selectedBlock,
                    color = colors.foreground,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Word range selectors so user can grab exact phrase/block
            if (words.size > 1) {
                SliderRow(
                    label = "선택 시작 위치",
                    valueText = "${startWord.roundToInt() + 1}번째 단어",
                    value = startWord,
                    range = 0f..words.lastIndex.toFloat(),
                    onValueChange = { v ->
                        startWord = v
                        if (endWord < v) endWord = v
                    }
                )
                SliderRow(
                    label = "선택 끝 위치",
                    valueText = "${endWord.roundToInt() + 1}번째 단어",
                    value = endWord,
                    range = 0f..words.lastIndex.toFloat(),
                    onValueChange = { v ->
                        endWord = v
                        if (startWord > v) startWord = v
                    }
                )
            }

            // Quick utility actions including Post-it
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RebookChip(
                    label = "포스트잇",
                    leadingIcon = Icons.Outlined.StickyNote2,
                    onClick = {
                        onDismiss()
                        onOpenPostIt()
                    }
                )
                RebookChip(
                    label = "TTS",
                    leadingIcon = Icons.Outlined.RecordVoiceOver,
                    onClick = {
                        onSpeakFromHere()
                        onDismiss()
                    }
                )
                RebookChip(
                    label = "북마크",
                    leadingIcon = Icons.Outlined.BookmarkBorder,
                    onClick = {
                        onBookmark()
                        onDismiss()
                    }
                )
                RebookChip(
                    label = "복사",
                    leadingIcon = Icons.Outlined.ContentCopy,
                    onClick = {
                        onCopy(selectedBlock)
                        onDismiss()
                    }
                )
                RebookChip(
                    label = "사전",
                    leadingIcon = Icons.Outlined.Translate,
                    onClick = {
                        onLookup(selectedBlock)
                        onDismiss()
                    }
                )
            }

            RebookDivider()

            // Style (밑줄 vs 형광펜) + Color Tones
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RebookChip(label = "밑줄", selected = asUnderline, onClick = { asUnderline = true })
                    RebookChip(label = "형광펜", selected = !asUnderline, onClick = { asUnderline = false })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HighlightTone.entries.forEach { tone ->
                        val isSelected = selectedTone == tone
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color(tone.hexLight).copy(alpha = 0.85f))
                                .border(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) colors.foreground else colors.borderSubtle,
                                    shape = CircleShape
                                )
                                .clickable { selectedTone = tone }
                        )
                    }
                }
            }

            OutlinedTextField(
                value = noteText,
                onValueChange = { noteText = it },
                placeholder = { Text("간단한 메모 추가 (선택)…") },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.accentPrimary)
                    .clickable {
                        onHighlightOrUnderline(selectedBlock, selectedTone, noteText, asUnderline)
                        onDismiss()
                    }
                    .padding(vertical = 11.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = when {
                        noteText.isNotBlank() -> "밑줄 & 메모 저장"
                        asUnderline -> "선택 블록 밑줄 저장"
                        else -> "선택 블록 형광펜 저장"
                    },
                    color = colors.onAccentPrimary,
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

/**
 * Sheet opened when tapping an existing highlighted/underlined block (EPUB or PDF).
 * Allows changing style (밑줄/형광펜), color, note, or deleting the block.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnnotationEditSheet(
    annotation: BookAnnotation,
    isPdfBlock: Boolean = false,
    onUpdate: (BookAnnotation) -> Unit,
    onDelete: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors
    var selectedTone by remember(annotation.id) { mutableStateOf(annotation.tone) }
    var asUnderline by remember(annotation.id) {
        mutableStateOf(annotation.type == AnnotationType.UNDERLINE || annotation.type == AnnotationType.PDF_UNDERLINE)
    }
    var noteText by remember(annotation.id) {
        mutableStateOf(if (isPdfBlock) "" else annotation.note)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        contentColor = colors.foreground
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("블럭 설정", style = MaterialTheme.typography.titleMedium)
                RebookChip(
                    label = "블럭 삭제",
                    leadingIcon = Icons.Outlined.DeleteOutline,
                    onClick = {
                        onDelete(annotation.id)
                        onDismiss()
                    }
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (asUnderline) colors.surface else Color(selectedTone.hexLight).copy(alpha = 0.45f))
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = annotation.excerpt,
                    color = colors.foreground,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
                if (asUnderline) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(selectedTone.underlineLight))
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (!isPdfBlock) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RebookChip(label = "밑줄", selected = asUnderline, onClick = { asUnderline = true })
                        RebookChip(label = "형광펜", selected = !asUnderline, onClick = { asUnderline = false })
                    }
                } else {
                    Text("밑줄 색상", style = MaterialTheme.typography.bodyMedium, color = colors.foreground)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HighlightTone.entries.forEach { tone ->
                        val isSelected = selectedTone == tone
                        val swatchColor = if (asUnderline || isPdfBlock) {
                            Color(tone.underlineLight)
                        } else {
                            Color(tone.hexLight).copy(alpha = 0.85f)
                        }
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(swatchColor)
                                .border(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) colors.foreground else colors.borderSubtle,
                                    shape = CircleShape
                                )
                                .clickable { selectedTone = tone }
                        )
                    }
                }
            }

            if (!isPdfBlock) {
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    placeholder = { Text("메모 수정 / 추가…") },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.accentPrimary)
                    .clickable {
                        val updatedType = when {
                            isPdfBlock -> AnnotationType.PDF_UNDERLINE
                            noteText.isNotBlank() -> AnnotationType.NOTE
                            asUnderline -> AnnotationType.UNDERLINE
                            else -> AnnotationType.HIGHLIGHT
                        }
                        onUpdate(
                            annotation.copy(
                                type = updatedType,
                                tone = selectedTone,
                                note = if (isPdfBlock) annotation.note else noteText.trim()
                            )
                        )
                        onDismiss()
                    }
                    .padding(vertical = 11.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "변경 저장",
                    color = colors.onAccentPrimary,
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float? = null,
    onValueChange: (Float) -> Unit
) {
    val colors = RebookTokens.colors
    val span = (range.endInclusive - range.start).coerceAtLeast(0.01f)
    val effectiveStep = step ?: when {
        span <= 1.0f -> 0.05f
        span <= 5.0f -> 0.1f
        else -> 1f
    }
    val clamped = value.coerceIn(range.start, range.endInclusive)

    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.foreground)
            Text(valueText, style = MaterialTheme.typography.labelMedium, color = colors.foregroundMuted)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceMuted)
                    .border(1.dp, colors.borderSubtle, CircleShape)
                    .clickable {
                        onValueChange((clamped - effectiveStep).coerceIn(range.start, range.endInclusive))
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Remove,
                    contentDescription = "Decrease",
                    tint = colors.foreground,
                    modifier = Modifier.size(16.dp)
                )
            }
            Slider(
                value = clamped,
                onValueChange = onValueChange,
                valueRange = range,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceMuted)
                    .border(1.dp, colors.borderSubtle, CircleShape)
                    .clickable {
                        onValueChange((clamped + effectiveStep).coerceIn(range.start, range.endInclusive))
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = "Increase",
                    tint = colors.foreground,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = RebookTokens.colors.foreground)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
