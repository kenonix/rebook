package com.rebook.app.ui.reader

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rebook.app.domain.model.AnnotationType
import com.rebook.app.domain.model.BookFormat
import com.rebook.app.domain.model.ReaderFontFamily
import com.rebook.app.domain.model.ReadingMode
import com.rebook.app.domain.model.TextAlignMode
import com.rebook.app.reader.TextFormatter
import com.rebook.app.ui.components.RebookBadge
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.components.RebookProgressBar
import com.rebook.app.ui.theme.toSurfaceColors
import kotlinx.coroutines.delay

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    onBack: () -> Unit,
    registerVolumeKeyHandler: (((Boolean) -> Boolean)?) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val surfaceColors = state.settings.readerTheme.toSurfaceColors()

    // Dedicated native PDF reader surface when opening PDF documents
    val loadedBook = state.book
    if (loadedBook != null && loadedBook.format == BookFormat.PDF) {
        PdfReaderContent(
            book = loadedBook,
            surfaceColors = surfaceColors,
            warmthAlpha = state.settings.warmthAlpha,
            volumeKeyNavigation = state.settings.volumeKeyNavigation,
            onPageChanged = viewModel::onPdfPageChanged,
            onBack = {
                viewModel.flushReadingSession()
                onBack()
            },
            registerVolumeKeyHandler = registerVolumeKeyHandler
        )
        return
    }

    var showHud by remember { mutableStateOf(true) }
    var showTypographySheet by remember { mutableStateOf(false) }
    var showTtsSheet by remember { mutableStateOf(false) }
    var showContentsSheet by remember { mutableStateOf(false) }
    var showSearchDialog by remember { mutableStateOf(false) }
    var selectedParagraphForAction by remember { mutableStateOf<Pair<Int, String>?>(null) }

    val listState = rememberLazyListState()
    var pagedParagraphStart by remember(state.currentChapterIndex) { mutableIntStateOf(0) }

    // Keep screen on & brightness control
    DisposableEffect(state.settings.keepScreenOn, state.settings.brightness) {
        val window = (context as? Activity)?.window
        val originalBrightness = window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        if (window != null) {
            if (state.settings.keepScreenOn) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            if (state.settings.brightness >= 0f) {
                val attrs = window.attributes
                attrs.screenBrightness = state.settings.brightness.coerceIn(0.05f, 1f)
                window.attributes = attrs
            }
        }
        onDispose {
            if (window != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                val attrs = window.attributes
                attrs.screenBrightness = originalBrightness
                window.attributes = attrs
            }
            viewModel.flushReadingSession()
        }
    }

    // Volume key page turning
    DisposableEffect(state.settings.volumeKeyNavigation, state.settings.readingMode, state.currentChapterIndex) {
        if (state.settings.volumeKeyNavigation) {
            registerVolumeKeyHandler { isVolumeDown ->
                if (state.settings.readingMode == ReadingMode.PAGED) {
                    val paragraphs = state.currentChapter?.paragraphs.orEmpty()
                    val step = 3
                    if (isVolumeDown) {
                        if (pagedParagraphStart + step < paragraphs.size) {
                            pagedParagraphStart += step
                            viewModel.onParagraphVisible(pagedParagraphStart)
                        } else {
                            viewModel.nextChapter()
                        }
                    } else {
                        if (pagedParagraphStart - step >= 0) {
                            pagedParagraphStart -= step
                            viewModel.onParagraphVisible(pagedParagraphStart)
                        } else {
                            viewModel.previousChapter()
                        }
                    }
                    true
                } else {
                    if (isVolumeDown) viewModel.nextChapter() else viewModel.previousChapter()
                }
            }
        } else {
            registerVolumeKeyHandler(null)
        }
        onDispose { registerVolumeKeyHandler(null) }
    }

    // Track scroll position in Scroll Mode
    val firstVisibleParagraph by remember {
        derivedStateOf { (listState.firstVisibleItemIndex - 1).coerceAtLeast(0) }
    }
    LaunchedEffect(firstVisibleParagraph, state.settings.readingMode) {
        if (state.settings.readingMode == ReadingMode.SCROLL && !state.isLoading) {
            viewModel.onParagraphVisible(firstVisibleParagraph)
        }
    }

    // Auto-scroll teleprompter loop
    LaunchedEffect(state.isAutoScrolling, state.settings.autoScrollSpeed) {
        while (state.isAutoScrolling) {
            val deltaPx = 1.6f * state.settings.autoScrollSpeed
            val consumed = listState.scrollBy(deltaPx)
            if (consumed == 0f) {
                if (!viewModel.nextChapter()) {
                    viewModel.stopAutoScroll()
                }
            }
            delay(16L)
        }
    }

    // Scroll to active TTS paragraph or jumped paragraph
    LaunchedEffect(state.currentChapterIndex, state.ttsState.currentParagraphIndex) {
        val target = if (state.ttsState.isSpeaking && state.ttsState.currentParagraphIndex >= 0) {
            state.ttsState.currentParagraphIndex + 1
        } else {
            state.currentParagraphIndex + 1
        }
        if (state.settings.readingMode == ReadingMode.SCROLL) {
            listState.animateScrollToItem(target.coerceAtLeast(0))
        } else {
            pagedParagraphStart = state.currentParagraphIndex
        }
    }

    val fontFamily = when (state.settings.fontFamily) {
        ReaderFontFamily.SANS -> FontFamily.SansSerif
        ReaderFontFamily.SERIF -> FontFamily.Serif
        ReaderFontFamily.MONO -> FontFamily.Monospace
    }
    val textAlign = when (state.settings.textAlignMode) {
        TextAlignMode.LEFT -> TextAlign.Start
        TextAlignMode.JUSTIFY -> TextAlign.Justify
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(surfaceColors.background)
    ) {
        if (state.isLoading || state.currentChapter == null) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = surfaceColors.ink
            )
        } else {
            val chapter = state.currentChapter!!
            val paragraphs = chapter.paragraphs
            val chapterAnnotations = remember(state.annotations, state.currentChapterIndex) {
                state.annotations.filter { it.chapterIndex == state.currentChapterIndex }
            }

            if (state.settings.readingMode == ReadingMode.SCROLL) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { showHud = !showHud },
                    contentPadding = PaddingValues(
                        start = state.settings.horizontalMarginDp.dp,
                        end = state.settings.horizontalMarginDp.dp,
                        top = 88.dp,
                        bottom = 112.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(state.settings.paragraphSpacingDp.dp)
                ) {
                    item(key = "chapter_header") {
                        Column(modifier = Modifier.padding(bottom = 16.dp)) {
                            Text(
                                text = "CHAPTER ${chapter.index + 1} / ${state.chapters.size}",
                                color = surfaceColors.mutedInk,
                                style = MaterialTheme.typography.labelSmall
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = chapter.title,
                                color = surfaceColors.ink,
                                fontFamily = fontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = (state.settings.fontSizeSp + 5f).sp,
                                lineHeight = ((state.settings.fontSizeSp + 5f) * 1.3f).sp
                            )
                        }
                    }

                    itemsIndexed(paragraphs, key = { idx, _ -> "${chapter.index}_$idx" }) { idx, paragraph ->
                        val highlight = chapterAnnotations.firstOrNull {
                            it.paragraphIndex == idx && it.type != AnnotationType.BOOKMARK
                        }
                        val isTtsActive = state.ttsState.isSpeaking && state.ttsState.currentParagraphIndex == idx
                        val focusAlpha = if (state.settings.focusMode) {
                            if (idx == state.currentParagraphIndex || isTtsActive) 1f else 0.34f
                        } else 1f

                        val bgColor = when {
                            isTtsActive -> surfaceColors.chromeSurface
                            highlight != null -> Color(if (surfaceColors.isDark) highlight.tone.hexDark else highlight.tone.hexLight)
                            else -> Color.Transparent
                        }

                        val formatted = remember(paragraph, state.settings.bionicReading, state.activeHighlightQuery) {
                            TextFormatter.formatParagraph(
                                text = paragraph,
                                bionicReading = state.settings.bionicReading,
                                highlightQuery = state.activeHighlightQuery
                            )
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(focusAlpha)
                                .clip(RoundedCornerShape(6.dp))
                                .background(bgColor)
                                .combinedClickable(
                                    onClick = { showHud = !showHud },
                                    onLongClick = { selectedParagraphForAction = idx to paragraph }
                                )
                                .padding(
                                    horizontal = if (bgColor != Color.Transparent) 8.dp else 0.dp,
                                    vertical = if (bgColor != Color.Transparent) 6.dp else 0.dp
                                )
                        ) {
                            Text(
                                text = formatted,
                                color = surfaceColors.ink,
                                fontFamily = fontFamily,
                                fontSize = state.settings.fontSizeSp.sp,
                                lineHeight = (state.settings.fontSizeSp * state.settings.lineHeightMultiplier).sp,
                                textAlign = textAlign
                            )
                            if (highlight != null && highlight.note.isNotBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Note: ${highlight.note}",
                                    color = surfaceColors.mutedInk,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }

                    // Chapter footer navigation
                    item(key = "chapter_footer") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 24.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            if (state.currentChapterIndex > 0) {
                                ChapterNavButton(
                                    label = "Previous",
                                    ink = surfaceColors.ink,
                                    border = surfaceColors.chromeBorder,
                                    onClick = { viewModel.previousChapter() }
                                )
                            } else {
                                Spacer(modifier = Modifier.width(1.dp))
                            }
                            if (state.currentChapterIndex + 1 < state.chapters.size) {
                                ChapterNavButton(
                                    label = "Next Chapter →",
                                    ink = surfaceColors.ink,
                                    border = surfaceColors.chromeBorder,
                                    onClick = { viewModel.nextChapter() }
                                )
                            }
                        }
                    }
                }
            } else {
                // Paged Mode: clean 3-paragraph page slices with tap-zone navigation
                val pageSize = 3
                val safeStart = pagedParagraphStart.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
                val slice = paragraphs.subList(safeStart, (safeStart + pageSize).coerceAtMost(paragraphs.size))

                Box(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                start = state.settings.horizontalMarginDp.dp,
                                end = state.settings.horizontalMarginDp.dp,
                                top = 84.dp,
                                bottom = 76.dp
                            ),
                        verticalArrangement = Arrangement.spacedBy(state.settings.paragraphSpacingDp.dp)
                    ) {
                        if (safeStart == 0) {
                            Text(
                                text = chapter.title,
                                color = surfaceColors.ink,
                                fontFamily = fontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = (state.settings.fontSizeSp + 4f).sp
                            )
                        }
                        slice.forEachIndexed { localIdx, paragraph ->
                            val actualIdx = safeStart + localIdx
                            val formatted = remember(paragraph, state.settings.bionicReading, state.activeHighlightQuery) {
                                TextFormatter.formatParagraph(
                                    text = paragraph,
                                    bionicReading = state.settings.bionicReading,
                                    highlightQuery = state.activeHighlightQuery
                                )
                            }
                            Text(
                                text = formatted,
                                color = surfaceColors.ink,
                                fontFamily = fontFamily,
                                fontSize = state.settings.fontSizeSp.sp,
                                lineHeight = (state.settings.fontSizeSp * state.settings.lineHeightMultiplier).sp,
                                textAlign = textAlign,
                                modifier = Modifier.combinedClickable(
                                    onClick = { showHud = !showHud },
                                    onLongClick = { selectedParagraphForAction = actualIdx to paragraph }
                                )
                            )
                        }
                    }

                    // Tap zones (left 22% prev, center toggle HUD, right 22% next)
                    Row(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .weight(0.22f)
                                .fillMaxSize()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    if (safeStart - pageSize >= 0) {
                                        pagedParagraphStart = safeStart - pageSize
                                        viewModel.onParagraphVisible(pagedParagraphStart)
                                    } else {
                                        viewModel.previousChapter()
                                    }
                                }
                        )
                        Box(
                            modifier = Modifier
                                .weight(0.56f)
                                .fillMaxSize()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { showHud = !showHud }
                        )
                        Box(
                            modifier = Modifier
                                .weight(0.22f)
                                .fillMaxSize()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    if (safeStart + pageSize < paragraphs.size) {
                                        pagedParagraphStart = safeStart + pageSize
                                        viewModel.onParagraphVisible(pagedParagraphStart)
                                    } else {
                                        viewModel.nextChapter()
                                    }
                                }
                        )
                    }
                }
            }

            // Minimal always-on bottom telemetry line when HUD is hidden
            if (!showHud) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = chapter.title,
                        color = surfaceColors.mutedInk,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "${(state.overallProgress * 100).toInt()}% · ${state.book?.estimatedMinutesLeft ?: 0}m left",
                        color = surfaceColors.mutedInk,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }

            // Floating active pill for TTS or Auto-Scroll
            if (state.ttsState.isSpeaking || state.isAutoScrolling) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = if (showHud) 128.dp else 38.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(surfaceColors.chromeSurface)
                        .border(1.dp, surfaceColors.chromeBorder, RoundedCornerShape(999.dp))
                        .clickable {
                            if (state.ttsState.isSpeaking) showTtsSheet = true else viewModel.stopAutoScroll()
                        }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Pause,
                        contentDescription = null,
                        tint = surfaceColors.ink,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = buildString {
                            if (state.ttsState.isSpeaking) {
                                append("TTS ${String.format("%.1fx", state.settings.ttsRate)}")
                                state.ttsState.sleepTimerMinutesRemaining?.let { append(" · ${it}m") }
                            } else {
                                append("Auto-Scroll ${String.format("%.1fx", state.settings.autoScrollSpeed)} · Tap to stop")
                            }
                        },
                        color = surfaceColors.ink,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            // Top Rebook HUD
            AnimatedVisibility(
                visible = showHud,
                enter = slideInVertically { -it } + fadeIn(),
                exit = slideOutVertically { -it } + fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(surfaceColors.chromeSurface.copy(alpha = 0.96f))
                        .statusBarsPadding()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = {
                            viewModel.flushReadingSession()
                            onBack()
                        }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "Back",
                                tint = surfaceColors.ink
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.book?.title.orEmpty(),
                                color = surfaceColors.ink,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Ch ${state.currentChapterIndex + 1}/${state.chapters.size} · ${(state.overallProgress * 100).toInt()}%",
                                color = surfaceColors.mutedInk,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        IconButton(onClick = { showSearchDialog = true }) {
                            Icon(Icons.Outlined.Search, contentDescription = "Search", tint = surfaceColors.ink)
                        }
                        IconButton(onClick = viewModel::toggleBookmarkAtCurrent) {
                            Icon(
                                imageVector = if (state.isCurrentParagraphBookmarked) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                                contentDescription = "Bookmark",
                                tint = surfaceColors.ink
                            )
                        }
                    }
                    RebookDivider()
                }
            }

            // Bottom Rebook HUD
            AnimatedVisibility(
                visible = showHud,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(surfaceColors.chromeSurface.copy(alpha = 0.96f))
                        .navigationBarsPadding()
                ) {
                    RebookDivider()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        if (state.chapters.size > 1) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                IconButton(
                                    onClick = { viewModel.previousChapter() },
                                    enabled = state.currentChapterIndex > 0,
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Outlined.ChevronLeft, contentDescription = "Prev", tint = surfaceColors.ink)
                                }
                                Slider(
                                    value = state.currentChapterIndex.toFloat(),
                                    onValueChange = { viewModel.jumpTo(it.toInt(), 0) },
                                    valueRange = 0f..(state.chapters.lastIndex.coerceAtLeast(1)).toFloat(),
                                    steps = (state.chapters.size - 2).coerceAtLeast(0),
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { viewModel.nextChapter() },
                                    enabled = state.currentChapterIndex < state.chapters.lastIndex,
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Outlined.ChevronRight, contentDescription = "Next", tint = surfaceColors.ink)
                                }
                            }
                        } else {
                            RebookProgressBar(
                                progress = state.overallProgress,
                                fillColor = surfaceColors.ink,
                                trackColor = surfaceColors.chromeBorder
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            HudActionButton(
                                icon = Icons.AutoMirrored.Outlined.FormatListBulleted,
                                label = "Contents",
                                tint = surfaceColors.ink,
                                onClick = { showContentsSheet = true }
                            )
                            HudActionButton(
                                icon = Icons.Outlined.TextFields,
                                label = "Display",
                                tint = surfaceColors.ink,
                                onClick = { showTypographySheet = true }
                            )
                            HudActionButton(
                                icon = Icons.Outlined.RecordVoiceOver,
                                label = if (state.ttsState.isSpeaking) "TTS On" else "Listen",
                                tint = surfaceColors.ink,
                                onClick = { showTtsSheet = true }
                            )
                            if (state.activeHighlightQuery.isNotBlank()) {
                                RebookBadge(
                                    text = "Clear \"${state.activeHighlightQuery}\"",
                                    modifier = Modifier.clickable(onClick = viewModel::clearActiveHighlight)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Warmth / Blue-light filter overlay (non-intercepting)
        if (state.settings.warmthAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFFFF9800).copy(alpha = state.settings.warmthAlpha))
            )
        }
    }

    if (showTypographySheet) {
        TypographySettingsSheet(
            settings = state.settings,
            isAutoScrolling = state.isAutoScrolling,
            onUpdateSettings = viewModel::updateSettings,
            onToggleAutoScroll = viewModel::toggleAutoScroll,
            onDismiss = { showTypographySheet = false }
        )
    }

    if (showTtsSheet) {
        TtsControlSheet(
            ttsState = state.ttsState,
            settings = state.settings,
            onToggleTts = viewModel::toggleTts,
            onSkipParagraph = viewModel::ttsSkipParagraph,
            onUpdateSettings = viewModel::updateSettings,
            onSetSleepTimer = viewModel::setSleepTimer,
            onDismiss = { showTtsSheet = false }
        )
    }

    if (showContentsSheet) {
        ContentsAndAnnotationsSheet(
            chapters = state.chapters,
            currentChapterIndex = state.currentChapterIndex,
            annotations = state.annotations,
            onSelectChapter = { idx -> viewModel.jumpTo(idx, 0) },
            onJumpToAnnotation = { ann -> viewModel.jumpTo(ann.chapterIndex, ann.paragraphIndex) },
            onDeleteAnnotation = viewModel::deleteAnnotation,
            onDismiss = { showContentsSheet = false }
        )
    }

    if (showSearchDialog) {
        InBookSearchDialog(
            query = state.searchQuery,
            hits = state.searchHits,
            onQueryChange = viewModel::searchInBook,
            onSelectHit = { hit ->
                viewModel.jumpTo(hit.chapterIndex, hit.paragraphIndex, highlightQuery = state.searchQuery)
            },
            onDismiss = { showSearchDialog = false }
        )
    }

    selectedParagraphForAction?.let { (pIdx, pText) ->
        ParagraphActionSheet(
            paragraphIndex = pIdx,
            paragraphText = pText,
            onHighlightAndNote = { tone, note ->
                viewModel.addHighlightOrNote(pIdx, pText, tone, note)
            },
            onBookmark = {
                viewModel.onParagraphVisible(pIdx)
                viewModel.toggleBookmarkAtCurrent()
            },
            onSpeakFromHere = { viewModel.startTtsFrom(pIdx) },
            onCopy = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Rebook excerpt", pText))
                Toast.makeText(context, "Copied paragraph", Toast.LENGTH_SHORT).show()
            },
            onLookup = {
                val query = Uri.encode(pText.split(Regex("\\s+")).take(6).joinToString(" "))
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=define+$query"))
                runCatching { context.startActivity(intent) }
            },
            onDismiss = { selectedParagraphForAction = null }
        )
    }
}

@Composable
private fun HudActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
        Text(text = label, color = tint, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ChapterNavButton(
    label: String,
    ink: Color,
    border: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp)
    ) {
        Text(text = label, color = ink, style = MaterialTheme.typography.labelLarge)
    }
}
