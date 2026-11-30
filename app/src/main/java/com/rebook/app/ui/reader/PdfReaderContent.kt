package com.rebook.app.ui.reader

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rebook.app.domain.model.Book
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.theme.ReaderSurfaceColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val INVERT_COLOR_MATRIX = ColorMatrix(
    floatArrayOf(
        -1f, 0f, 0f, 0f, 255f,
        0f, -1f, 0f, 0f, 255f,
        0f, 0f, -1f, 0f, 255f,
        0f, 0f, 0f, 1f, 0f
    )
)

/**
 * Native Android PdfRenderer viewer with:
 * - Screen-zone touch page turning (Left 28% prev, Center 44% HUD, Right 28% next)
 * - Automatic 2-page side-by-side spread in landscape orientation
 * - Pinch-to-zoom, night color invert, warmth filter, volume-key turn, and page scrubber
 */
@Composable
fun PdfReaderContent(
    book: Book,
    surfaceColors: ReaderSurfaceColors,
    warmthAlpha: Float,
    volumeKeyNavigation: Boolean,
    pdfTwoPageInLandscape: Boolean,
    onPageChanged: (pageIndex: Int, totalPages: Int) -> Unit,
    onBack: () -> Unit,
    registerVolumeKeyHandler: (((Boolean) -> Boolean)?) -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    var showHud by remember { mutableStateOf(true) }
    var invertNight by remember { mutableStateOf(surfaceColors.isDark) }
    var manualTwoPageOverride by remember { mutableStateOf<Boolean?>(null) }
    val isTwoPageSpread = manualTwoPageOverride ?: (isLandscape && pdfTwoPageInLandscape)
    val pageStep = if (isTwoPageSpread) 2 else 1

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var pageCount by remember { mutableIntStateOf(book.totalChapters.coerceAtLeast(1)) }
    var currentPage by remember { mutableIntStateOf(book.currentChapterIndex.coerceAtLeast(0)) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val renderMutex = remember { Mutex() }
    var pfdHolder by remember { mutableStateOf<ParcelFileDescriptor?>(null) }
    var rendererHolder by remember { mutableStateOf<PdfRenderer?>(null) }

    DisposableEffect(book.sourceUri) {
        val uriStr = book.sourceUri
        if (uriStr.isNullOrBlank()) {
            errorMessage = "PDF file URI is missing."
        } else {
            runCatching {
                val pfd = context.contentResolver.openFileDescriptor(Uri.parse(uriStr), "r")
                if (pfd != null) {
                    val renderer = PdfRenderer(pfd)
                    pfdHolder = pfd
                    rendererHolder = renderer
                    pageCount = renderer.pageCount.coerceAtLeast(1)
                    currentPage = currentPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
                } else {
                    errorMessage = "Unable to open PDF file."
                }
            }.onFailure { err ->
                errorMessage = "Cannot open PDF: ${err.message ?: "Permission denied"}"
            }
        }
        onDispose {
            runCatching { rendererHolder?.close() }
            runCatching { pfdHolder?.close() }
            rendererHolder = null
            pfdHolder = null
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
        val prev = (currentPage - pageStep).coerceAtLeast(0)
        currentPage = prev
    }

    LaunchedEffect(currentPage, pageCount) {
        if (pageCount > 0) {
            onPageChanged(currentPage, pageCount)
        }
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
        val renderer = rendererHolder

        when {
            errorMessage != null -> {
                Text(
                    text = errorMessage!!,
                    color = surfaceColors.ink,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp)
                )
            }
            renderer == null -> {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = surfaceColors.ink
                )
            }
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(widthPx, pageCount, pageStep, currentPage) {
                            detectTapGestures(
                                onTap = { offset ->
                                    val ratio = if (widthPx > 0f) offset.x / widthPx else 0.5f
                                    when {
                                        ratio < 0.28f -> goPrev()
                                        ratio > 0.72f -> goNext()
                                        else -> showHud = !showHud
                                    }
                                }
                            )
                        }
                        .graphicsLayer(
                            scaleX = zoomScale,
                            scaleY = zoomScale
                        )
                        .padding(horizontal = 6.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (isTwoPageSpread) {
                        val rightPage = currentPage + 1
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                PdfRenderedPage(
                                    renderer = renderer,
                                    renderMutex = renderMutex,
                                    pageIndex = currentPage,
                                    invertNight = invertNight,
                                    surfaceColors = surfaceColors,
                                    fitHeight = true
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (rightPage < pageCount) {
                                    PdfRenderedPage(
                                        renderer = renderer,
                                        renderMutex = renderMutex,
                                        pageIndex = rightPage,
                                        invertNight = invertNight,
                                        surfaceColors = surfaceColors,
                                        fitHeight = true
                                    )
                                }
                            }
                        }
                    } else {
                        PdfRenderedPage(
                            renderer = renderer,
                            renderMutex = renderMutex,
                            pageIndex = currentPage,
                            invertNight = invertNight,
                            surfaceColors = surfaceColors,
                            fitHeight = false
                        )
                    }
                }
            }
        }

        // Minimal bottom telemetry when HUD is hidden
        if (!showHud && renderer != null) {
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

        // Bottom Page Scrubber HUD (pure slider, touch zones handle page turning)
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
                            text = "좌/우 터치로 페이지 넘김",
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
private fun PdfRenderedPage(
    renderer: PdfRenderer,
    renderMutex: Mutex,
    pageIndex: Int,
    invertNight: Boolean,
    surfaceColors: ReaderSurfaceColors,
    fitHeight: Boolean
) {
    val pageState by produceState<Pair<Bitmap, Float>?>(initialValue = null, renderer, pageIndex) {
        value = withContext(Dispatchers.IO) {
            renderMutex.withLock {
                runCatching {
                    renderer.openPage(pageIndex).use { page ->
                        val targetWidth = 1080
                        val scale = (targetWidth.toFloat() / page.width.coerceAtLeast(1)).coerceIn(0.5f, 2.5f)
                        val w = (page.width * scale).toInt().coerceAtLeast(1)
                        val h = (page.height * scale).toInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        Canvas(bmp).drawColor(AndroidColor.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp to (w.toFloat() / h.toFloat())
                    }
                }.getOrNull()
            }
        }
    }

    val rendered = pageState
    if (rendered != null) {
        val (bitmap, aspect) = rendered
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "Page ${pageIndex + 1}",
            contentScale = ContentScale.Fit,
            colorFilter = if (invertNight) ColorFilter.colorMatrix(INVERT_COLOR_MATRIX) else null,
            modifier = (if (fitHeight) Modifier.fillMaxHeight() else Modifier.fillMaxWidth())
                .aspectRatio(aspect, matchHeightConstraintsFirst = fitHeight)
                .clip(RoundedCornerShape(4.dp))
        )
    } else {
        Box(
            modifier = (if (fitHeight) Modifier.fillMaxHeight() else Modifier.fillMaxWidth())
                .aspectRatio(0.71f, matchHeightConstraintsFirst = fitHeight)
                .clip(RoundedCornerShape(4.dp))
                .background(surfaceColors.chromeSurface),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Page ${pageIndex + 1}",
                color = surfaceColors.mutedInk,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}
