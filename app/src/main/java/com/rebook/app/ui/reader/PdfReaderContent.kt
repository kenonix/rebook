package com.rebook.app.ui.reader

import android.content.res.Configuration
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rebook.app.domain.model.AnnotationType
import com.rebook.app.domain.model.Book
import com.rebook.app.domain.model.BookAnnotation
import com.rebook.app.domain.model.HighlightTone
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.domain.model.ReaderSettings
import com.rebook.app.reader.PdfPageCacheEngine
import com.rebook.app.ui.components.RebookCard
import com.rebook.app.ui.components.RebookChip
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.components.RebookSectionHeader
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.theme.ReaderSurfaceColors
import com.rebook.app.ui.theme.RebookTokens
import kotlinx.coroutines.delay

private val INVERT_COLOR_MATRIX = ColorMatrix(
    floatArrayOf(
        -1f, 0f, 0f, 0f, 255f,
        0f, -1f, 0f, 0f, 255f,
        0f, 0f, -1f, 0f, 255f,
        0f, 0f, 0f, 1f, 0f
    )
)

/**
 * Ultra-fast PDF reader backed by [PdfPageCacheEngine]:
 * - Multi-worker parallel native PDFium rendering + aggressive ahead-of-time LRU caching (0ms flips)
 * - Flush edge-to-edge 2-page spread in landscape orientation (zero center gap)
 * - Pinch-to-zoom + smooth 2D panning (left/right/up/down) + double-tap zoom
 * - Drag-to-underline block highlight mode + Post-it sticky notes (keyboard & handwriting)
 * - Configurable per-book / per-folder LTR & RTL page turn direction
 */
private data class PdfTempBookmarkItem(
    val id: Long,
    val pageIndex: Int,
    val label: String
)

