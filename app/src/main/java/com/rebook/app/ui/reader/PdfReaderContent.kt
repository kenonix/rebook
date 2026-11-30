package com.rebook.app.ui.reader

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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Contrast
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rebook.app.domain.model.Book
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.theme.ReaderSurfaceColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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

@Composable
fun PdfReaderContent(
    book: Book,
    surfaceColors: ReaderSurfaceColors,
    warmthAlpha: Float,
    volumeKeyNavigation: Boolean,
    onPageChanged: (pageIndex: Int, totalPages: Int) -> Unit,
    onBack: () -> Unit,
    registerVolumeKeyHandler: (((Boolean) -> Boolean)?) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showHud by remember { mutableStateOf(true) }
    var invertNight by remember { mutableStateOf(surfaceColors.isDark) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var pageCount by remember { mutableIntStateOf(book.totalChapters.coerceAtLeast(1)) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val renderMutex = remember { Mutex() }
    var pfdHolder by remember { mutableStateOf<ParcelFileDescriptor?>(null) }
    var rendererHolder by remember { mutableStateOf<PdfRenderer?>(null) }

    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = book.currentChapterIndex.coerceAtLeast(0)
    )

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

    val currentPage by remember {
        derivedStateOf { listState.firstVisibleItemIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0)) }
    }

    LaunchedEffect(currentPage, pageCount) {
        if (pageCount > 0) {
            onPageChanged(currentPage, pageCount)
        }
    }

    DisposableEffect(volumeKeyNavigation, pageCount) {
        if (volumeKeyNavigation) {
            registerVolumeKeyHandler { isVolumeDown ->
                val target = if (isVolumeDown) {
                    (currentPage + 1).coerceAtMost(pageCount - 1)
                } else {
                    (currentPage - 1).coerceAtLeast(0)
                }
                scope.launch { listState.animateScrollToItem(target) }
                true
            }
        } else {
            registerVolumeKeyHandler(null)
        }
        onDispose { registerVolumeKeyHandler(null) }
    }

    Box(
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
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = zoomScale,
                            scaleY = zoomScale
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { showHud = !showHud },
                    contentPadding = PaddingValues(top = 80.dp, bottom = 96.dp, start = 8.dp, end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(count = pageCount, key = { it }) { pageIdx ->
                        PdfPageCard(
                            renderer = renderer,
                            renderMutex = renderMutex,
                            pageIndex = pageIdx,
                            invertNight = invertNight,
                            surfaceColors = surfaceColors
                        )
                    }
                }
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
                        Text(
                            text = "PDF · Page ${currentPage + 1} / $pageCount · ${String.format("%.0f%%", zoomScale * 100)}",
                            color = surfaceColors.mutedInk,
                            style = MaterialTheme.typography.labelSmall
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = {
                            scope.launch { listState.animateScrollToItem((currentPage - 1).coerceAtLeast(0)) }
                        },
                        enabled = currentPage > 0,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(Icons.Outlined.ChevronLeft, contentDescription = "Prev page", tint = surfaceColors.ink)
                    }
                    Slider(
                        value = currentPage.toFloat(),
                        onValueChange = { target ->
                            scope.launch { listState.scrollToItem(target.toInt().coerceIn(0, pageCount - 1)) }
                        },
                        valueRange = 0f..(pageCount - 1).coerceAtLeast(1).toFloat(),
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            scope.launch { listState.animateScrollToItem((currentPage + 1).coerceAtMost(pageCount - 1)) }
                        },
                        enabled = currentPage < pageCount - 1,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(Icons.Outlined.ChevronRight, contentDescription = "Next page", tint = surfaceColors.ink)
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
private fun PdfPageCard(
    renderer: PdfRenderer,
    renderMutex: Mutex,
    pageIndex: Int,
    invertNight: Boolean,
    surfaceColors: ReaderSurfaceColors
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
            contentScale = ContentScale.FillWidth,
            colorFilter = if (invertNight) ColorFilter.colorMatrix(INVERT_COLOR_MATRIX) else null,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspect)
                .clip(RoundedCornerShape(6.dp))
        )
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.71f)
                .clip(RoundedCornerShape(6.dp))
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
