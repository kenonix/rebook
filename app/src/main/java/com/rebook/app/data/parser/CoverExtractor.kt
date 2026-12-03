package com.rebook.app.data.parser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Extracts, downsamples, and caches book covers (EPUB embedded cover image or PDF page 1)
 * to internal app storage, with an in-memory LRU cache for smooth library scrolling.
 */
object CoverExtractor {

    private const val MAX_COVER_WIDTH = 360

    private val memoryCache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun clearMemoryCache() {
        memoryCache.evictAll()
    }

    fun getCachedBitmap(path: String): Bitmap? {
        memoryCache.get(path)?.let { return it }
        val file = File(path)
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= MAX_COVER_WIDTH) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = BitmapFactory.decodeFile(path, opts) ?: return null
        memoryCache.put(path, decoded)
        return decoded
    }

    fun saveCoverBytes(context: Context, key: String, rawImageBytes: ByteArray): String? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawImageBytes, 0, rawImageBytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            while (bounds.outWidth / (sampleSize * 2) >= MAX_COVER_WIDTH) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeByteArray(rawImageBytes, 0, rawImageBytes.size, decodeOpts)
                ?: return null

            val cleanBitmap = Bitmap.createBitmap(decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(cleanBitmap)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(decoded, 0f, 0f, null)
            decoded.recycle()

            val outFile = coverFileForKey(context, key)
            FileOutputStream(outFile).use { fos ->
                cleanBitmap.compress(Bitmap.CompressFormat.JPEG, 86, fos)
            }
            memoryCache.put(outFile.absolutePath, cleanBitmap)
            outFile.absolutePath
        }.getOrNull()
    }

    fun extractPdfCoverAndPageCount(context: Context, uri: Uri): Pair<String?, Int> {
        return runCatching {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null to 1
            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    val pageCount = renderer.pageCount.coerceAtLeast(1)
                    if (renderer.pageCount <= 0) return null to 1

                    renderer.openPage(0).use { page ->
                        val scale = (MAX_COVER_WIDTH.toFloat() / page.width.coerceAtLeast(1)).coerceIn(0.25f, 2f)
                        val width = (page.width * scale).toInt().coerceAtLeast(1)
                        val height = (page.height * scale).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bitmap)
                        canvas.drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                        val outFile = coverFileForKey(context, uri.toString())
                        FileOutputStream(outFile).use { fos ->
                            bitmap.compress(Bitmap.CompressFormat.JPEG, 82, fos)
                        }
                        memoryCache.put(outFile.absolutePath, bitmap)
                        outFile.absolutePath to pageCount
                    }
                }
            }
        }.getOrDefault(null to 1)
    }

    internal fun coverFileForKey(context: Context, key: String): File {
        val dir = File(context.filesDir, "covers").apply { if (!exists()) mkdirs() }
        val digest = MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
        val hex = digest.joinToString("") { "%02x".format(it) }.take(24)
        return File(dir, "$hex.jpg")
    }
}
