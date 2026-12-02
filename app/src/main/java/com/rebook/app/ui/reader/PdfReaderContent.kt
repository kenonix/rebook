package com.rebook.app.ui.reader

import android.content.res.Configuration
import android.net.Uri
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.CropPortrait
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
import com.rebook.app.domain.model.Book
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
 * - Screen-zone touch navigation (Left 28% prev, Center 44% HUD, Right 28% next)
 * - Automatic 2-page side-by-side spread in landscape orientation
 */
@Composable
fun PdfReaderContent(
    book: Book,
    surfaceColors: ReaderSurfaceColors,
    warmthAlpha: Float,
    volumeKeyNavigation: Boolean,
    pdfTwoPageInLandscape: Boolean,
    pageTurnDirection: PageTurnDirection,
    onTogglePageTurnDirection: () -> Unit,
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
    var pageCount by remember { mutableIntStateOf(book.totalChapters.coerceAtLeast(1)) }
    var currentPage by remember { mutableIntStateOf(book.currentChapterIndex.coerceAtLeast(0)) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var engineReady by remember { mutableStateOf<PdfPageCacheEngine?>(null) }
    var lastTapAt by remember { mutableLongStateOf(0L) }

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
        onDispose {
            activeEngine?.close()
        }
    }

    fun goNext() {
        val next = currentPage + pageStep
        if (next < pageCount) {
            currentPage = next
        } else if (currentPage < pageCount - 1) {
            currentPage = pageCount - 1
        }
    }

    fun goPrev() {
        currentPage = (currentPage - pageStep).coerceAtLeast(0)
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
            .pointerInput(Unit) {
                detectTransformGestures { _, _, zoom, _ ->
                    if (zoom != 1f) {
                        zoomScale = (zoomScale * zoom).coerceIn(1f, 3f)
                    }
                }
            }
    ) {
        val widthPx = with(LocalDensity.current) { maxWidth.toPx() }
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
                        .pointerInput(widthPx, pageCount, pageStep, currentPage, isRtl) {
                            detectTapGestures(
                                onTap = { offset ->
                                    val now = SystemClock.elapsedRealtime()
                                    if (now - lastTapAt < 180L) return@detectTapGestures
                                    lastTapAt = now

                                    val ratio = if (widthPx > 0f) offset.x / widthPx else 0.5f
                                    when {
                                        ratio < 0.28f -> if (isRtl) goNext() else goPrev()
                                        ratio > 0.72f -> if (isRtl) goPrev() else goNext()
                                        else -> showHud = !showHud
                                    }
                                }
                            )
                        }
                        .graphicsLayer(
                            scaleX = zoomScale,
                            scaleY = zoomScale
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
                }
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
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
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
                            .padding(end = 4.dp)
                            .clickable(onClick = onTogglePageTurnDirection)
                    )
                    IconButton(onClick = { manualTwoPageOverride = !isTwoPageSpread }) {
                        Icon(
                            imageVector = if (isTwoPageSpread) Icons.Outlined.AutoStories else Icons.Outlined.CropPortrait,
                            contentDescription = "Toggle 1-page / 2-page spread",
                            tint = surfaceColors.ink
                        )
                    }
                    IconButton(onClick = { zoomScale = (zoomScale - 0.25f).coerceAtLeast(1f) }) {
                        Icon(Icons.Outlined.ZoomOut, contentDescription = "Zoom out", tint = surfaceColors.ink)
                    }
                    IconButton(onClick = { zoomScale = (zoomScale + 0.25f).coerceAtMost(3f) }) {
                        Icon(Icons.Outlined.ZoomIn, contentDescription = "Zoom in", tint = surfaceColors.ink)
                    }
                    IconButton(onClick = { invertNight = !invertNight }) {
                        Icon(Icons.Outlined.Contrast, contentDescription = "Invert colors", tint = surfaceColors.ink)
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
                        },
                        valueRange = 0f..(pageCount - 1).coerceAtLeast(1).toFloat(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "좌/우 터치로 페이지 넘김 · 3-워커 프리캐시",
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
    // Synchronous 0ms cache lookup before launching any coroutine!
    var renderedBitmap by remember(engine, pageIndex) {
        mutableStateOf<ImageBitmap?>(engine.getCachedAny(pageIndex)?.first)
    }

    LaunchedEffect(engine, pageIndex) {
        val fullHit = engine.getCachedFull(pageIndex)
        if (fullHit != null) {
            renderedBitmap = fullHit.first
            return@LaunchedEffect
        }
        // Pass 1: Fast preview (~15ms) if not already showing anything
        if (renderedBitmap == null) {
            engine.renderFastPreview(pageIndex)?.let { (fastBmp, _) ->
                renderedBitmap = fastBmp
            }
        }
        // Pass 2: Crisp full-resolution render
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
