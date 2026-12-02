package com.rebook.app.ui.reader

import android.content.res.Configuration
import android.net.Uri
import android.os.SystemClock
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
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.CropPortrait
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rebook.app.domain.model.AnnotationType
import com.rebook.app.domain.model.Book
import com.rebook.app.domain.model.BookAnnotation
import com.rebook.app.domain.model.HighlightTone
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.reader.PdfPageCacheEngine
import com.rebook.app.ui.components.RebookBadge
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.theme.ReaderSurfaceColors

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
@Composable
fun PdfReaderContent(
    book: Book,
    annotations: List<BookAnnotation>,
    surfaceColors: ReaderSurfaceColors,
    warmthAlpha: Float,
    volumeKeyNavigation: Boolean,
    pdfTwoPageInLandscape: Boolean,
    pageTurnDirection: PageTurnDirection,
    onTogglePageTurnDirection: () -> Unit,
    onAddPdfUnderline: (pageIndex: Int, x1: Float, y1: Float, x2: Float, y2: Float, tone: HighlightTone) -> Unit,
    onAddPostIt: (pageIndex: Int, text: String, tone: HighlightTone) -> Unit,
    onUpdateAnnotation: (BookAnnotation) -> Unit,
    onDeleteAnnotation: (Long) -> Unit,
    onPageChanged: (pageIndex: Int, totalPages: Int) -> Unit,
    onBack: () -> Unit,
    registerVolumeKeyHandler: (((Boolean) -> Boolean)?) -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isRtl = pageTurnDirection == PageTurnDirection.RTL

    var showHud by remember { mutableStateOf(false) }
    var invertNight by remember { mutableStateOf(surfaceColors.isDark) }
    var manualTwoPageOverride by remember { mutableStateOf<Boolean?>(null) }
    val isTwoPageSpread = manualTwoPageOverride ?: (isLandscape && pdfTwoPageInLandscape)
    val pageStep = if (isTwoPageSpread) 2 else 1

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var underlinePenMode by remember { mutableStateOf(false) }
    var dragStartNorm by remember { mutableStateOf<Offset?>(null) }
    var dragEndNorm by remember { mutableStateOf<Offset?>(null) }

    var showNewPostItDialog by remember { mutableStateOf(false) }
    var viewingPostIt by remember { mutableStateOf<BookAnnotation?>(null) }
    var editingPdfBlock by remember { mutableStateOf<BookAnnotation?>(null) }

    var pageCount by remember { mutableIntStateOf(book.totalChapters.coerceAtLeast(1)) }
    var currentPage by remember { mutableIntStateOf(book.currentChapterIndex.coerceAtLeast(0)) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var engineReady by remember { mutableStateOf<PdfPageCacheEngine?>(null) }
    var lastTapAt by remember { mutableLongStateOf(0L) }

    val pagePostIts = remember(annotations, currentPage) {
        annotations.filter { it.type == AnnotationType.POST_IT && it.chapterIndex == currentPage }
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
        val engine = PdfPageCacheEngine(context, Uri.parse(uriStr), workerCount = 3)
        engine.open()
            .onSuccess { count ->
                pageCount = count
                currentPage = currentPage.coerceIn(0, (count - 1).coerceAtLeast(0))
                engineReady = engine
                engine.prefetchAround(currentPage, isTwoPageSpread)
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

    fun goNext() {
        val next = currentPage + pageStep
        if (next < pageCount) {
            currentPage = next
            panOffset = Offset.Zero
        } else if (currentPage < pageCount - 1) {
            currentPage = pageCount - 1
            panOffset = Offset.Zero
        }
    }

    fun goPrev() {
        currentPage = (currentPage - pageStep).coerceAtLeast(0)
        panOffset = Offset.Zero
    }

    LaunchedEffect(currentPage, pageCount, isTwoPageSpread, engineReady) {
        if (pageCount > 0) {
            onPageChanged(currentPage, pageCount)
        }
        engineReady?.prefetchAround(currentPage, isTwoPageSpread)
    }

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
                                Modifier
                                    .pointerInput(widthPx, heightPx) {
                                        detectTransformGestures { _, pan, zoom, _ ->
                                            val newScale = (zoomScale * zoom).coerceIn(1f, 3.5f)
                                            zoomScale = newScale
                                            if (newScale > 1.02f) {
                                                val maxPanX = (widthPx * (newScale - 1f)) / 2f
                                                val maxPanY = (heightPx * (newScale - 1f)) / 2f
                                                panOffset = Offset(
                                                    x = (panOffset.x + pan.x).coerceIn(-maxPanX, maxPanX),
                                                    y = (panOffset.y + pan.y).coerceIn(-maxPanY, maxPanY)
                                                )
                                            } else {
                                                panOffset = Offset.Zero
                                            }
                                        }
                                    }
                                    .pointerInput(widthPx, heightPx, pageCount, pageStep, currentPage, isRtl, pageUnderlines) {
                                        detectTapGestures(
                                            onDoubleTap = {
                                                if (zoomScale > 1.05f) {
                                                    zoomScale = 1f
                                                    panOffset = Offset.Zero
                                                } else {
                                                    zoomScale = 2f
                                                }
                                            },
                                            onTap = { offset ->
                                                val now = SystemClock.elapsedRealtime()
                                                if (now - lastTapAt < 180L) return@detectTapGestures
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
                                                when {
                                                    ratio < 0.28f -> if (isRtl) goNext() else goPrev()
                                                    ratio > 0.72f -> if (isRtl) goPrev() else goNext()
                                                    else -> showHud = !showHud
                                                }
                                            }
                                        )
                                    }
                            }
                        )
                        .graphicsLayer(
                            scaleX = zoomScale,
                            scaleY = zoomScale,
                            translationX = panOffset.x,
                            translationY = panOffset.y
                        )
                        .padding(horizontal = if (isTwoPageSpread) 0.dp else 4.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (isTwoPageSpread) {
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
                                val baseColor = Color(ann.tone.hexLight)
                                drawRect(
                                    color = baseColor.copy(alpha = 0.28f),
                                    topLeft = Offset(x1, y1),
                                    size = Size((x2 - x1).coerceAtLeast(2f), (y2 - y1).coerceAtLeast(4f))
                                )
                                drawLine(
                                    color = baseColor.copy(alpha = 0.95f),
                                    start = Offset(x1, y2),
                                    end = Offset(x2, y2),
                                    strokeWidth = 5f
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

        // Floating Post-it sticky note pins on current PDF page
        if (pagePostIts.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = if (showHud) 68.dp else 14.dp, end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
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

        // Minimal bottom telemetry when HUD is hidden
        if (!showHud && engine != null) {
            val pageText = if (isTwoPageSpread && currentPage + 1 < pageCount) {
                "Pages ${currentPage + 1}-${currentPage + 2} / $pageCount"
            } else {
                "Page ${currentPage + 1} / $pageCount"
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

        // Top HUD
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
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back",
                            tint = surfaceColors.ink
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = book.title,
                            color = surfaceColors.ink,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val label = if (isTwoPageSpread && currentPage + 1 < pageCount) {
                            "PDF 2P · ${currentPage + 1}-${currentPage + 2}/$pageCount · ${String.format("%.0f%%", zoomScale * 100)}"
                        } else {
                            "PDF · ${currentPage + 1}/$pageCount · ${String.format("%.0f%%", zoomScale * 100)}"
                        }
                        Text(
                            text = label,
                            color = surfaceColors.mutedInk,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    RebookBadge(
                        text = if (isRtl) "← 좌넘김" else "우넘김 →",
                        textColor = surfaceColors.ink,
                        backgroundColor = surfaceColors.background,
                        borderColor = surfaceColors.chromeBorder,
                        modifier = Modifier
                            .padding(end = 2.dp)
                            .clickable(onClick = onTogglePageTurnDirection)
                    )
                    IconButton(onClick = { underlinePenMode = !underlinePenMode }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Outlined.BorderColor,
                            contentDescription = "Underline block",
                            tint = if (underlinePenMode) Color(0xFFD97706) else surfaceColors.ink,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(onClick = { showNewPostItDialog = true }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Outlined.StickyNote2,
                            contentDescription = "Post-it note",
                            tint = surfaceColors.ink,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(onClick = { manualTwoPageOverride = !isTwoPageSpread }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = if (isTwoPageSpread) Icons.Outlined.AutoStories else Icons.Outlined.CropPortrait,
                            contentDescription = "Toggle 1P / 2P",
                            tint = surfaceColors.ink,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            val next = (zoomScale - 0.35f).coerceAtLeast(1f)
                            zoomScale = next
                            if (next <= 1.02f) panOffset = Offset.Zero
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Outlined.ZoomOut, contentDescription = "Zoom out", tint = surfaceColors.ink, modifier = Modifier.size(19.dp))
                    }
                    IconButton(
                        onClick = { zoomScale = (zoomScale + 0.35f).coerceAtMost(3.5f) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Outlined.ZoomIn, contentDescription = "Zoom in", tint = surfaceColors.ink, modifier = Modifier.size(19.dp))
                    }
                    IconButton(onClick = { invertNight = !invertNight }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.Contrast, contentDescription = "Invert colors", tint = surfaceColors.ink, modifier = Modifier.size(19.dp))
                    }
                }
                RebookDivider()
            }
        }

        // Bottom Page Scrubber HUD
        AnimatedVisibility(
            visible = showHud && pageCount > 1,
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
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Slider(
                        value = currentPage.toFloat(),
                        onValueChange = { target ->
                            currentPage = target.toInt().coerceIn(0, pageCount - 1)
                            panOffset = Offset.Zero
                        },
                        valueRange = 0f..(pageCount - 1).coerceAtLeast(1).toFloat(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "더블탭·핀치 확대 / 드래그 이동",
                            color = surfaceColors.mutedInk,
                            style = MaterialTheme.typography.labelSmall
                        )
                        Text(
                            text = "${currentPage + 1} / $pageCount",
                            color = surfaceColors.mutedInk,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        }

        if (warmthAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFFFF9800).copy(alpha = warmthAlpha))
            )
        }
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
}

@Composable
private fun FastPdfPageView(
    engine: PdfPageCacheEngine,
    pageIndex: Int,
    invertNight: Boolean,
    surfaceColors: ReaderSurfaceColors,
    imageAlignment: Alignment = Alignment.Center,
    roundedCorners: Boolean = true
) {
    var renderedBitmap by remember(engine, pageIndex) {
        mutableStateOf<ImageBitmap?>(engine.getCachedAny(pageIndex)?.first)
    }

    LaunchedEffect(engine, pageIndex) {
        val fullHit = engine.getCachedFull(pageIndex)
        if (fullHit != null) {
            renderedBitmap = fullHit.first
            return@LaunchedEffect
        }
        if (renderedBitmap == null) {
            engine.renderFastPreview(pageIndex)?.let { (fastBmp, _) ->
                renderedBitmap = fastBmp
            }
        }
        engine.renderFull(pageIndex)?.let { (fullBmp, _) ->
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
