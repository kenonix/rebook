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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * High-DPI, ultra-responsive PDFium (PdfRenderer) priority-queued rendering & LRU cache engine.
 *
 * Architecture for crisp HD text + instant page flips:
 * 1) Single dedicated high-priority native PDFium thread with PriorityBlockingQueue prevents
 *    PDFium global sLock contention so visible pages always render first.
 * 2) Native ARGB_8888 output (no lossy RGB_565 down-conversion copy) gives razor-sharp glyph
 *    anti-aliasing AND saves the per-page bitmap copy overhead.
 * 3) Screen-adaptive high-DPI rendering (1600-2400px single / 1200-1800px spread, up to 3200px
 *    when zoomed) paired with a ~10ms 640px fast preview and proactive +1..+5 / -1..-2 prefetch.
 */
class PdfPageCacheEngine(
    private val context: Context,
    private val sourceUri: Uri,
    @Suppress("UNUSED_PARAMETER") workerCount: Int = 1
) {
    companion object {
        private const val PRIORITY_FAST_VISIBLE = 0
        private const val PRIORITY_FULL_VISIBLE = 1
        private const val PRIORITY_PREFETCH = 2
    }

    private data class CachedPage(
        val bitmap: ImageBitmap,
        val aspectRatio: Float,
        val renderedWidthPx: Int
    )

    private data class RenderTask(
        val pageIndex: Int,
        val targetWidthPx: Int,
        val autoCropMargins: Boolean,
        val isFastPreview: Boolean,
        val priority: Int,
        val generation: Long,
        val seq: Long,
        val deferred: CompletableDeferred<Pair<ImageBitmap, Float>?>
    ) : Comparable<RenderTask> {
        override fun compareTo(other: RenderTask): Int {
            val pCmp = priority.compareTo(other.priority)
            if (pCmp != 0) return pCmp
            val gCmp = other.generation.compareTo(generation)
            if (gCmp != 0) return gCmp
            return seq.compareTo(other.seq)
        }
    }

    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = PriorityBlockingQueue<RenderTask>()
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Pair<ImageBitmap, Float>?>>()
    private val seqCounter = AtomicLong(0L)
    private val navGeneration = AtomicLong(0L)
    private val closed = AtomicBoolean(false)

    private var pfd: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    private var workerThread: Thread? = null
    private var prefetchJob: Job? = null

    @Volatile
    var pageCount: Int = 0
        private set

    // Adaptive HD LRU cache: 25% of app heap, clamped to 96 MB .. 192 MB (ARGB_8888)
    private val fullCacheMaxKb: Int = run {
        val heapKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        (heapKb / 4).coerceIn(96 * 1024, 192 * 1024)
    }

    private val fullCache = object : LruCache<Int, CachedPage>(fullCacheMaxKb) {
        override fun sizeOf(key: Int, value: CachedPage): Int {
            return ((value.bitmap.width * value.bitmap.height * 4) / 1024).coerceAtLeast(1)
        }
    }

    // 24 MB fast-preview LRU cache
    private val fastCache = object : LruCache<Int, CachedPage>(24 * 1024) {
        override fun sizeOf(key: Int, value: CachedPage): Int {
            return ((value.bitmap.width * value.bitmap.height * 4) / 1024).coerceAtLeast(1)
        }
    }

    private fun cacheKey(pageIndex: Int, autoCropMargins: Boolean): Int =
        if (autoCropMargins) pageIndex + 1_000_000 else pageIndex

    private fun flightKey(pageIndex: Int, isFast: Boolean, autoCropMargins: Boolean, targetWidthPx: Int): String {
        val bucket = if (isFast) 0 else (targetWidthPx / 128)
        return "$pageIndex|$isFast|$autoCropMargins|$bucket"
    }

    suspend fun open(): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val file = ensureLocalCachedFile()
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val pdfRenderer = PdfRenderer(descriptor)
            pfd = descriptor
            renderer = pdfRenderer
            pageCount = pdfRenderer.pageCount
            if (pageCount <= 0) error("PDF contains 0 pages.")

            startWorkerThread()
            pageCount
        }
    }

    private fun startWorkerThread() {
        val t = Thread({
            while (!closed.get()) {
                val task = try {
                    queue.take()
                } catch (_: InterruptedException) {
                    break
                }
                val fk = flightKey(task.pageIndex, task.isFastPreview, task.autoCropMargins, task.targetWidthPx)
                if (closed.get()) {
                    inFlight.remove(fk)
                    task.deferred.complete(null)
                    break
                }
                if (task.priority == PRIORITY_PREFETCH && task.generation < navGeneration.get()) {
                    inFlight.remove(fk)
                    task.deferred.complete(null)
                    continue
                }
                if (task.deferred.isCancelled) {
                    inFlight.remove(fk)
                    continue
                }

                val k = cacheKey(task.pageIndex, task.autoCropMargins)
                val cached = if (task.isFastPreview) {
                    fullCache.get(k) ?: fastCache.get(k)
                } else {
                    fullCache.get(k)?.takeIf { it.renderedWidthPx >= (task.targetWidthPx * 0.92f).toInt() }
                }
                if (cached != null) {
                    inFlight.remove(fk)
                    task.deferred.complete(cached.bitmap to cached.aspectRatio)
                    continue
                }

                val rendered = renderOnWorkerThread(
                    pageIndex = task.pageIndex,
                    targetWidthPx = task.targetWidthPx,
                    autoCropMargins = task.autoCropMargins
                )
                if (rendered != null) {
                    val entry = CachedPage(rendered.first, rendered.second, task.targetWidthPx)
                    if (task.isFastPreview) {
                        fastCache.put(k, entry)
                    } else {
                        val existing = fullCache.get(k)
                        // Never downgrade an already cached higher-resolution page
                        if (existing == null || entry.renderedWidthPx >= existing.renderedWidthPx) {
                            fullCache.put(k, entry)
                        }
                    }
                }
                inFlight.remove(fk)
                task.deferred.complete(rendered)
            }
        }, "Rebook-PdfRenderWorker").apply {
            priority = Thread.MAX_PRIORITY - 1
            isDaemon = true
            start()
        }
        workerThread = t
    }

    /** Zero-latency synchronous cache lookup for instant 0ms page flips. */
    fun getCachedFull(
        pageIndex: Int,
        autoCropMargins: Boolean = false,
        minWidthPx: Int = 0
    ): Pair<ImageBitmap, Float>? {
        val hit = fullCache.get(cacheKey(pageIndex, autoCropMargins)) ?: return null
        if (minWidthPx > 0 && hit.renderedWidthPx < (minWidthPx * 0.92f).toInt()) return null
        return hit.bitmap to hit.aspectRatio
    }

    fun getCachedAny(pageIndex: Int, autoCropMargins: Boolean = false): Pair<ImageBitmap, Float>? {
        val k = cacheKey(pageIndex, autoCropMargins)
        val hit = fullCache.get(k) ?: fastCache.get(k) ?: return null
        return hit.bitmap to hit.aspectRatio
    }

    suspend fun renderFastPreview(
        pageIndex: Int,
        autoCropMargins: Boolean = false
    ): Pair<ImageBitmap, Float>? {
        if (closed.get() || pageIndex !in 0 until pageCount) return null
        val k = cacheKey(pageIndex, autoCropMargins)
        fullCache.get(k)?.let { return it.bitmap to it.aspectRatio }
        fastCache.get(k)?.let { return it.bitmap to it.aspectRatio }
        return enqueueRender(
            pageIndex = pageIndex,
            targetWidthPx = 640,
            autoCropMargins = autoCropMargins,
            isFastPreview = true,
            priority = PRIORITY_FAST_VISIBLE,
            generation = navGeneration.get()
        )
    }

    suspend fun renderFull(
        pageIndex: Int,
        targetWidthPx: Int = 1800,
        autoCropMargins: Boolean = false
    ): Pair<ImageBitmap, Float>? {
        if (closed.get() || pageIndex !in 0 until pageCount) return null
        val clampedW = targetWidthPx.coerceIn(720, 3200)
        getCachedFull(pageIndex, autoCropMargins, clampedW)?.let { return it }
        return enqueueRender(
            pageIndex = pageIndex,
            targetWidthPx = clampedW,
            autoCropMargins = autoCropMargins,
            isFastPreview = false,
            priority = PRIORITY_FULL_VISIBLE,
            generation = navGeneration.get()
        )
    }

    private suspend fun enqueueRender(
        pageIndex: Int,
        targetWidthPx: Int,
        autoCropMargins: Boolean,
        isFastPreview: Boolean,
        priority: Int,
        generation: Long
    ): Pair<ImageBitmap, Float>? {
        val fk = flightKey(pageIndex, isFastPreview, autoCropMargins, targetWidthPx)
        inFlight[fk]?.let { existing ->
            return existing.await()
        }
        val deferred = CompletableDeferred<Pair<ImageBitmap, Float>?>()
        val prev = inFlight.putIfAbsent(fk, deferred)
        if (prev != null) {
            return prev.await()
        }
        queue.offer(
            RenderTask(
                pageIndex = pageIndex,
                targetWidthPx = targetWidthPx,
                autoCropMargins = autoCropMargins,
                isFastPreview = isFastPreview,
                priority = priority,
                generation = generation,
                seq = seqCounter.incrementAndGet(),
                deferred = deferred
            )
        )
        return deferred.await()
    }

    /**
     * Cancels stale prefetch tasks immediately on navigation and warms neighboring pages at full HD
     * after a brief 90ms settle delay so consecutive page flips hit the HD cache in 0ms.
     */
    fun prefetchAround(
        currentPage: Int,
        isTwoPageSpread: Boolean,
        autoCropMargins: Boolean = false,
        targetWidthPx: Int = if (isTwoPageSpread) 1440 else 1800
    ) {
        if (closed.get() || pageCount <= 0) return
        val gen = navGeneration.incrementAndGet()
        prefetchJob?.cancel()

        queue.removeIf { task ->
            if (task.priority == PRIORITY_PREFETCH) {
                inFlight.remove(flightKey(task.pageIndex, task.isFastPreview, task.autoCropMargins, task.targetWidthPx))
                task.deferred.complete(null)
                true
            } else {
                false
            }
        }

        val clampedW = targetWidthPx.coerceIn(720, 2600)
        val priorityOffsets = if (isTwoPageSpread) {
            listOf(2, 3, 4, 5, -2, -1)
        } else {
            listOf(1, 2, 3, 4, -1, -2)
        }

        val targets = priorityOffsets
            .map { currentPage + it }
            .filter { it in 0 until pageCount && getCachedFull(it, autoCropMargins, clampedW) == null }
            .distinct()

        if (targets.isEmpty()) return

        prefetchJob = engineScope.launch {
            delay(90L)
            for (targetPage in targets) {
                if (!isActive || closed.get() || navGeneration.get() != gen) break
                if (getCachedFull(targetPage, autoCropMargins, clampedW) == null) {
                    enqueueRender(
                        pageIndex = targetPage,
                        targetWidthPx = clampedW,
                        autoCropMargins = autoCropMargins,
                        isFastPreview = false,
                        priority = PRIORITY_PREFETCH,
                        generation = gen
                    )
                }
            }
        }
    }

    private fun renderOnWorkerThread(
        pageIndex: Int,
        targetWidthPx: Int,
        autoCropMargins: Boolean
    ): Pair<ImageBitmap, Float>? {
        val activeRenderer = renderer ?: return null
        if (pageIndex !in 0 until pageCount) return null
        return runCatching {
            activeRenderer.openPage(pageIndex).use { page ->
                val pageW = page.width.coerceAtLeast(1)
                val pageH = page.height.coerceAtLeast(1)
                // Allow up to 5.0x scale and clamp max pixel dimension to 4096 to keep memory safe
                val rawScale = (targetWidthPx.toFloat() / pageW.toFloat()).coerceIn(0.35f, 5.0f)
                val maxDim = maxOf(pageW * rawScale, pageH * rawScale)
                val scale = if (maxDim > 4096f) rawScale * (4096f / maxDim) else rawScale
                val outW = (pageW * scale).toInt().coerceAtLeast(1)
                val outH = (pageH * scale).toInt().coerceAtLeast(1)

                // Keep crisp ARGB_8888 directly (eliminates lossy RGB_565 banding AND copy latency)
                var finalBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                Canvas(finalBmp).drawColor(Color.WHITE)
                page.render(finalBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                if (autoCropMargins && finalBmp.width >= 32 && finalBmp.height >= 32) {
                    val buf = ByteBuffer.allocate(finalBmp.byteCount)
                    finalBmp.copyPixelsToBuffer(buf)
                    val bounds = runCatching {
                        uniffi.rebook_core.detectPdfContentBounds(
                            buf.array(),
                            finalBmp.width.toUInt(),
                            finalBmp.height.toUInt(),
                            4u,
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
                input.copyTo(output, bufferSize = 128 * 1024)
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
        if (!closed.compareAndSet(false, true)) return
        prefetchJob?.cancel()
        engineScope.cancel()
        workerThread?.interrupt()
        workerThread = null
        queue.forEach { it.deferred.complete(null) }
        queue.clear()
        inFlight.values.forEach { it.complete(null) }
        inFlight.clear()
        runCatching { renderer?.close() }
        runCatching { pfd?.close() }
        renderer = null
        pfd = null
        fullCache.evictAll()
        fastCache.evictAll()
    }
}
