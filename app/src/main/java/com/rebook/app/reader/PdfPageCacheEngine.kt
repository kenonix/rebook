package com.rebook.app.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
        private const val PRIORITY_L2_PREFETCH = 3
        private const val L2_MAX_BYTES = 120L * 1024L * 1024L
        private const val L2_JPEG_QUALITY = 92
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
        val cropStrength: Int,
        val isFastPreview: Boolean,
        val l2Only: Boolean,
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
    private val diskWritesSincePrune = AtomicLong(0L)

    @Volatile
    private var diskCacheEnabled: Boolean = true

    @Volatile
    private var lastPrefetchPage: Int = -1

    private val bookHash: String by lazy {
        MessageDigest.getInstance("SHA-1")
            .digest(sourceUri.toString().toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(24)
    }

    private val l2CacheDir: File by lazy {
        File(context.cacheDir, "pdf_page_l2/$bookHash").apply { if (!exists()) mkdirs() }
    }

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

    private fun cropMode(autoCropMargins: Boolean, cropStrength: Int): Int =
        if (!autoCropMargins) 0 else cropStrength.coerceIn(20, 120)

    private fun cacheKey(pageIndex: Int, autoCropMargins: Boolean, cropStrength: Int = 100): Int =
        pageIndex + cropMode(autoCropMargins, cropStrength) * 1_000_000

    private fun flightKey(
        pageIndex: Int,
        isFast: Boolean,
        l2Only: Boolean,
        autoCropMargins: Boolean,
        cropStrength: Int,
        targetWidthPx: Int
    ): String {
        val bucket = if (isFast) 0 else (targetWidthPx / 128)
        val cm = cropMode(autoCropMargins, cropStrength)
        return "$pageIndex|$isFast|$l2Only|$cm|$bucket"
    }

    private fun l2FileFor(
        pageIndex: Int,
        targetWidthPx: Int,
        autoCropMargins: Boolean,
        cropStrength: Int = 100
    ): File {
        val bucket = (targetWidthPx / 128).coerceAtLeast(1)
        val cm = cropMode(autoCropMargins, cropStrength)
        return File(l2CacheDir, "p_${pageIndex}_w${bucket}_c${cm}.jpg")
    }

    private fun loadFromDiskCache(
        pageIndex: Int,
        targetWidthPx: Int,
        autoCropMargins: Boolean,
        cropStrength: Int = 100
    ): Pair<ImageBitmap, Float>? {
        if (!diskCacheEnabled) return null
        val file = l2FileFor(pageIndex, targetWidthPx, autoCropMargins, cropStrength)
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            file.setLastModified(System.currentTimeMillis())
            val img = bmp.asImageBitmap()
            runCatching { img.prepareToDraw() }
            img to (bmp.width.toFloat() / bmp.height.toFloat().coerceAtLeast(1f))
        }.getOrNull()
    }

    private fun saveBitmapToDiskCache(file: File, bmp: Bitmap) {
        runCatching {
            if (!l2CacheDir.exists()) l2CacheDir.mkdirs()
            val tmp = File(l2CacheDir, "${file.name}.tmp")
            FileOutputStream(tmp).use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, L2_JPEG_QUALITY, out)
            }
            if (tmp.length() > 0L) {
                tmp.renameTo(file)
            } else {
                tmp.delete()
            }
            if (diskWritesSincePrune.incrementAndGet() % 12L == 0L) {
                pruneDiskCacheIfNeeded()
            }
        }
    }

    private fun pruneDiskCacheIfNeeded() {
        runCatching {
            val root = File(context.cacheDir, "pdf_page_l2")
            if (!root.exists()) return
            val allFiles = root.walkTopDown().filter { it.isFile && it.name.endsWith(".jpg") }.toList()
            var totalBytes = allFiles.sumOf { it.length() }
            if (totalBytes <= L2_MAX_BYTES) return
            val sorted = allFiles.sortedBy { it.lastModified() }
            for (f in sorted) {
                if (totalBytes <= (L2_MAX_BYTES * 8L) / 10L) break
                val len = f.length()
                if (f.delete()) {
                    totalBytes -= len
                }
            }
        }
    }

    fun hasDiskCache(
        pageIndex: Int,
        autoCropMargins: Boolean = false,
        targetWidthPx: Int = 1800,
        cropStrength: Int = 100
    ): Boolean {
        if (!diskCacheEnabled) return false
        val clampedW = targetWidthPx.coerceIn(720, 3200)
        val file = l2FileFor(pageIndex, clampedW, autoCropMargins, cropStrength)
        return file.exists() && file.length() > 0L
    }

    fun clearDiskCache() {
        engineScope.launch(Dispatchers.IO) {
            runCatching {
                File(context.cacheDir, "pdf_page_l2").deleteRecursively()
            }
        }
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
                val fk = flightKey(task.pageIndex, task.isFastPreview, task.l2Only, task.autoCropMargins, task.cropStrength, task.targetWidthPx)
                if (closed.get()) {
                    inFlight.remove(fk)
                    task.deferred.complete(null)
                    break
                }
                if (task.priority >= PRIORITY_PREFETCH && task.generation < navGeneration.get()) {
                    inFlight.remove(fk)
                    task.deferred.complete(null)
                    continue
                }
                if (task.deferred.isCancelled) {
                    inFlight.remove(fk)
                    continue
                }

                // L2-only background disk warmup: render straight to disk and recycle without evicting L1 RAM
                if (task.l2Only) {
                    if (diskCacheEnabled) {
                        val l2File = l2FileFor(task.pageIndex, task.targetWidthPx, task.autoCropMargins, task.cropStrength)
                        if (!l2File.exists() || l2File.length() == 0L) {
                            val bmp = renderRawBitmapOnWorkerThread(
                                pageIndex = task.pageIndex,
                                targetWidthPx = task.targetWidthPx,
                                autoCropMargins = task.autoCropMargins,
                                cropStrength = task.cropStrength
                            )
                            if (bmp != null) {
                                saveBitmapToDiskCache(l2File, bmp)
                                bmp.recycle()
                            }
                        }
                    }
                    inFlight.remove(fk)
                    task.deferred.complete(null)
                    continue
                }

                val k = cacheKey(task.pageIndex, task.autoCropMargins, task.cropStrength)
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

                // Check L2 disk cache before invoking PDFium rasterization
                if (!task.isFastPreview && diskCacheEnabled) {
                    val diskHit = loadFromDiskCache(task.pageIndex, task.targetWidthPx, task.autoCropMargins, task.cropStrength)
                    if (diskHit != null) {
                        val entry = CachedPage(diskHit.first, diskHit.second, task.targetWidthPx)
                        val existing = fullCache.get(k)
                        if (existing == null || entry.renderedWidthPx >= existing.renderedWidthPx) {
                            fullCache.put(k, entry)
                        }
                        inFlight.remove(fk)
                        task.deferred.complete(diskHit)
                        continue
                    }
                }

                val rawBmp = renderRawBitmapOnWorkerThread(
                    pageIndex = task.pageIndex,
                    targetWidthPx = task.targetWidthPx,
                    autoCropMargins = task.autoCropMargins,
                    cropStrength = task.cropStrength
                )
                val rendered = rawBmp?.let { bmp ->
                    val img = bmp.asImageBitmap()
                    runCatching { img.prepareToDraw() }
                    img to (bmp.width.toFloat() / bmp.height.toFloat().coerceAtLeast(1f))
                }
                if (rendered != null && rawBmp != null) {
                    val entry = CachedPage(rendered.first, rendered.second, task.targetWidthPx)
                    if (task.isFastPreview) {
                        fastCache.put(k, entry)
                    } else {
                        val existing = fullCache.get(k)
                        // Never downgrade an already cached higher-resolution page
                        if (existing == null || entry.renderedWidthPx >= existing.renderedWidthPx) {
                            fullCache.put(k, entry)
                        }
                        if (diskCacheEnabled) {
                            val l2File = l2FileFor(task.pageIndex, task.targetWidthPx, task.autoCropMargins, task.cropStrength)
                            if (!l2File.exists() || l2File.length() == 0L) {
                                engineScope.launch(Dispatchers.IO) {
                                    saveBitmapToDiskCache(l2File, rawBmp)
                                }
                            }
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
        minWidthPx: Int = 0,
        cropStrength: Int = 100
    ): Pair<ImageBitmap, Float>? {
        val hit = fullCache.get(cacheKey(pageIndex, autoCropMargins, cropStrength)) ?: return null
        if (minWidthPx > 0 && hit.renderedWidthPx < (minWidthPx * 0.92f).toInt()) return null
        return hit.bitmap to hit.aspectRatio
    }

    fun getCachedAny(
        pageIndex: Int,
        autoCropMargins: Boolean = false,
        cropStrength: Int = 100
    ): Pair<ImageBitmap, Float>? {
        val k = cacheKey(pageIndex, autoCropMargins, cropStrength)
        val hit = fullCache.get(k) ?: fastCache.get(k) ?: return null
        return hit.bitmap to hit.aspectRatio
    }

    suspend fun renderFastPreview(
        pageIndex: Int,
        autoCropMargins: Boolean = false,
        cropStrength: Int = 100
    ): Pair<ImageBitmap, Float>? {
        if (closed.get() || pageIndex !in 0 until pageCount) return null
        val k = cacheKey(pageIndex, autoCropMargins, cropStrength)
        fullCache.get(k)?.let { return it.bitmap to it.aspectRatio }
        fastCache.get(k)?.let { return it.bitmap to it.aspectRatio }
        return enqueueRender(
            pageIndex = pageIndex,
            targetWidthPx = 640,
            autoCropMargins = autoCropMargins,
            cropStrength = cropStrength,
            isFastPreview = true,
            l2Only = false,
            priority = PRIORITY_FAST_VISIBLE,
            generation = navGeneration.get()
        )
    }

    suspend fun renderFull(
        pageIndex: Int,
        targetWidthPx: Int = 1800,
        autoCropMargins: Boolean = false,
        cropStrength: Int = 100
    ): Pair<ImageBitmap, Float>? {
        if (closed.get() || pageIndex !in 0 until pageCount) return null
        val clampedW = targetWidthPx.coerceIn(720, 3200)
        getCachedFull(pageIndex, autoCropMargins, clampedW, cropStrength)?.let { return it }
        return enqueueRender(
            pageIndex = pageIndex,
            targetWidthPx = clampedW,
            autoCropMargins = autoCropMargins,
            cropStrength = cropStrength,
            isFastPreview = false,
            l2Only = false,
            priority = PRIORITY_FULL_VISIBLE,
            generation = navGeneration.get()
        )
    }

    private suspend fun enqueueRender(
        pageIndex: Int,
        targetWidthPx: Int,
        autoCropMargins: Boolean,
        cropStrength: Int,
        isFastPreview: Boolean,
        l2Only: Boolean,
        priority: Int,
        generation: Long
    ): Pair<ImageBitmap, Float>? {
        val fk = flightKey(pageIndex, isFastPreview, l2Only, autoCropMargins, cropStrength, targetWidthPx)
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
                cropStrength = cropStrength,
                isFastPreview = isFastPreview,
                l2Only = l2Only,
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
     * using 2-tier caching (L1 RAM + L2 Disk) with automatic reading-direction detection.
     */
    fun prefetchAround(
        currentPage: Int,
        isTwoPageSpread: Boolean,
        autoCropMargins: Boolean = false,
        targetWidthPx: Int = if (isTwoPageSpread) 1440 else 1800,
        prefetchCount: Int = 6,
        enableDiskCache: Boolean = true,
        cropStrength: Int = 100
    ) {
        if (closed.get() || pageCount <= 0) return
        diskCacheEnabled = enableDiskCache
        val movingBackward = lastPrefetchPage >= 0 && currentPage < lastPrefetchPage
        lastPrefetchPage = currentPage

        val gen = navGeneration.incrementAndGet()
        prefetchJob?.cancel()

        queue.removeIf { task ->
            if (task.priority >= PRIORITY_PREFETCH) {
                inFlight.remove(
                    flightKey(
                        task.pageIndex,
                        task.isFastPreview,
                        task.l2Only,
                        task.autoCropMargins,
                        task.cropStrength,
                        task.targetWidthPx
                    )
                )
                task.deferred.complete(null)
                true
            } else {
                false
            }
        }

        val clampedW = targetWidthPx.coerceIn(720, 2600)
        val clampedPrefetch = prefetchCount.coerceIn(2, 16)
        val spreadBonus = if (isTwoPageSpread) 1 else 0
        val startFwd = if (isTwoPageSpread && currentPage > 0) 2 else 1

        // Compute safe L1 RAM slot budget so far-ahead prefetch pages NEVER evict +1 / -1 from LRU
        val estPageKb = ((clampedW.toLong() * (clampedW * 1.42f).toLong() * 4L) / 1024L).toInt().coerceAtLeast(1024)
        val maxL1Slots = (fullCacheMaxKb / estPageKb).coerceIn(3, 12)
        val currentSlots = if (isTwoPageSpread && currentPage > 0) 2 else 1
        val availableL1 = (maxL1Slots - currentSlots).coerceAtLeast(2)

        val l1AheadCount = ((availableL1 * 2) / 3)
            .coerceAtLeast(if (isTwoPageSpread) 2 else 1)
            .coerceAtMost(clampedPrefetch)
        val l1BehindCount = (availableL1 - l1AheadCount)
            .coerceAtLeast(1)
            .coerceAtMost((clampedPrefetch / 2).coerceAtLeast(1))

        val l1FwdEnd = startFwd + l1AheadCount - 1
        val l1BwdEnd = l1BehindCount + spreadBonus
        val l2AheadEnd = (clampedPrefetch + 4 + spreadBonus).coerceAtMost(20)
        val l2BehindEnd = (l1BwdEnd + 4 + spreadBonus).coerceAtMost(10)

        val l1Offsets = if (!movingBackward) {
            (startFwd..l1FwdEnd).toList() + (1..l1BwdEnd).map { -it }
        } else {
            (1..(l1AheadCount + spreadBonus)).map { -it } + (startFwd..(startFwd + l1BehindCount - 1)).toList()
        }

        val l2Offsets = if (enableDiskCache) {
            if (!movingBackward) {
                ((l1FwdEnd + 1)..l2AheadEnd).toList() + ((l1BwdEnd + 1)..l2BehindEnd).map { -it }
            } else {
                ((l1AheadCount + spreadBonus + 1)..l2AheadEnd).map { -it } +
                    ((startFwd + l1BehindCount)..l2BehindEnd).toList()
            }
        } else {
            emptyList()
        }

        val l1Targets = l1Offsets
            .map { currentPage + it }
            .filter { it in 0 until pageCount && getCachedFull(it, autoCropMargins, clampedW, cropStrength) == null }
            .distinct()

        val l2Targets = l2Offsets
            .map { currentPage + it }
            .filter { page ->
                page in 0 until pageCount &&
                    getCachedFull(page, autoCropMargins, clampedW, cropStrength) == null &&
                    !l2FileFor(page, clampedW, autoCropMargins, cropStrength).let { it.exists() && it.length() > 0L }
            }
            .distinct()

        if (l1Targets.isEmpty() && l2Targets.isEmpty()) return

        prefetchJob = engineScope.launch {
            delay(50L)
            for (targetPage in l1Targets) {
                if (!isActive || closed.get() || navGeneration.get() != gen) break
                if (getCachedFull(targetPage, autoCropMargins, clampedW, cropStrength) == null) {
                    enqueueRender(
                        pageIndex = targetPage,
                        targetWidthPx = clampedW,
                        autoCropMargins = autoCropMargins,
                        cropStrength = cropStrength,
                        isFastPreview = false,
                        l2Only = false,
                        priority = PRIORITY_PREFETCH,
                        generation = gen
                    )
                }
            }
            // Touch immediate neighbor pages so +1 / -1 stay at MRU head of L1 LRU
            val touchOffsets = if (!movingBackward) listOf(-1, startFwd, startFwd + 1, 0) else listOf(startFwd, -1, -2, 0)
            for (off in touchOffsets) {
                val p = currentPage + off
                if (p in 0 until pageCount) {
                    fullCache.get(cacheKey(p, autoCropMargins, cropStrength))
                }
            }
            if (enableDiskCache && l2Targets.isNotEmpty()) {
                delay(100L)
                for (targetPage in l2Targets) {
                    if (!isActive || closed.get() || navGeneration.get() != gen) break
                    val l2File = l2FileFor(targetPage, clampedW, autoCropMargins, cropStrength)
                    if (!l2File.exists() || l2File.length() == 0L) {
                        enqueueRender(
                            pageIndex = targetPage,
                            targetWidthPx = clampedW,
                            autoCropMargins = autoCropMargins,
                            cropStrength = cropStrength,
                            isFastPreview = false,
                            l2Only = true,
                            priority = PRIORITY_L2_PREFETCH,
                            generation = gen
                        )
                    }
                }
            }
        }
    }

    private fun renderRawBitmapOnWorkerThread(
        pageIndex: Int,
        targetWidthPx: Int,
        autoCropMargins: Boolean,
        cropStrength: Int = 100
    ): Bitmap? {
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
                    val strength = cropStrength.coerceIn(20, 120)
                    val whiteThresh = if (strength > 100) 234u else 242u
                    val buf = ByteBuffer.allocate(finalBmp.byteCount)
                    finalBmp.copyPixelsToBuffer(buf)
                    val bounds = runCatching {
                        uniffi.rebook_core.detectPdfContentBounds(
                            buf.array(),
                            finalBmp.width.toUInt(),
                            finalBmp.height.toUInt(),
                            4u,
                            whiteThresh
                        )
                    }.getOrNull()
                    if (bounds != null) {
                        val detLeft = bounds.left.toInt().coerceIn(0, finalBmp.width - 1)
                        val detTop = bounds.top.toInt().coerceIn(0, finalBmp.height - 1)
                        val detRight = bounds.right.toInt().coerceIn(detLeft, finalBmp.width - 1)
                        val detBottom = bounds.bottom.toInt().coerceIn(detTop, finalBmp.height - 1)

                        val left: Int
                        val top: Int
                        val right: Int
                        val bottom: Int
                        if (strength <= 100) {
                            val factor = strength / 100f
                            val rightMargin = (finalBmp.width - 1) - detRight
                            val bottomMargin = (finalBmp.height - 1) - detBottom
                            left = (detLeft * factor).toInt().coerceIn(0, finalBmp.width - 17)
                            top = (detTop * factor).toInt().coerceIn(0, finalBmp.height - 17)
                            right = ((finalBmp.width - 1) - (rightMargin * factor).toInt()).coerceIn(left + 16, finalBmp.width - 1)
                            bottom = ((finalBmp.height - 1) - (bottomMargin * factor).toInt()).coerceIn(top + 16, finalBmp.height - 1)
                        } else {
                            // >100% trims into the default ~2.2% Rust safety padding for ultra-tight margins
                            val extraRatio = ((strength - 100) / 20f).coerceIn(0f, 1f)
                            val extraX = (finalBmp.width * 0.022f * extraRatio).toInt()
                            val extraY = (finalBmp.height * 0.022f * extraRatio).toInt()
                            left = (detLeft + extraX).coerceIn(0, finalBmp.width - 17)
                            top = (detTop + extraY).coerceIn(0, finalBmp.height - 17)
                            right = (detRight - extraX).coerceIn(left + 16, finalBmp.width - 1)
                            bottom = (detBottom - extraY).coerceIn(top + 16, finalBmp.height - 1)
                        }
                        val cropW = (right - left + 1).coerceIn(16, finalBmp.width - left)
                        val cropH = (bottom - top + 1).coerceIn(16, finalBmp.height - top)
                        if (cropW < finalBmp.width - 12 || cropH < finalBmp.height - 12) {
                            val cropped = Bitmap.createBitmap(finalBmp, left, top, cropW, cropH)
                            finalBmp.recycle()
                            finalBmp = cropped
                        }
                    }
                }
                finalBmp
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