@Composable
fun PdfReaderContent(
    book: Book,
    annotations: List<BookAnnotation>,
    settings: ReaderSettings,
    surfaceColors: ReaderSurfaceColors,
    pageTurnDirection: PageTurnDirection,
    onUpdateSettings: ((ReaderSettings) -> ReaderSettings) -> Unit,
    onTogglePageTurnDirection: () -> Unit,
    onAddPdfUnderline: (pageIndex: Int, x1: Float, y1: Float, x2: Float, y2: Float, tone: HighlightTone) -> Unit,
    onToggleBookmark: (pageIndex: Int) -> Unit,
    onAddPostIt: (pageIndex: Int, text: String, tone: HighlightTone) -> Unit,
    onSaveNoteMemo: (existingId: Long?, pageIndex: Int?, title: String, payloadJson: String) -> Unit,
    onUpdateAnnotation: (BookAnnotation) -> Unit,
    onDeleteAnnotation: (Long) -> Unit,
    onPageChanged: (pageIndex: Int, totalPages: Int) -> Unit,
    onBack: () -> Unit,
    registerVolumeKeyHandler: (((Boolean) -> Boolean)?) -> Unit
) {
    val context = LocalContext.current
    val appColors = RebookTokens.colors
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isRtl = pageTurnDirection == PageTurnDirection.RTL
    val warmthAlpha = settings.warmthAlpha
    val volumeKeyNavigation = settings.pdfVolumeKeyNavigation
    val pdfTwoPageInLandscape = settings.pdfTwoPageInLandscape

    var showHud by remember { mutableStateOf(false) }
    var showPdfSettingsSheet by remember { mutableStateOf(false) }
    val invertNight = settings.pdfInvertNight
    val zoomLocked = settings.pdfZoomLocked
    val autoCropMargins = settings.pdfAutoCropMargins
    val cropStrength = settings.pdfCropStrength
    val doubleTapZoom = settings.pdfDoubleTapZoom
    val prefetchPages = settings.pdfPrefetchPages
    val diskCacheEnabled = settings.pdfDiskCacheEnabled

    val isTwoPageSpread = when (settings.pdfPageLayoutMode) {
        1 -> false
        2 -> true
        else -> isLandscape && pdfTwoPageInLandscape
    }

    var zoomScale by remember(settings.pdfZoomLocked, settings.pdfLockedZoomScale) {
        mutableFloatStateOf(if (settings.pdfZoomLocked) settings.pdfLockedZoomScale.coerceIn(1f, 3.5f) else 1f)
    }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var swipeDragOffsetX by remember { mutableFloatStateOf(0f) }
    var underlinePenMode by remember { mutableStateOf(false) }
    var dragStartNorm by remember { mutableStateOf<Offset?>(null) }
    var dragEndNorm by remember { mutableStateOf<Offset?>(null) }

    var showNewPostItDialog by remember { mutableStateOf(false) }
    var showMemoMenuSheet by remember { mutableStateOf(false) }
    var openNoteMemoTarget by remember { mutableStateOf<Pair<BookAnnotation?, Boolean>?>(null) }
    var showGoToPageDialog by remember { mutableStateOf(false) }
    var tempBookmarks by remember(book.id) { mutableStateOf<List<PdfTempBookmarkItem>>(emptyList()) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var viewingPostIt by remember { mutableStateOf<BookAnnotation?>(null) }
    var editingPdfBlock by remember { mutableStateOf<BookAnnotation?>(null) }

    var pageCount by remember { mutableIntStateOf(book.totalChapters.coerceAtLeast(1)) }
    var currentPage by remember { mutableIntStateOf(book.currentChapterIndex.coerceAtLeast(0)) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var engineReady by remember { mutableStateOf<PdfPageCacheEngine?>(null) }
    var lastTapAt by remember { mutableLongStateOf(0L) }
    var lastDoubleTapCandidateAt by remember { mutableLongStateOf(0L) }

    // Cover (page 0) always displays alone as 1 page even in 2-page spread mode
    val showCoverAlone = isTwoPageSpread && currentPage == 0
    val effectiveTwoPage = isTwoPageSpread && !showCoverAlone && currentPage + 1 < pageCount
    val pageStep = if (effectiveTwoPage) 2 else 1

    val pdfBookmarks = remember(annotations) {
        annotations
            .filter { it.type == AnnotationType.BOOKMARK }
            .sortedBy { it.chapterIndex }
    }
    val isCurrentPageBookmarked = remember(pdfBookmarks, currentPage) {
        pdfBookmarks.any { it.chapterIndex == currentPage }
    }
    val pagePostIts = remember(annotations, currentPage) {
        annotations.filter { it.type == AnnotationType.POST_IT && it.chapterIndex == currentPage }
    }
    val pageNoteMemos = remember(annotations, currentPage) {
        annotations.filter { it.type == AnnotationType.NOTE_MEMO && it.chapterIndex == currentPage }
    }
    val bookNoteMemos = remember(annotations) {
        annotations.filter { it.type == AnnotationType.NOTE_MEMO && it.chapterIndex < 0 }
    }
    val pageUnderlines = remember(annotations, currentPage) {
        annotations.filter { it.type == AnnotationType.PDF_UNDERLINE && it.chapterIndex == currentPage }
    }

    LaunchedEffect(book.sourceUri) {
        val uriStr = book.sourceUri
        if (uriStr.isNullOrBlank()) {
            errorMessage = "PDF 파일 경로가 없습니다."
            return@LaunchedEffect
        }
        errorMessage = null
        val engine = PdfPageCacheEngine(context, Uri.parse(uriStr))
        engine.open()
            .onSuccess { count ->
                pageCount = count
                currentPage = currentPage.coerceIn(0, (count - 1).coerceAtLeast(0))
                engineReady = engine
            }
            .onFailure { err ->
                engine.close()
                errorMessage = "PDF를 열 수 없습니다: ${err.message ?: "권한 또는 파일 오류"}"
            }
    }

    DisposableEffect(engineReady) {
        val activeEngine = engineReady
        onDispose { activeEngine?.close() }
    }

    fun jumpToPage(target: Int) {
        currentPage = target.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        if (!zoomLocked) {
            zoomScale = 1f
            panOffset = Offset.Zero
        }
    }

    fun goNext() {
        val step = if (isTwoPageSpread && currentPage == 0) 1 else if (isTwoPageSpread) 2 else 1
        val next = currentPage + step
        if (next < pageCount) {
            jumpToPage(next)
        } else if (currentPage < pageCount - 1) {
            jumpToPage(pageCount - 1)
        }
    }

    fun goPrev() {
        val target = if (isTwoPageSpread && currentPage == 1) {
            0
        } else {
            val step = if (isTwoPageSpread) 2 else 1
            (currentPage - step).coerceAtLeast(0)
        }
        jumpToPage(target)
    }

    // Page change & HD prefetch are driven inside BoxWithConstraints once screen widthPx is known

    DisposableEffect(volumeKeyNavigation, pageCount, pageStep, currentPage) {
        if (volumeKeyNavigation) {
            registerVolumeKeyHandler { isVolumeDown ->
                if (isVolumeDown) goNext() else goPrev()
                true
            }
        } else {
            registerVolumeKeyHandler(null)
        }
        onDispose { registerVolumeKeyHandler(null) }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(surfaceColors.background)
    ) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val heightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val engine = engineReady

        // Screen-adaptive crisp HD target widths (supersampled ~1.35x for razor-sharp text)
        val baseSingleTargetW = (widthPx * 1.35f).toInt().coerceIn(1600, 2400)
        val baseSpreadTargetW = (widthPx * 0.72f).toInt().coerceIn(1200, 1800)
        val activeBaseTargetW = if (effectiveTwoPage) baseSpreadTargetW else baseSingleTargetW

        // Re-render at higher DPI automatically when user zooms in (> 1.25x)
        var settledZoomFactor by remember { mutableFloatStateOf(1f) }
        LaunchedEffect(zoomScale) {
            if (zoomScale <= 1.1f) {
                settledZoomFactor = 1f
            } else {
                delay(180L)
                settledZoomFactor = zoomScale.coerceIn(1f, 2.2f)
            }
        }
        val effectiveTargetW = (activeBaseTargetW * settledZoomFactor).toInt().coerceAtMost(3200)

        LaunchedEffect(
            currentPage,
            pageCount,
            isTwoPageSpread,
            autoCropMargins,
            cropStrength,
            engineReady,
            activeBaseTargetW,
            prefetchPages,
            diskCacheEnabled
        ) {
            if (pageCount > 0) {
                onPageChanged(currentPage, pageCount)
            }
            engineReady?.prefetchAround(
                currentPage = currentPage,
                isTwoPageSpread = isTwoPageSpread,
                autoCropMargins = autoCropMargins,
                targetWidthPx = activeBaseTargetW,
                prefetchCount = prefetchPages,
                enableDiskCache = diskCacheEnabled,
                cropStrength = cropStrength
            )
        }

        when {
            errorMessage != null -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = errorMessage!!,
                        color = surfaceColors.ink,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            engine == null -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(color = surfaceColors.ink)
                    Text(
                        text = "PDF 고속 캐시 준비 중…",
                        color = surfaceColors.mutedInk,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (underlinePenMode) {
                                Modifier.pointerInput(currentPage, widthPx, heightPx) {
                                    detectDragGestures(
                                        onDragStart = { start ->
                                            val norm = Offset(
                                                (start.x / widthPx).coerceIn(0f, 1f),
                                                (start.y / heightPx).coerceIn(0f, 1f)
                                            )
                                            dragStartNorm = norm
                                            dragEndNorm = norm
                                        },
                                        onDrag = { change, _ ->
                                            change.consume()
                                            dragEndNorm = Offset(
                                                (change.position.x / widthPx).coerceIn(0f, 1f),
                                                (change.position.y / heightPx).coerceIn(0f, 1f)
                                            )
                                        },
                                        onDragEnd = {
                                            val s = dragStartNorm
                                            val e = dragEndNorm
                                            if (s != null && e != null) {
                                                val x1 = minOf(s.x, e.x)
                                                val y1 = minOf(s.y, e.y)
                                                val x2 = maxOf(s.x, e.x)
                                                val y2 = maxOf(s.y, e.y)
                                                if (x2 - x1 > 0.02f && y2 - y1 > 0.008f) {
                                                    onAddPdfUnderline(currentPage, x1, y1, x2, y2, HighlightTone.AMBER)
                                                }
                                            }
                                            dragStartNorm = null
                                            dragEndNorm = null
                                        },
                                        onDragCancel = {
                                            dragStartNorm = null
                                            dragEndNorm = null
                                        }
                                    )
                                }
                            } else {
                                val swipeThresholdPx = with(density) { 56.dp.toPx() }
                                val touchSlopPx = with(density) { 10.dp.toPx() }
                                Modifier
                                    .pointerInput(widthPx, heightPx, zoomLocked, pageCount, pageStep, currentPage, isRtl) {
                                        awaitEachGesture {
                                            awaitFirstDown(requireUnconsumed = false)
                                            var accumX = 0f
                                            var accumY = 0f
                                            var isHorizontalSwipe = false
                                            var didMultiTouch = false
                                            do {
                                                val event = awaitPointerEvent()
                                                val pressedCount = event.changes.count { it.pressed }
                                                if (pressedCount >= 2) {
                                                    didMultiTouch = true
                                                    isHorizontalSwipe = false
                                                    swipeDragOffsetX = 0f
                                                    val zoomChange = event.calculateZoom()
                                                    val panChange = event.calculatePan()
                                                    val newScale = if (zoomLocked) zoomScale else (zoomScale * zoomChange).coerceIn(1f, 3.5f)
                                                    zoomScale = newScale
                                                    if (newScale > 1.02f) {
                                                        val maxPanX = (widthPx * (newScale - 1f)) / 2f
                                                        val maxPanY = (heightPx * (newScale - 1f)) / 2f
                                                        panOffset = Offset(
                                                            x = (panOffset.x + panChange.x).coerceIn(-maxPanX, maxPanX),
                                                            y = (panOffset.y + panChange.y).coerceIn(-maxPanY, maxPanY)
                                                        )
                                                    } else {
                                                        panOffset = Offset.Zero
                                                    }
                                                    event.changes.forEach { it.consume() }
                                                } else if (pressedCount == 1 && !didMultiTouch) {
                                                    val change = event.changes.first()
                                                    val delta = change.position - change.previousPosition
                                                    if (zoomScale > 1.02f) {
                                                        if (kotlin.math.abs(delta.x) > 0.5f || kotlin.math.abs(delta.y) > 0.5f) {
                                                            val maxPanX = (widthPx * (zoomScale - 1f)) / 2f
                                                            val maxPanY = (heightPx * (zoomScale - 1f)) / 2f
                                                            panOffset = Offset(
                                                                x = (panOffset.x + delta.x).coerceIn(-maxPanX, maxPanX),
                                                                y = (panOffset.y + delta.y).coerceIn(-maxPanY, maxPanY)
                                                            )
                                                            change.consume()
                                                        }
                                                    } else {
                                                        accumX += delta.x
                                                        accumY += delta.y
                                                        if (!isHorizontalSwipe && kotlin.math.abs(accumX) > touchSlopPx && kotlin.math.abs(accumX) > kotlin.math.abs(accumY) * 1.15f) {
                                                            isHorizontalSwipe = true
                                                        }
                                                        if (isHorizontalSwipe) {
                                                            swipeDragOffsetX = (accumX * 0.35f).coerceIn(-swipeThresholdPx * 1.2f, swipeThresholdPx * 1.2f)
                                                            change.consume()
                                                        }
                                                    }
                                                }
                                            } while (event.changes.any { it.pressed })

                                            if (isHorizontalSwipe && kotlin.math.abs(accumX) >= swipeThresholdPx) {
                                                // Pull right side inward (accumX < 0) = next page (LTR); pull left side inward (accumX > 0) = prev page (LTR)
                                                if (accumX < 0f) {
                                                    if (isRtl) goPrev() else goNext()
                                                } else {
                                                    if (isRtl) goNext() else goPrev()
                                                }
                                            }
                                            swipeDragOffsetX = 0f
                                        }
                                    }
                                    .pointerInput(widthPx, heightPx, pageCount, pageStep, currentPage, isRtl, pageUnderlines, zoomLocked, doubleTapZoom) {
                                        // onDoubleTap is intentionally null so left/right page-turn taps fire in 0ms
                                        // instead of waiting 300ms for Android's ViewConfiguration.doubleTapTimeoutMillis.
                                        detectTapGestures(
                                            onTap = { offset ->
                                                val now = SystemClock.elapsedRealtime()
                                                if (now - lastTapAt < 45L) return@detectTapGestures
                                                lastTapAt = now

                                                // Hit-test existing PDF underline/highlight blocks first
                                                val normX = (offset.x / widthPx).coerceIn(0f, 1f)
                                                val normY = (offset.y / heightPx).coerceIn(0f, 1f)
                                                val hitBlock = pageUnderlines.firstOrNull { ann ->
                                                    val parts = ann.note.split(",")
                                                    if (parts.size == 4) {
                                                        val x1 = parts[0].toFloatOrNull() ?: return@firstOrNull false
                                                        val y1 = parts[1].toFloatOrNull() ?: return@firstOrNull false
                                                        val x2 = parts[2].toFloatOrNull() ?: return@firstOrNull false
                                                        val y2 = parts[3].toFloatOrNull() ?: return@firstOrNull false
                                                        normX in (x1 - 0.015f)..(x2 + 0.015f) &&
                                                            normY in (y1 - 0.015f)..(y2 + 0.015f)
                                                    } else false
                                                }
                                                if (hitBlock != null) {
                                                    editingPdfBlock = hitBlock
                                                    return@detectTapGestures
                                                }

                                                val ratio = offset.x / widthPx
                                                val isEdgeTurnZone = ratio < 0.28f || ratio > 0.72f

                                                // Instant 0ms page turn on left/right zones when not zoomed in
                                                if (isEdgeTurnZone && zoomScale <= 1.05f) {
                                                    lastDoubleTapCandidateAt = 0L
                                                    if (ratio < 0.28f) {
                                                        if (isRtl) goNext() else goPrev()
                                                    } else {
                                                        if (isRtl) goPrev() else goNext()
                                                    }
                                                    return@detectTapGestures
                                                }

                                                // Lightweight double-tap zoom on center zone or while zoomed in (no 300ms delay on page turns)
                                                if (doubleTapZoom && !zoomLocked && (now - lastDoubleTapCandidateAt) <= 280L) {
                                                    lastDoubleTapCandidateAt = 0L
                                                    if (zoomScale > 1.05f) {
                                                        zoomScale = 1f
                                                        panOffset = Offset.Zero
                                                    } else {
                                                        zoomScale = 2f
                                                    }
                                                    return@detectTapGestures
                                                }
                                                lastDoubleTapCandidateAt = now
                                                showHud = !showHud
                                            }
                                        )
                                    }
                            }
                        )
                        .graphicsLayer(
                            scaleX = zoomScale,
                            scaleY = zoomScale,
                            translationX = panOffset.x + swipeDragOffsetX,
                            translationY = panOffset.y
                        )
                        .padding(
                            start = if (isTwoPageSpread) 0.dp else 4.dp,
                            end = if (isTwoPageSpread) 0.dp else 4.dp,
                            top = 22.dp,
                            bottom = 4.dp
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (effectiveTwoPage) {
                        val firstPage = currentPage
                        val secondPage = currentPage + 1
                        val leftPageIndex = if (isRtl) secondPage else firstPage
                        val rightPageIndex = if (isRtl) firstPage else secondPage

                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                if (leftPageIndex in 0 until pageCount) {
                                    FastPdfPageView(
                                        engine = engine,
                                        pageIndex = leftPageIndex,
                                        invertNight = invertNight,
                                        autoCropMargins = autoCropMargins,
                                        cropStrength = cropStrength,
                                        targetWidthPx = effectiveTargetW,
                                        surfaceColors = surfaceColors,
                                        imageAlignment = Alignment.CenterEnd,
                                        roundedCorners = false
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (rightPageIndex in 0 until pageCount) {
                                    FastPdfPageView(
                                        engine = engine,
                                        pageIndex = rightPageIndex,
                                        invertNight = invertNight,
                                        autoCropMargins = autoCropMargins,
                                        cropStrength = cropStrength,
                                        targetWidthPx = effectiveTargetW,
                                        surfaceColors = surfaceColors,
                                        imageAlignment = Alignment.CenterStart,
                                        roundedCorners = false
                                    )
                                }
                            }
                        }
                    } else {
                        FastPdfPageView(
                            engine = engine,
                            pageIndex = currentPage,
                            invertNight = invertNight,
                            autoCropMargins = autoCropMargins,
                            cropStrength = cropStrength,
                            targetWidthPx = effectiveTargetW,
                            surfaceColors = surfaceColors,
                            imageAlignment = Alignment.Center,
                            roundedCorners = true
                        )
                    }

                    // Render saved PDF underline/highlight blocks + active drag selection box
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        for (ann in pageUnderlines) {
                            val parts = ann.note.split(",")
                            if (parts.size == 4) {
                                val x1 = (parts[0].toFloatOrNull() ?: continue) * size.width
                                val y1 = (parts[1].toFloatOrNull() ?: continue) * size.height
                                val x2 = (parts[2].toFloatOrNull() ?: continue) * size.width
                                val y2 = (parts[3].toFloatOrNull() ?: continue) * size.height
                                val lineColor = Color(if (surfaceColors.isDark) ann.tone.underlineDark else ann.tone.underlineLight)
                                drawLine(
                                    color = lineColor,
                                    start = Offset(x1, y2),
                                    end = Offset(x2, y2),
                                    strokeWidth = 6f,
                                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                                )
                            }
                        }
                        val s = dragStartNorm
                        val e = dragEndNorm
                        if (s != null && e != null) {
                            val x1 = minOf(s.x, e.x) * size.width
                            val y1 = minOf(s.y, e.y) * size.height
                            val x2 = maxOf(s.x, e.x) * size.width
                            val y2 = maxOf(s.y, e.y) * size.height
                            drawRect(
                                color = Color(0x55F59E0B),
                                topLeft = Offset(x1, y1),
                                size = Size((x2 - x1).coerceAtLeast(2f), (y2 - y1).coerceAtLeast(4f))
                            )
                        }
                    }
                }
            }
        }

        // Floating Post-it & Note Memo pins on current PDF page
        if (pagePostIts.isNotEmpty() || pageNoteMemos.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = if (showHud) 68.dp else 14.dp, end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.End
            ) {
                pageNoteMemos.forEach { memo ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFDBEAFE).copy(alpha = 0.94f))
                            .border(1.dp, Color(0xFF2563EB).copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .clickable { openNoteMemoTarget = memo to false }
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Draw,
                            contentDescription = "Note Memo",
                            tint = Color(0xFF1D4ED8),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = memo.excerpt.ifBlank { tr("노트 메모", "Note Memo") }.take(18),
                            color = Color(0xFF1E3A8A),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                }
                pagePostIts.forEach { postIt ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(postIt.tone.hexLight).copy(alpha = 0.92f))
                            .border(1.dp, Color.Black.copy(alpha = 0.18f), RoundedCornerShape(8.dp))
                            .clickable { viewingPostIt = postIt }
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.StickyNote2,
                            contentDescription = "Post-it",
                            tint = Color(0xFF18181B),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = postIt.note.take(18),
                            color = Color(0xFF18181B),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Active Underline Pen Banner
        if (underlinePenMode) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = if (showHud) 100.dp else 36.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(surfaceColors.chromeSurface)
                    .border(1.dp, surfaceColors.chromeBorder, RoundedCornerShape(999.dp))
                    .clickable { underlinePenMode = false }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Outlined.BorderColor, contentDescription = null, tint = surfaceColors.ink, modifier = Modifier.size(15.dp))
                Text(
                    text = "드래그로 블록 밑줄 긋기 (완료하려면 탭)",
                    color = surfaceColors.ink,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }

        // Floating quick return chip when temporary bookmark(s) exist on another page
        val latestOtherTemp = tempBookmarks.lastOrNull { it.pageIndex != currentPage }
        if (latestOtherTemp != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .navigationBarsPadding()
                    .padding(start = 14.dp, bottom = if (showHud) 104.dp else 40.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(surfaceColors.chromeSurface.copy(alpha = 0.95f))
                    .border(1.dp, Color(0xFFD97706), RoundedCornerShape(999.dp))
                    .clickable {
                        if (tempBookmarks.size == 1) {
                            jumpToPage(latestOtherTemp.pageIndex)
                        } else {
                            showBookmarksSheet = true
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Outlined.PushPin, contentDescription = null, tint = Color(0xFFD97706), modifier = Modifier.size(14.dp))
                Text(
                    text = if (tempBookmarks.size == 1) {
                        tr("임시 북마크 (p.${latestOtherTemp.pageIndex + 1})", "Return to p.${latestOtherTemp.pageIndex + 1}")
                    } else {
                        tr("임시 북마크 ${tempBookmarks.size}개", "${tempBookmarks.size} Temp Pins")
                    },
                    color = surfaceColors.ink,
                    style = MaterialTheme.typography.labelMedium
                )
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Clear pins",
                    tint = surfaceColors.mutedInk,
                    modifier = Modifier
                        .size(14.dp)
                        .clickable {
                            if (tempBookmarks.size == 1) {
                                tempBookmarks = emptyList()
                            } else {
                                showBookmarksSheet = true
                            }
                        }
                )
            }
        }

        // Minimal top status bar (Date/Time on left, Signal/Battery on right) & bottom telemetry when HUD is hidden
        if (!showHud && engine != null) {
            ReaderMiniStatusBar(
                textColor = surfaceColors.mutedInk,
                modifier = Modifier.align(Alignment.TopCenter)
            )
            val pageText = if (effectiveTwoPage) {
                "${currentPage + 1}-${currentPage + 2} / $pageCount"
            } else {
                "${currentPage + 1} / $pageCount"
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = book.title,
                    color = surfaceColors.mutedInk,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = pageText,
                    color = surfaceColors.mutedInk,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        // Top HUD (follows App Theme)
        AnimatedVisibility(
            visible = showHud,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(appColors.surface.copy(alpha = 0.96f))
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back",
                            tint = appColors.foreground
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = book.title,
                            color = appColors.foreground,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val label = if (effectiveTwoPage) {
                            "PDF 2P · ${currentPage + 1}-${currentPage + 2}/$pageCount · ${String.format("%.0f%%", zoomScale * 100)}"
                        } else {
                            "PDF · ${currentPage + 1}/$pageCount · ${String.format("%.0f%%", zoomScale * 100)}"
                        }
                        Text(
                            text = label,
                            color = appColors.foregroundMuted,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    IconButton(
                        onClick = { showBookmarksSheet = true },
                        modifier = Modifier.size(34.dp)
                    ) {
                        val hasAnyPin = tempBookmarks.isNotEmpty()
                        Icon(
                            Icons.Outlined.PushPin,
                            contentDescription = tr("북마크 · 임시 북마크", "Bookmarks & Temp Pins"),
                            tint = if (hasAnyPin) Color(0xFFD97706) else appColors.foreground,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = { onToggleBookmark(currentPage) },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = if (isCurrentPageBookmarked) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                            contentDescription = tr("북마크", "Bookmark"),
                            tint = if (isCurrentPageBookmarked) Color(0xFFD97706) else appColors.foreground,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = { underlinePenMode = !underlinePenMode }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Outlined.BorderColor,
                            contentDescription = tr("밑줄 블록", "Underline block"),
                            tint = if (underlinePenMode) Color(0xFFD97706) else appColors.foreground,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(onClick = { showMemoMenuSheet = true }, modifier = Modifier.size(34.dp)) {
                        val hasAnyMemo = pagePostIts.isNotEmpty() || pageNoteMemos.isNotEmpty() || bookNoteMemos.isNotEmpty()
                        Icon(
                            Icons.Outlined.StickyNote2,
                            contentDescription = tr("메모 (포스트잇 · 노트 메모)", "Memos (Post-it & Note Memo)"),
                            tint = if (hasAnyMemo) Color(0xFF2563EB) else appColors.foreground,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(onClick = { showPdfSettingsSheet = true }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Outlined.Tune,
                            contentDescription = tr("PDF 설정", "PDF Settings"),
                            tint = appColors.foreground,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                RebookDivider()
            }
        }

        // Bottom Page Scrubber HUD (follows App Theme)
        AnimatedVisibility(
            visible = showHud && pageCount > 1,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(appColors.surface.copy(alpha = 0.96f))
                    .navigationBarsPadding()
            ) {
                RebookDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Slider(
                        value = currentPage.toFloat(),
                        onValueChange = { target ->
                            jumpToPage(target.toInt())
                        },
                        valueRange = 0f..(pageCount - 1).coerceAtLeast(1).toFloat(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            RebookChip(
                                label = if (isRtl) tr("← 좌넘김", "← RTL") else tr("우넘김 →", "LTR →"),
                                selected = isRtl,
                                onClick = onTogglePageTurnDirection
                            )
                            IconButton(
                                onClick = {
                                    val next = (zoomScale - 0.35f).coerceAtLeast(1f)
                                    zoomScale = next
                                    if (next <= 1.02f) panOffset = Offset.Zero
                                    if (zoomLocked) onUpdateSettings { it.copy(pdfLockedZoomScale = next) }
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Outlined.ZoomOut, contentDescription = "Zoom out", tint = appColors.foreground, modifier = Modifier.size(18.dp))
                            }
                            Text(
                                text = String.format("%.0f%%", zoomScale * 100),
                                color = appColors.foregroundMuted,
                                style = MaterialTheme.typography.labelSmall
                            )
                            IconButton(
                                onClick = {
                                    val next = (zoomScale + 0.35f).coerceAtMost(3.5f)
                                    zoomScale = next
                                    if (zoomLocked) onUpdateSettings { it.copy(pdfLockedZoomScale = next) }
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Outlined.ZoomIn, contentDescription = "Zoom in", tint = appColors.foreground, modifier = Modifier.size(18.dp))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            RebookChip(
                                label = tr("${currentPage + 1}/$pageCount · 이동", "${currentPage + 1}/$pageCount · Go"),
                                mono = true,
                                onClick = { showGoToPageDialog = true }
                            )
                            RebookChip(
                                label = tr("설정", "Settings"),
                                leadingIcon = Icons.Outlined.Tune,
                                onClick = { showPdfSettingsSheet = true }
                            )
                        }
                    }
                }
            }
        }

        if (showGoToPageDialog) {
            var pageInput by remember { mutableStateOf((currentPage + 1).toString()) }
            AlertDialog(
                onDismissRequest = { showGoToPageDialog = false },
                title = { Text(tr("페이지 이동", "Go to Page")) },
                text = {
                    OutlinedTextField(
                        value = pageInput,
                        onValueChange = { pageInput = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = { Text("1 ~ $pageCount") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        pageInput.toIntOrNull()?.let { num ->
                            jumpToPage((num - 1).coerceIn(0, pageCount - 1))
                        }
                        showGoToPageDialog = false
                    }) {
                        Text(tr("이동", "Go"))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showGoToPageDialog = false }) {
                        Text(tr("취소", "Cancel"))
                    }
                }
            )
        }

        openNoteMemoTarget?.let { (existingMemo, initialBookScoped) ->
            PdfNoteMemoEditorDialog(
                bookTitle = book.title,
                currentPage = currentPage,
                existingAnnotation = existingMemo,
                initialBookScoped = initialBookScoped,
                onSave = onSaveNoteMemo,
                onDelete = onDeleteAnnotation,
                onDismiss = { openNoteMemoTarget = null }
            )
        }

        if (warmthAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFFFF9800).copy(alpha = warmthAlpha))
            )
        }
    }

    if (showMemoMenuSheet) {
        PdfMemoMenuSheet(
            currentPage = currentPage,
            pagePostIts = pagePostIts,
            pageNoteMemos = pageNoteMemos,
            bookNoteMemos = bookNoteMemos,
            onNewPostIt = { showNewPostItDialog = true },
            onNewNoteMemo = { bookScoped ->
                showHud = false
                openNoteMemoTarget = null to bookScoped
            },
            onOpenPostIt = { postIt -> viewingPostIt = postIt },
            onOpenNoteMemo = { memo ->
                showHud = false
                openNoteMemoTarget = memo to (memo.chapterIndex < 0)
            },
            onDeleteAnnotation = onDeleteAnnotation,
            onDismiss = { showMemoMenuSheet = false }
        )
    }

    if (showNewPostItDialog) {
        PostItNoteDialog(
            titleLabel = "${book.title} · Page ${currentPage + 1}",
            onSave = { text, tone -> onAddPostIt(currentPage, text, tone) },
            onDismiss = { showNewPostItDialog = false }
        )
    }

    viewingPostIt?.let { postIt ->
        PostItNoteDialog(
            titleLabel = "${book.title} · ${postIt.chapterTitle}",
            initialText = postIt.note,
            initialTone = postIt.tone,
            onSave = { newText, newTone ->
                onDeleteAnnotation(postIt.id)
                onAddPostIt(postIt.chapterIndex, newText, newTone)
            },
            onDelete = { onDeleteAnnotation(postIt.id) },
            onDismiss = { viewingPostIt = null }
        )
    }

    editingPdfBlock?.let { block ->
        AnnotationEditSheet(
            annotation = block,
            isPdfBlock = true,
            onUpdate = onUpdateAnnotation,
            onDelete = onDeleteAnnotation,
            onDismiss = { editingPdfBlock = null }
        )
    }

    if (showBookmarksSheet) {
        val currentPageLabel = "Page ${currentPage + 1} / $pageCount"
        PdfBookmarksSheet(
            currentPage = currentPage,
            pageCount = pageCount,
            isCurrentPageBookmarked = isCurrentPageBookmarked,
            bookmarks = pdfBookmarks,
            tempBookmarks = tempBookmarks,
            onToggleCurrentBookmark = { onToggleBookmark(currentPage) },
            onJumpToPage = { pageIdx ->
                showBookmarksSheet = false
                jumpToPage(pageIdx)
            },
            onDeleteBookmark = onDeleteAnnotation,
            onAddCurrentTempBookmark = {
                val exists = tempBookmarks.any { it.pageIndex == currentPage }
                if (!exists) {
                    tempBookmarks = tempBookmarks + PdfTempBookmarkItem(
                        id = System.nanoTime(),
                        pageIndex = currentPage,
                        label = currentPageLabel
                    )
                }
            },
            onDeleteTempBookmark = { id ->
                tempBookmarks = tempBookmarks.filterNot { it.id == id }
            },
            onClearAllTempBookmarks = {
                tempBookmarks = emptyList()
            },
            onDismiss = { showBookmarksSheet = false }
        )
    }

    if (showPdfSettingsSheet) {
        val cacheClearedMsg = tr("PDF 디스크 캐시를 비웠습니다.", "Cleared PDF disk cache.")
        PdfSettingsSheet(
            settings = settings,
            pageTurnDirection = pageTurnDirection,
            currentZoomScale = zoomScale,
            onTogglePageTurnDirection = onTogglePageTurnDirection,
            onUpdateSettings = onUpdateSettings,
            onClearDiskCache = {
                engineReady?.clearDiskCache()
                Toast.makeText(
                    context,
                    cacheClearedMsg,
                    Toast.LENGTH_SHORT
                ).show()
            },
            onDismiss = { showPdfSettingsSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfSettingsSheet(
    settings: ReaderSettings,
    pageTurnDirection: PageTurnDirection,
    currentZoomScale: Float,
    onTogglePageTurnDirection: () -> Unit,
    onUpdateSettings: ((ReaderSettings) -> ReaderSettings) -> Unit,
    onClearDiskCache: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isRtl = pageTurnDirection == PageTurnDirection.RTL

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.foreground
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr("PDF 보기 설정", "PDF Reader Settings"),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.foreground
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = tr("닫기", "Close"),
                        tint = colors.foregroundMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // 1. 화면 표시 (Display)
            RebookSectionHeader(title = tr("화면 표시", "Display"))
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
                        Text(
                            text = tr("페이지 보기", "Page Layout"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.foreground
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            RebookChip(
                                label = tr("1페이지", "1P"),
                                selected = settings.pdfPageLayoutMode == 1,
                                onClick = { onUpdateSettings { it.copy(pdfPageLayoutMode = 1) } }
                            )
                            RebookChip(
                                label = tr("2페이지", "2P"),
                                selected = settings.pdfPageLayoutMode == 2,
                                onClick = { onUpdateSettings { it.copy(pdfPageLayoutMode = 2) } }
                            )
                            RebookChip(
                                label = tr("가로 자동", "Auto"),
                                selected = settings.pdfPageLayoutMode == 0,
                                onClick = { onUpdateSettings { it.copy(pdfPageLayoutMode = 0, pdfTwoPageInLandscape = true) } }
                            )
                        }
                    }

                    RebookDivider()

                    PdfToggleRow(
                        label = tr("색상 반전 (야간 모드)", "Invert Colors (Night Mode)"),
                        checked = settings.pdfInvertNight,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(pdfInvertNight = v) } }
                    )

                    RebookDivider()

                    PdfToggleRow(
                        label = tr("여백 자동 제거", "Auto Crop Margins"),
                        checked = settings.pdfAutoCropMargins,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(pdfAutoCropMargins = v) } }
                    )

                    if (settings.pdfAutoCropMargins) {
                        Column(
                            modifier = Modifier.padding(top = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = tr("여백 제거 강도", "Crop Aggressiveness"),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.foregroundMuted
                                )
                                Text(
                                    text = "${settings.pdfCropStrength}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.foreground
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    40 to tr("약하게", "Light"),
                                    70 to tr("보통", "Medium"),
                                    100 to tr("강하게", "Strong"),
                                    115 to tr("최대", "Max")
                                ).forEach { (preset, label) ->
                                    RebookChip(
                                        label = label,
                                        selected = settings.pdfCropStrength == preset,
                                        onClick = {
                                            onUpdateSettings { it.copy(pdfCropStrength = preset) }
                                        }
                                    )
                                }
                            }
                            Slider(
                                value = settings.pdfCropStrength.toFloat().coerceIn(20f, 120f),
                                onValueChange = { raw ->
                                    val snapped = ((raw / 5f).toInt() * 5).coerceIn(20, 120)
                                    if (snapped != settings.pdfCropStrength) {
                                        onUpdateSettings { it.copy(pdfCropStrength = snapped) }
                                    }
                                },
                                valueRange = 20f..120f,
                                steps = 19,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    RebookDivider()

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = tr("따뜻한 화면 색감 (블루라이트 필터)", "Warm Screen Filter"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.foreground
                            )
                            Text(
                                text = "${((settings.warmthAlpha / 0.35f) * 100f).toInt().coerceIn(0, 100)}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.foregroundMuted
                            )
                        }
                        Slider(
                            value = settings.warmthAlpha,
                            onValueChange = { v -> onUpdateSettings { it.copy(warmthAlpha = v) } },
                            valueRange = 0f..0.35f,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // 2. 조작 및 넘김 (Controls)
            RebookSectionHeader(title = tr("조작 및 넘김", "Controls & Navigation"))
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
                        Text(
                            text = tr("페이지 넘김 방향", "Page Turn Direction"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.foreground
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            RebookChip(
                                label = tr("우넘김 →", "LTR →"),
                                selected = !isRtl,
                                onClick = { if (isRtl) onTogglePageTurnDirection() }
                            )
                            RebookChip(
                                label = tr("← 좌넘김", "← RTL"),
                                selected = isRtl,
                                onClick = { if (!isRtl) onTogglePageTurnDirection() }
                            )
                        }
                    }

                    RebookDivider()

                    PdfToggleRow(
                        label = tr("볼륨키로 페이지 넘기기", "Volume Key Page Turn"),
                        subtitle = tr("PDF 화면에서 볼륨 버튼으로 이전/다음 이동", "Use volume buttons to turn pages in PDF"),
                        checked = settings.pdfVolumeKeyNavigation,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(pdfVolumeKeyNavigation = v) } }
                    )

                    RebookDivider()

                    PdfToggleRow(
                        label = tr("더블탭 2× 확대 / 축소", "Double-Tap 2× Zoom"),
                        checked = settings.pdfDoubleTapZoom,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(pdfDoubleTapZoom = v) } }
                    )

                    RebookDivider()

                    PdfToggleRow(
                        label = tr("현재 확대 배율 잠금", "Lock Current Zoom Scale"),
                        subtitle = if (settings.pdfZoomLocked) {
                            tr(
                                "고정 배율: ${String.format("%.0f%%", settings.pdfLockedZoomScale * 100)}",
                                "Locked at ${String.format("%.0f%%", settings.pdfLockedZoomScale * 100)}"
                            )
                        } else null,
                        checked = settings.pdfZoomLocked,
                        onCheckedChange = { nextLock ->
                            onUpdateSettings {
                                it.copy(
                                    pdfZoomLocked = nextLock,
                                    pdfLockedZoomScale = if (nextLock) currentZoomScale else 1f
                                )
                            }
                        }
                    )
                }
            }

            // 3. 성능 및 프리패치 캐시 (Performance & Prefetch Cache)
            RebookSectionHeader(title = tr("성능 및 페이지 캐싱", "Performance & Page Caching"))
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
                            Text(
                                text = tr("미리 준비할 페이지 수", "Prefetch Pages Ahead"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.foreground
                            )
                            Text(
                                text = tr("읽기 방향을 감지해 이전·다음 페이지를 선렌더링", "Direction-aware background rendering"),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.foregroundSubtle
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(4, 8, 12).forEach { count ->
                                RebookChip(
                                    label = tr("${count}장", "$count"),
                                    selected = settings.pdfPrefetchPages == count ||
                                        (count == 8 && settings.pdfPrefetchPages !in listOf(4, 8, 12)),
                                    onClick = { onUpdateSettings { it.copy(pdfPrefetchPages = count) } }
                                )
                            }
                        }
                    }

                    RebookDivider()

                    PdfToggleRow(
                        label = tr("L2 디스크 캐시 사용", "Enable L2 Disk Cache"),
                        subtitle = tr("RAM 밖의 페이지도 디스크에 보관해 즉시 재로딩 (최대 120MB)", "Keep extra rendered pages on disk (up to 120MB)"),
                        checked = settings.pdfDiskCacheEnabled,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(pdfDiskCacheEnabled = v) } }
                    )

                    RebookDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tr("렌더링 디스크 캐시 비우기", "Clear Rendered Disk Cache"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.foreground
                        )
                        RebookChip(
                            label = tr("캐시 삭제", "Clear"),
                            leadingIcon = Icons.Outlined.DeleteOutline,
                            onClick = onClearDiskCache
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun PdfToggleRow(
    label: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = RebookTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.foreground
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.foregroundSubtle
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun FastPdfPageView(
    engine: PdfPageCacheEngine,
    pageIndex: Int,
    invertNight: Boolean,
    autoCropMargins: Boolean,
    cropStrength: Int,
    targetWidthPx: Int,
    surfaceColors: ReaderSurfaceColors,
    imageAlignment: Alignment = Alignment.Center,
    roundedCorners: Boolean = true
) {
    var renderedBitmap by remember(engine, pageIndex, autoCropMargins, cropStrength) {
        mutableStateOf<ImageBitmap?>(engine.getCachedAny(pageIndex, autoCropMargins, cropStrength)?.first)
    }

    LaunchedEffect(engine, pageIndex, autoCropMargins, cropStrength, targetWidthPx) {
        val fullHit = engine.getCachedFull(pageIndex, autoCropMargins, minWidthPx = targetWidthPx, cropStrength = cropStrength)
        if (fullHit != null) {
            renderedBitmap = fullHit.first
            return@LaunchedEffect
        }
        if (renderedBitmap == null && !engine.hasDiskCache(pageIndex, autoCropMargins, targetWidthPx, cropStrength)) {
            engine.renderFastPreview(pageIndex, autoCropMargins, cropStrength)?.let { (fastBmp, _) ->
                renderedBitmap = fastBmp
            }
            // Short 50ms settle delay only when we had to rasterize a fresh page from PDFium
            delay(50L)
        }
        engine.renderFull(
            pageIndex = pageIndex,
            targetWidthPx = targetWidthPx,
            autoCropMargins = autoCropMargins,
            cropStrength = cropStrength
        )?.let { (fullBmp, _) ->
            renderedBitmap = fullBmp
        }
    }

    val bmp = renderedBitmap
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = "Page ${pageIndex + 1}",
            alignment = imageAlignment,
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.High,
            colorFilter = if (invertNight) ColorFilter.colorMatrix(INVERT_COLOR_MATRIX) else null,
            modifier = Modifier
                .fillMaxSize()
                .then(if (roundedCorners) Modifier.clip(RoundedCornerShape(4.dp)) else Modifier)
        )
    } else {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = imageAlignment
        ) {
            Text(
                text = "Page ${pageIndex + 1}",
                color = surfaceColors.mutedInk,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfBookmarksSheet(
    currentPage: Int,
    pageCount: Int,
    isCurrentPageBookmarked: Boolean,
    bookmarks: List<BookAnnotation>,
    tempBookmarks: List<PdfTempBookmarkItem>,
    onToggleCurrentBookmark: () -> Unit,
    onJumpToPage: (Int) -> Unit,
    onDeleteBookmark: (Long) -> Unit,
    onAddCurrentTempBookmark: () -> Unit,
    onDeleteTempBookmark: (Long) -> Unit,
    onClearAllTempBookmarks: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.foreground
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr("북마크 · 임시 북마크", "Bookmarks & Temp Pins"),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.foreground
                )
                Text(
                    text = "p.${currentPage + 1} / $pageCount",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.foregroundMuted
                )
            }

            // 1. 영구 북마크 (DB 저장 · SFTP 동기화 지원)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr("북마크 (${bookmarks.size})", "Bookmarks (${bookmarks.size})"),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.foregroundMuted
                )
                RebookChip(
                    label = if (isCurrentPageBookmarked) {
                        tr("현재 페이지 해제", "Remove Here")
                    } else {
                        tr("현재 페이지 북마크", "Bookmark Here")
                    },
                    leadingIcon = if (isCurrentPageBookmarked) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                    selected = isCurrentPageBookmarked,
                    onClick = onToggleCurrentBookmark
                )
            }

            RebookCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (bookmarks.isEmpty()) {
                        Text(
                            text = tr(
                                "저장된 북마크가 없습니다. 현재 페이지를 북마크해두면 앱을 닫아도 계속 유지됩니다.",
                                "No saved bookmarks yet. Bookmarks stay saved even after closing the app."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.foregroundMuted
                        )
                    } else {
                        bookmarks.forEachIndexed { idx, bm ->
                            if (idx > 0) RebookDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onJumpToPage(bm.chapterIndex) }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Bookmark,
                                    contentDescription = null,
                                    tint = if (bm.chapterIndex == currentPage) Color(0xFFD97706) else colors.foreground,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = bm.chapterTitle.ifBlank { "Page ${bm.chapterIndex + 1}" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.foreground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { onDeleteBookmark(bm.id) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = tr("삭제", "Remove"),
                                        tint = colors.foregroundMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. 임시 북마크 (다중 추가 지원)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr("임시 북마크 (${tempBookmarks.size})", "Temporary Bookmarks (${tempBookmarks.size})"),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.foregroundMuted
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RebookChip(
                        label = tr("현재 위치 추가", "Add Here"),
                        leadingIcon = Icons.Outlined.Add,
                        selected = true,
                        onClick = onAddCurrentTempBookmark
                    )
                    if (tempBookmarks.isNotEmpty()) {
                        RebookChip(
                            label = tr("전체 삭제", "Clear All"),
                            onClick = onClearAllTempBookmarks
                        )
                    }
                }
            }

            RebookCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (tempBookmarks.isEmpty()) {
                        Text(
                            text = tr(
                                "추가된 임시 북마크가 없습니다. 여러 페이지를 추가해두고 빠르게 오갈 수 있습니다.",
                                "No temporary bookmarks yet. Add multiple pages to jump back and forth quickly."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.foregroundMuted
                        )
                    } else {
                        tempBookmarks.forEachIndexed { idx, item ->
                            if (idx > 0) RebookDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onJumpToPage(item.pageIndex) }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.PushPin,
                                    contentDescription = null,
                                    tint = Color(0xFFD97706),
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = item.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.foreground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { onDeleteTempBookmark(item.id) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = tr("삭제", "Remove"),
                                        tint = colors.foregroundMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}
