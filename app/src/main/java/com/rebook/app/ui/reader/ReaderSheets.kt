package com.rebook.app.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rebook.app.domain.model.HighlightTone
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.domain.model.ReaderFontFamily
import com.rebook.app.domain.model.ReaderSettings
import com.rebook.app.domain.model.ReaderTheme
import com.rebook.app.domain.model.ReadingMode
import com.rebook.app.domain.model.TextAlignMode
import com.rebook.app.reader.TtsState
import com.rebook.app.ui.components.RebookBadge
import com.rebook.app.ui.components.RebookCard
import com.rebook.app.ui.components.RebookChip
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.components.RebookExpandableSection
import com.rebook.app.ui.components.RebookSectionHeader
import com.rebook.app.ui.theme.RebookTokens
import com.rebook.app.ui.theme.toSurfaceColors
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TypographySettingsSheet(
    settings: ReaderSettings,
    isAutoScrolling: Boolean,
    onUpdateSettings: ((ReaderSettings) -> ReaderSettings) -> Unit,
    onToggleAutoScroll: () -> Unit,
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Appearance & Typography", style = MaterialTheme.typography.titleLarge)
                RebookBadge(text = "${settings.fontSizeSp.roundToInt()}sp · ${settings.readerTheme.label}")
            }

            // Paper Themes
            RebookSectionHeader(title = "Reading Surface")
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
                            .clickable { onUpdateSettings { it.copy(readerTheme = theme) } }
                            .padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Aa",
                            color = surface.ink,
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = theme.label,
                            color = surface.mutedInk,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp)
                        )
                    }
                }
            }

            // Font Family & Reading Mode
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    RebookSectionHeader(title = "Typeface")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ReaderFontFamily.entries.forEach { family ->
                            RebookChip(
                                label = family.label,
                                selected = settings.fontFamily == family,
                                onClick = { onUpdateSettings { it.copy(fontFamily = family) } }
                            )
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    RebookSectionHeader(title = "Flow")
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
            }

            // Core sliders
            RebookCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SliderRow(
                        label = "Font Size",
                        valueText = "${settings.fontSizeSp.roundToInt()} sp",
                        value = settings.fontSizeSp,
                        range = 12f..30f,
                        onValueChange = { v -> onUpdateSettings { it.copy(fontSizeSp = v) } }
                    )
                    RebookDivider()
                    SliderRow(
                        label = "Line Height",
                        valueText = String.format("%.2fx", settings.lineHeightMultiplier),
                        value = settings.lineHeightMultiplier,
                        range = 1.2f..2.2f,
                        onValueChange = { v -> onUpdateSettings { it.copy(lineHeightMultiplier = v) } }
                    )
                    RebookDivider()
                    SliderRow(
                        label = "Warmth Filter",
                        valueText = "${(settings.warmthAlpha * 100 / 0.35f).roundToInt()}%",
                        value = settings.warmthAlpha,
                        range = 0f..0.35f,
                        onValueChange = { v -> onUpdateSettings { it.copy(warmthAlpha = v) } }
                    )
                    RebookDivider()
                    SliderRow(
                        label = "Brightness",
                        valueText = if (settings.brightness < 0f) "Auto" else "${(settings.brightness * 100).roundToInt()}%",
                        value = if (settings.brightness < 0f) 0.5f else settings.brightness,
                        range = 0.05f..1f,
                        onValueChange = { v -> onUpdateSettings { it.copy(brightness = v) } }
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
                    SliderRow(
                        label = "가로 페이지당 문단 수",
                        valueText = "${settings.pagedParagraphsPerPage}개",
                        value = settings.pagedParagraphsPerPage.toFloat(),
                        range = 1f..8f,
                        onValueChange = { v ->
                            onUpdateSettings { it.copy(pagedParagraphsPerPage = v.roundToInt().coerceIn(1, 8)) }
                        }
                    )
                    RebookDivider()
                    ToggleRow(
                        label = "긴 문단 자동 분할 (가로 페이지)",
                        checked = settings.splitLongParagraphsInPaged,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(splitLongParagraphsInPaged = v) } }
                    )
                    RebookDivider()
                    ToggleRow(
                        label = "PDF 가로 2페이지 양면 보기",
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
                    Text("Auto-Scroll (Teleprompter)", style = MaterialTheme.typography.titleSmall)
                    RebookChip(
                        label = if (isAutoScrolling) "Running · ${String.format("%.1fx", settings.autoScrollSpeed)}" else "Start",
                        selected = isAutoScrolling,
                        mono = true,
                        onClick = onToggleAutoScroll
                    )
                }
            }

            // Rebook Rule P3: Progressive Disclosure for Advanced Controls
            RebookExpandableSection(
                title = "Advanced Layout & Assist",
                statusLabel = buildString {
                    if (settings.bionicReading) append("Bionic ")
                    if (settings.focusMode) append("Focus ")
                    if (isEmpty()) append("Default")
                }.trim()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SliderRow(
                        label = "Side Margins",
                        valueText = "${settings.horizontalMarginDp.roundToInt()} dp",
                        value = settings.horizontalMarginDp,
                        range = 10f..44f,
                        onValueChange = { v -> onUpdateSettings { it.copy(horizontalMarginDp = v) } }
                    )
                    SliderRow(
                        label = "Paragraph Gap",
                        valueText = "${settings.paragraphSpacingDp.roundToInt()} dp",
                        value = settings.paragraphSpacingDp,
                        range = 6f..28f,
                        onValueChange = { v -> onUpdateSettings { it.copy(paragraphSpacingDp = v) } }
                    )
                    SliderRow(
                        label = "Auto-Scroll Speed",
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
                        Text("Alignment", style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextAlignMode.entries.forEach { align ->
                                RebookChip(
                                    label = align.label,
                                    selected = settings.textAlignMode == align,
                                    onClick = { onUpdateSettings { it.copy(textAlignMode = align) } }
                                )
                            }
                        }
                    }

                    ToggleRow(
                        label = "Bionic Reading (Word Anchors)",
                        checked = settings.bionicReading,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(bionicReading = v) } }
                    )
                    ToggleRow(
                        label = "Focus Mode (Dim Context)",
                        checked = settings.focusMode,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(focusMode = v) } }
                    )
                    ToggleRow(
                        label = "Volume Keys Turn Page",
                        checked = settings.volumeKeyNavigation,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(volumeKeyNavigation = v) } }
                    )
                    ToggleRow(
                        label = "Keep Screen On",
                        checked = settings.keepScreenOn,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(keepScreenOn = v) } }
                    )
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
                Text("Read Aloud (TTS)", style = MaterialTheme.typography.titleLarge)
                RebookBadge(
                    text = when {
                        !ttsState.isReady -> "INITIALIZING"
                        ttsState.isSpeaking -> "SPEAKING"
                        else -> "READY"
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
                        label = "Speech Rate",
                        valueText = String.format("%.2fx", settings.ttsRate),
                        value = settings.ttsRate,
                        range = 0.5f..2.2f,
                        onValueChange = { v -> onUpdateSettings { it.copy(ttsRate = v) } }
                    )
                    RebookDivider()
                    SliderRow(
                        label = "Voice Pitch",
                        valueText = String.format("%.2f", settings.ttsPitch),
                        value = settings.ttsPitch,
                        range = 0.6f..1.6f,
                        onValueChange = { v -> onUpdateSettings { it.copy(ttsPitch = v) } }
                    )
                }
            }

            // Sleep Timer
            RebookSectionHeader(
                title = "Sleep Timer",
                trailing = ttsState.sleepTimerMinutesRemaining?.let { "${it}m remaining" } ?: "Off"
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val options: List<Pair<String, Int?>> = listOf(
                    "Off" to null,
                    "15m" to 15,
                    "30m" to 30,
                    "45m" to 45,
                    "60m" to 60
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
    onHighlightAndNote: (HighlightTone, String) -> Unit,
    onBookmark: () -> Unit,
    onSpeakFromHere: () -> Unit,
    onCopy: () -> Unit,
    onLookup: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors
    var selectedTone by remember { mutableStateOf(HighlightTone.AMBER) }
    var noteText by remember { mutableStateOf("") }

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
                Text("Paragraph #${paragraphIndex + 1}", style = MaterialTheme.typography.titleMedium)
                RebookBadge(text = "${paragraphText.length} chars")
            }

            Text(
                text = paragraphText,
                color = colors.foregroundMuted,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )

            // Quick utility actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RebookChip(
                    label = "TTS",
                    leadingIcon = Icons.Outlined.RecordVoiceOver,
                    onClick = {
                        onSpeakFromHere()
                        onDismiss()
                    }
                )
                RebookChip(
                    label = "Bookmark",
                    leadingIcon = Icons.Outlined.BookmarkBorder,
                    onClick = {
                        onBookmark()
                        onDismiss()
                    }
                )
                RebookChip(
                    label = "Copy",
                    leadingIcon = Icons.Outlined.ContentCopy,
                    onClick = {
                        onCopy()
                        onDismiss()
                    }
                )
                RebookChip(
                    label = "Lookup",
                    leadingIcon = Icons.Outlined.Translate,
                    onClick = {
                        onLookup()
                        onDismiss()
                    }
                )
            }

            RebookDivider()

            // Highlight color tones
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Highlight Tone", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HighlightTone.entries.forEach { tone ->
                        val isSelected = selectedTone == tone
                        Box(
                            modifier = Modifier
                                .size(26.dp)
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
                placeholder = { Text("Add optional note…") },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.accentPrimary)
                    .clickable {
                        onHighlightAndNote(selectedTone, noteText)
                        onDismiss()
                    }
                    .padding(vertical = 11.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = if (noteText.isBlank()) "Save Highlight" else "Save Highlight & Note",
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
    onValueChange: (Float) -> Unit
) {
    val colors = RebookTokens.colors
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.foreground)
            Text(valueText, style = MaterialTheme.typography.labelMedium, color = colors.foregroundMuted)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range
        )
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
