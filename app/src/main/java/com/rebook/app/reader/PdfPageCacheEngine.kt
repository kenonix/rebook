package com.rebook.app.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * High-speed native PDFium (PdfRenderer) multi-worker pre-rendering & LRU cache engine.
 *
 * Speed optimizations:
 * 1) Local seekable file backing (eliminates slow SAF IPC & guarantees random-access I/O)
 * 2) Pool of 3 independent native PdfRenderer workers for true parallel multi-core rendering
 * 3) RGB_565 bitmaps (50% memory footprint, faster GPU upload) cached directly as Compose ImageBitmap
 * 4) 2-pass rendering on cache miss (fast 540px preview -> crisp 1440px full-res)
 * 5) Aggressive priority prefetch window (N+1..N+6, N-1..N-2) for 0ms instant page flips
 */
class PdfPageCacheEngine(
    private val context: Context,
    private val sourceUri: Uri,
    private val workerCount: Int = 6
) {
    private data class Worker(
        val pfd: ParcelFileDescriptor,
        val renderer: PdfRenderer,
        val mutex: Mutex = Mutex()
    )

    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workers = mutableListOf<Worker>()
    private var localFile: File? = null
    private var prefetchJob: Job? = null

    @Volatile
    var pageCount: Int = 0
        private set

    // ~64 MB in-memory LRU cache of ready-to-draw ImageBitmaps (supports fast 2-page spreads)
    private val fullCache = object : LruCache<Int, Pair<ImageBitmap, Float>>(64 * 1024) {
        override fun sizeOf(key: Int, value: Pair<ImageBitmap, Float>): Int {
            // RGB_565 = 2 bytes per pixel
            return ((value.first.width * value.first.height * 2) / 1024).coerceAtLeast(1)
        }
    }

    private val fastCache = object : LruCache<Int, Pair<ImageBitmap, Float>>(12 * 1024) {
        override fun sizeOf(key: Int, value: Pair<ImageBitmap, Float>): Int {
            return ((value.first.width * value.first.height * 2) / 1024).coerceAtLeast(1)
        }
    }

    private fun cacheKey(pageIndex: Int, autoCropMargins: Boolean): Int =
        if (autoCropMargins) pageIndex + 1_000_000 else pageIndex

    suspend fun open(): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val file = ensureLocalCachedFile()
            localFile = file

            repeat(workerCount) {
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(pfd)
                workers.add(Worker(pfd, renderer))
            }
            pageCount = workers.firstOrNull()?.renderer?.pageCount ?: 0
            if (pageCount <= 0) error("PDF contains 0 pages.")
            pageCount
        }
    }

    /** Zero-latency synchronous cache lookup for instant 0ms page flips. */
    fun getCachedFull(pageIndex: Int, autoCropMargins: Boolean = false): Pair<ImageBitmap, Float>? =
        fullCache.get(cacheKey(pageIndex, autoCropMargins))

    fun getCachedAny(pageIndex: Int, autoCropMargins: Boolean = false): Pair<ImageBitmap, Float>? {
        val k = cacheKey(pageIndex, autoCropMargins)
        return fullCache.get(k) ?: fastCache.get(k)
    }

    suspend fun renderFastPreview(
        pageIndex: Int,
        autoCropMargins: Boolean = false
    ): Pair<ImageBitmap, Float>? {
        if (pageIndex !in 0 until pageCount) return null
        val k = cacheKey(pageIndex, autoCropMargins)
        fullCache.get(k)?.let { return it }
        fastCache.get(k)?.let { return it }
        return renderInternal(pageIndex, targetWidthPx = 480, autoCropMargins = autoCropMargins)?.also {
            fastCache.put(k, it)
        }
    }

    suspend fun renderFull(
        pageIndex: Int,
        targetWidthPx: Int = 1440,
        autoCropMargins: Boolean = false
    ): Pair<ImageBitmap, Float>? {
        if (pageIndex !in 0 until pageCount) return null
        val k = cacheKey(pageIndex, autoCropMargins)
        fullCache.get(k)?.let { return it }
        return renderInternal(pageIndex, targetWidthPx = targetWidthPx, autoCropMargins = autoCropMargins)?.also {
            fullCache.put(k, it)
        }
    }

    /**
     * Aggressively pre-renders upcoming & previous pages across all native workers in parallel.
     * In 2-page spread mode, uses 960px per half-screen page (~2.25x faster per page).
     */
    fun prefetchAround(
        currentPage: Int,
        isTwoPageSpread: Boolean,
        autoCropMargins: Boolean = false
    ) {
        if (workers.isEmpty() || pageCount <= 0) return
        prefetchJob?.cancel()

        val targetW = if (isTwoPageSpread) 960 else 1440
        val priorityOffsets = if (isTwoPageSpread) {
            listOf(0, 1, 2, 3, 4, 5, 6, 7, -2, -1)
        } else {
            listOf(0, 1, 2, 3, 4, 5, -1, -2)
        }

        val targets = priorityOffsets
            .map { currentPage + it }
            .filter { it in 0 until pageCount && fullCache.get(cacheKey(it, autoCropMargins)) == null }
            .distinct()

        if (targets.isEmpty()) return

        prefetchJob = engineScope.launch {
            targets.forEach { targetPage ->
                if (!isActive) return@launch
                launch {
                    if (isActive && fullCache.get(cacheKey(targetPage, autoCropMargins)) == null) {
                        renderFull(targetPage, targetWidthPx = targetW, autoCropMargins = autoCropMargins)
                    }
                }
            }
        }
    }

    private suspend fun renderInternal(
        pageIndex: Int,
        targetWidthPx: Int,
        autoCropMargins: Boolean
    ): Pair<ImageBitmap, Float>? {
        if (workers.isEmpty() || pageIndex !in 0 until pageCount) return null
        val worker = workers[pageIndex % workers.size]
        return withContext(Dispatchers.IO) {
            worker.mutex.withLock {
                runCatching {
                    worker.renderer.openPage(pageIndex).use { page ->
                        val pageW = page.width.coerceAtLeast(1)
                        val pageH = page.height.coerceAtLeast(1)
                        val scale = (targetWidthPx.toFloat() / pageW.toFloat()).coerceIn(0.4f, 3.0f)
                        val outW = (pageW * scale).toInt().coerceAtLeast(1)
                        val outH = (pageH * scale).toInt().coerceAtLeast(1)

                        // PdfRenderer requires ARGB_8888 target; copy to RGB_565 immediately to halve RAM & speed GPU upload
                        val argb = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                        Canvas(argb).drawColor(Color.WHITE)
                        page.render(argb, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                        val rgb565 = argb.copy(Bitmap.Config.RGB_565, false)
                        argb.recycle()

                        var finalBmp = rgb565 ?: return@runCatching null
                        if (autoCropMargins && finalBmp.width >= 32 && finalBmp.height >= 32) {
                            val byteCount = finalBmp.byteCount
                            val buf = ByteBuffer.allocate(byteCount)
                            finalBmp.copyPixelsToBuffer(buf)
                            val bounds = runCatching {
                                uniffi.rebook_core.detectPdfContentBounds(
                                    buf.array(),
                                    finalBmp.width.toUInt(),
                                    finalBmp.height.toUInt(),
                                    2u,
                                    242u
                                )
                            }.getOrNull()
                            if (bounds != null) {
                                val left = bounds.left.toInt().coerceIn(0, finalBmp.width - 1)
                                val top = bounds.top.toInt().coerceIn(0, finalBmp.height - 1)
                                val cropW = (bounds.right.toInt() - left + 1).coerceIn(16, finalBmp.width - left)
                                val cropH = (bounds.bottom.toInt() - top + 1).coerceIn(16, finalBmp.height - top)
                                if (cropW < finalBmp.width - 12 || cropH < finalBmp.height - 12) {
                                    val cropped = Bitmap.createBitmap(finalBmp, left, top, cropW, cropH)
                                    finalBmp.recycle()
                                    finalBmp = cropped
                                }
                            }
                        }
                        finalBmp.asImageBitmap() to (finalBmp.width.toFloat() / finalBmp.height.toFloat().coerceAtLeast(1f))
                    }
                }.getOrNull()
            }
        }
    }

    private fun ensureLocalCachedFile(): File {
        val dir = File(context.cacheDir, "pdf_fast_cache").apply { if (!exists()) mkdirs() }
        val hash = MessageDigest.getInstance("SHA-1")
            .digest(sourceUri.toString().toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(24)
        val cached = File(dir, "$hash.pdf")
        if (cached.exists() && cached.length() > 0L) {
            return cached
        }
        val tmp = File(dir, "$hash.tmp")
        context.contentResolver.openInputStream(sourceUri)?.use { input ->
            FileOutputStream(tmp).use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        } ?: error("Cannot read PDF stream from URI.")
        if (tmp.length() == 0L) {
            tmp.delete()
            error("PDF file is empty.")
        }
        tmp.renameTo(cached)
        return cached
    }

    fun close() {
        prefetchJob?.cancel()
        engineScope.cancel()
        workers.forEach { w ->
            runCatching { w.renderer.close() }
            runCatching { w.pfd.close() }
        }
        workers.clear()
        fullCache.evictAll()
        fastCache.evictAll()
    }
}
