package com.rebook.app.reader

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

data class UnpackedEpubData(
    val rootDir: String,
    val chapterPaths: List<String>
)

/**
 * Unpacks an EPUB book into a local cache directory using Rust + Rayon multi-threading
 * (`uniffi.rebook_core.unpackEpubParallel`) so Chromium WebView can render 100% of publisher
 * CSS, `@font-face`, tables, ruby annotations, and SVGs directly from disk with zero latency.
 */
object EpubWebUnpacker {

    private const val SPINE_MANIFEST = ".rebook_spine_v2.txt"

    suspend fun ensureUnpacked(
        context: Context,
        bookId: Long,
        sourceUri: String?
    ): UnpackedEpubData? = withContext(Dispatchers.IO) {
        if (sourceUri.isNullOrBlank()) return@withContext null

        val outDir = File(context.cacheDir, "epub_web_cache/book_$bookId")
        val manifestFile = File(outDir, SPINE_MANIFEST)
        if (manifestFile.exists()) {
            val rawLines = runCatching {
                manifestFile.readLines().map { it.trim() }.filter { it.isNotEmpty() }
            }.getOrDefault(emptyList())
            val allExist = rawLines.isNotEmpty() && rawLines.all { File(it).exists() }
            if (allExist) {
                return@withContext UnpackedEpubData(outDir.absolutePath, rawLines)
            }
            // Cache was partially evicted by OS or corrupted -> clean and re-unpack
            runCatching { manifestFile.delete() }
        }

        var tempEpub: File? = null
        try {
            val epubFile: File = if (!sourceUri.startsWith("content://") && !sourceUri.startsWith("file://")) {
                val direct = File(sourceUri)
                if (!direct.exists()) return@withContext null
                direct
            } else {
                val stagingDir = File(context.filesDir, "epub_staging").apply { mkdirs() }
                val tmp = File.createTempFile("rebook_unpack_${bookId}_", ".epub", stagingDir)
                tempEpub = tmp
                val input = context.contentResolver.openInputStream(Uri.parse(sourceUri)) ?: return@withContext null
                input.use { ins ->
                    FileOutputStream(tmp).use { fos ->
                        ins.copyTo(fos, bufferSize = 64 * 1024)
                    }
                }
                if (tmp.length() == 0L) return@withContext null
                tmp
            }

            outDir.mkdirs()

            // Fast path: Rust + Rayon multi-core parallel ZIP extraction + OPF spine resolution
            val nativeUnpacked = runCatching {
                uniffi.rebook_core.unpackEpubParallel(epubFile.absolutePath, outDir.absolutePath)
            }.getOrNull()

            val chapterPaths = if (nativeUnpacked != null && nativeUnpacked.chapterPaths.isNotEmpty()) {
                nativeUnpacked.chapterPaths
            } else {
                unpackKotlinFallback(epubFile, outDir)
            }

            if (chapterPaths.isEmpty()) return@withContext null

            runCatching {
                manifestFile.writeText(chapterPaths.joinToString("\n"))
            }
            UnpackedEpubData(outDir.absolutePath, chapterPaths)
        } catch (_: Throwable) {
            null
        } finally {
            tempEpub?.delete()
        }
    }

    private fun unpackKotlinFallback(epubFile: File, outDir: File): List<String> {
        val htmlPaths = mutableListOf<String>()
        val canonicalRoot = outDir.canonicalPath
        ZipFile(epubFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val clean = entry.name
                    .replace('\\', '/')
                    .split('/')
                    .filter { it.isNotEmpty() && it != "." }
                    .joinToString("/")
                if (clean.isEmpty() || clean.startsWith("__MACOSX/") || clean.split('/').any { it == ".." }) continue
                val dest = File(outDir, clean)
                if (!dest.canonicalPath.startsWith(canonicalRoot)) continue
                dest.parentFile?.mkdirs()
                zip.getInputStream(entry).use { ins ->
                    FileOutputStream(dest).use { fos ->
                        ins.copyTo(fos, bufferSize = 32 * 1024)
                    }
                }
                val lower = clean.lowercase()
                if ((lower.endsWith(".xhtml") || lower.endsWith(".html") || lower.endsWith(".htm")) &&
                    !lower.contains("toc") && !lower.contains("nav")
                ) {
                    htmlPaths.add(dest.absolutePath)
                }
            }
        }
        htmlPaths.sort()
        return htmlPaths
    }
}
