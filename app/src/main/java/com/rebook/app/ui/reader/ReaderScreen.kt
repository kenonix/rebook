package com.rebook.app.ui.reader

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rebook.app.domain.model.AnnotationType
import com.rebook.app.domain.model.BookFormat
import com.rebook.app.domain.model.PageTurnDirection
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
            pdfTwoPageInLandscape = state.settings.pdfTwoPageInLandscape,
            pageTurnDirection = state.settings.pageTurnDirection,
            onTogglePageTurnDirection = {
                viewModel.updateSettings { s ->
                    val next = if (s.pageTurnDirection == PageTurnDirection.LTR) PageTurnDirection.RTL else PageTurnDirection.LTR
                    s.copy(pageTurnDirection = next)
                }
            },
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
    DisposableEffect(
        state.settings.volumeKeyNavigation,
        state.settings.readingMode,
        state.settings.pagedParagraphsPerPage,
        state.settings.splitLongParagraphsInPaged,
        state.currentChapterIndex
    ) {
        if (state.settings.volumeKeyNavigation) {
            registerVolumeKeyHandler { isVolumeDown ->
                if (state.settings.readingMode == ReadingMode.PAGED) {
                    val chunks = TextFormatter.buildPagedChunks(
                        paragraphs = state.currentChapter?.paragraphs.orEmpty(),
                        splitLongParagraphs = state.settings.splitLongParagraphsInPaged
                    )
                    val step = state.settings.pagedParagraphsPerPage.coerceIn(1, 8)
                    if (isVolumeDown) {
                        if (pagedParagraphStart + step < chunks.size) {
                            pagedParagraphStart += step
                            chunks.getOrNull(pagedParagraphStart)?.let { viewModel.onParagraphVisible(it.originalParagraphIndex) }
                        } else {
                            viewModel.nextChapter()
                        }
                    } else {
                        if (pagedParagraphStart - step >= 0) {
                            pagedParagraphStart -= step
                            chunks.getOrNull(pagedParagraphStart)?.let { viewModel.onParagraphVisible(it.originalParagraphIndex) }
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

    // Scroll to active TTS paragraph or jumped chapter
    LaunchedEffect(state.currentChapterIndex, state.ttsState.currentParagraphIndex) {
        if (state.settings.readingMode == ReadingMode.SCROLL) {
            val target = if (state.ttsState.isSpeaking && state.ttsState.currentParagraphIndex >= 0) {
                state.ttsState.currentParagraphIndex + 1
            } else {
                state.currentParagraphIndex + 1
            }
            listState.animateScrollToItem(target.coerceAtLeast(0))
        } else if (state.ttsState.isSpeaking && state.ttsState.currentParagraphIndex >= 0) {
            pagedParagraphStart = state.ttsState.currentParagraphIndex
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
        if (state.errorMessage != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = state.errorMessage!!,
                    color = surfaceColors.ink,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ChapterNavButton(
                        label = "뒤로",
                        ink = surfaceColors.ink,
                        border = surfaceColors.chromeBorder,
                        onClick = onBack
                    )
                    ChapterNavButton(
                        label = "다시 시도",
                        ink = surfaceColors.ink,
                        border = surfaceColors.chromeBorder,
                        onClick = viewModel::retryHydration
                    )
                }
            }
        } else if (state.isLoading || state.currentChapter == null) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(color = surfaceColors.ink)
                Text(
                    text = "책 본문을 불러오는 중…",
                    color = surfaceColors.mutedInk,
                    style = MaterialTheme.typography.labelMedium
                )
            }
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

                    // End of chapter spacer
                    item(key = "chapter_footer") {
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }
            } else {
                // Paged Mode: configurable paragraph splitting + screen-zone touch turning (no buttons)
                val pagedChunks = remember(paragraphs, state.settings.splitLongParagraphsInPaged) {
                    TextFormatter.buildPagedChunks(
                        paragraphs = paragraphs,
                        splitLongParagraphs = state.settings.splitLongParagraphsInPaged
                    )
                }
                val pageSize = state.settings.pagedParagraphsPerPage.coerceIn(1, 8)
                val safeStart = pagedParagraphStart.coerceIn(0, (pagedChunks.size - 1).coerceAtLeast(0))
                val slice = pagedChunks.subList(safeStart, (safeStart + pageSize).coerceAtMost(pagedChunks.size))

                var lastZoneTapAt by remember { mutableLongStateOf(0L) }
                val isRtl = state.settings.pageTurnDirection == PageTurnDirection.RTL

                fun goPrevPage() {
                    if (safeStart - pageSize >= 0) {
                        pagedParagraphStart = safeStart - pageSize
                        pagedChunks.getOrNull(pagedParagraphStart)?.let {
                            viewModel.onParagraphVisible(it.originalParagraphIndex)
                        }
                    } else {
                        viewModel.previousChapter()
                    }
                }

                fun goNextPage() {
                    if (safeStart + pageSize < pagedChunks.size) {
                        pagedParagraphStart = safeStart + pageSize
                        pagedChunks.getOrNull(pagedParagraphStart)?.let {
                            viewModel.onParagraphVisible(it.originalParagraphIndex)
                        }
                    } else {
                        viewModel.nextChapter()
                    }
                }

                fun handleZoneTap(tapRootX: Float, screenWidthPx: Float) {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastZoneTapAt < 180L) return
                    lastZoneTapAt = now

                    val ratio = if (screenWidthPx > 0f) tapRootX / screenWidthPx else 0.5f
                    when {
                        ratio < 0.28f -> if (isRtl) goNextPage() else goPrevPage()
                        ratio > 0.72f -> if (isRtl) goPrevPage() else goNextPage()
                        else -> showHud = !showHud
                    }
                }

                val pagedScrollState = rememberScrollState()
                LaunchedEffect(safeStart, state.currentChapterIndex) {
                    pagedScrollState.scrollTo(0)
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(safeStart, pageSize, pagedChunks.size) {
                            val totalW = size.width.toFloat()
                            detectTapGestures(
                                onTap = { offset -> handleZoneTap(offset.x, totalW) }
                            )
                        }
                ) {
                    val screenWidthPx = with(LocalDensity.current) { maxWidth.toPx() }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(pagedScrollState)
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
                        slice.forEach { chunk ->
                            val highlight = chapterAnnotations.firstOrNull {
                                it.paragraphIndex == chunk.originalParagraphIndex && it.type != AnnotationType.BOOKMARK
                            }
                            val bgColor = if (highlight != null) {
                                Color(if (surfaceColors.isDark) highlight.tone.hexDark else highlight.tone.hexLight)
                            } else {
                                Color.Transparent
                            }
                            val formatted = remember(chunk.text, state.settings.bionicReading, state.activeHighlightQuery) {
                                TextFormatter.formatParagraph(
                                    text = chunk.text,
                                    bionicReading = state.settings.bionicReading,
                                    highlightQuery = state.activeHighlightQuery
                                )
                            }
                            var itemRootX by remember { mutableStateOf(0f) }
                            Text(
                                text = formatted,
                                color = surfaceColors.ink,
                                fontFamily = fontFamily,
                                fontSize = state.settings.fontSizeSp.sp,
                                lineHeight = (state.settings.fontSizeSp * state.settings.lineHeightMultiplier).sp,
                                textAlign = textAlign,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(bgColor)
                                    .onGloballyPositioned { coords -> itemRootX = coords.positionInRoot().x }
                                    .pointerInput(chunk, safeStart, pageSize, screenWidthPx) {
                                        detectTapGestures(
                                            onTap = { localOffset ->
                                                handleZoneTap(itemRootX + localOffset.x, screenWidthPx)
                                            },
                                            onLongPress = {
                                                selectedParagraphForAction = chunk.originalParagraphIndex to chunk.text
                                            }
                                        )
                                    }
                                    .padding(
                                        horizontal = if (bgColor != Color.Transparent) 6.dp else 0.dp,
                                        vertical = if (bgColor != Color.Transparent) 4.dp else 0.dp
                                    )
                            )
                        }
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
                            Slider(
                                value = state.currentChapterIndex.toFloat(),
                                onValueChange = { viewModel.jumpTo(it.toInt(), 0) },
                                valueRange = 0f..(state.chapters.lastIndex.coerceAtLeast(1)).toFloat(),
                                steps = (state.chapters.size - 2).coerceAtLeast(0),
                                modifier = Modifier.fillMaxWidth()
                            )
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
