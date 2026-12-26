package com.rebook.app.reader

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.compose.ui.text.font.FontFamily
import com.rebook.app.domain.model.ReaderFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

data class CustomFontItem(
    val displayName: String,
    val filePath: String,
    val formatLabel: String // "TTF", "OTF", "TTC"
)

/**
 * Manages externally imported TrueType (.ttf/.ttc) and OpenType (.otf) font folders.
 * Copies fonts into internal storage for zero-latency native Typeface loading and caches Compose FontFamily instances.
 */
object CustomFontManager {

    private val PROJECTION = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE
    )

    private val familyCache = ConcurrentHashMap<String, FontFamily>()
    private val typefaceCache = ConcurrentHashMap<String, Typeface>()

    private fun fontsDir(context: Context): File =
        File(context.filesDir, "custom_fonts").apply { if (!exists()) mkdirs() }

    fun listInstalledFonts(context: Context): List<CustomFontItem> {
        val dir = fontsDir(context)
        val files = dir.listFiles() ?: return emptyList()
        return files
            .filter { it.isFile && isSupportedFontName(it.name) }
            .sortedBy { it.name.lowercase() }
            .map { file ->
                val ext = file.extension.uppercase().ifBlank { "FONT" }
                CustomFontItem(
                    displayName = file.nameWithoutExtension,
                    filePath = file.absolutePath,
                    formatLabel = ext
                )
            }
    }

    fun resolveInstalledFontByFileName(context: Context, fileName: String?): String? {
        val clean = fileName?.trim()?.substringAfterLast('/')?.ifBlank { null } ?: return null
        val dir = fontsDir(context)
        val direct = File(dir, clean)
        if (direct.isFile && direct.length() > 0L) return direct.absolutePath
        val match = dir.listFiles()?.firstOrNull {
            it.isFile && it.name.equals(clean, ignoreCase = true) && it.length() > 0L
        }
        return match?.absolutePath
    }

    fun loadFontFamily(filePath: String?, bold: Boolean = false, italic: Boolean = false): FontFamily? {
        if (filePath.isNullOrBlank()) return null
        val key = "$filePath|$bold|$italic"
        familyCache[key]?.let { return it }
        val file = File(filePath)
        if (!file.exists()) return null
        return runCatching {
            val base = typefaceCache.getOrPut(filePath) { Typeface.createFromFile(file) }
            val styled = applyStyleToTypeface(base, bold, italic)
            FontFamily(styled).also { familyCache[key] = it }
        }.getOrNull()
    }

    /**
     * Resolves an Android [Typeface] for both built-in and custom fonts with guaranteed
     * Bold/Italic synthesis (even for single-weight Korean/CJK TTF/OTF fonts).
     */
    fun resolveAndroidTypeface(
        builtIn: ReaderFontFamily,
        customFontPath: String?,
        bold: Boolean,
        italic: Boolean
    ): Typeface {
        val key = "${customFontPath ?: "builtin_${builtIn.name}"}|$bold|$italic"
        typefaceCache[key]?.let { return it }
        val base = if (!customFontPath.isNullOrBlank()) {
            val file = File(customFontPath)
            if (file.exists()) {
                runCatching { typefaceCache.getOrPut(customFontPath) { Typeface.createFromFile(file) } }.getOrNull()
            } else null
        } else null
        val resolvedBase = base ?: when (builtIn) {
            ReaderFontFamily.BOOK_ORIGINAL -> Typeface.SERIF
            ReaderFontFamily.SANS -> Typeface.SANS_SERIF
            ReaderFontFamily.SERIF -> Typeface.SERIF
            ReaderFontFamily.MONO -> Typeface.MONOSPACE
            ReaderFontFamily.CURSIVE -> Typeface.create("cursive", Typeface.NORMAL)
        }
        return applyStyleToTypeface(resolvedBase, bold, italic).also { typefaceCache[key] = it }
    }

    /**
     * Resolves a Compose [FontFamily] that properly honors [bold] and [italic] for both
     * custom TTF/OTF files and built-in Android Korean/Latin font families.
     */
    fun resolveComposeFontFamily(
        builtIn: ReaderFontFamily,
        customFontPath: String?,
        bold: Boolean,
        italic: Boolean
    ): FontFamily {
        loadFontFamily(customFontPath, bold, italic)?.let { return it }
        if (!bold && !italic) {
            return when (builtIn) {
                ReaderFontFamily.BOOK_ORIGINAL -> FontFamily.Serif
                ReaderFontFamily.SANS -> FontFamily.SansSerif
                ReaderFontFamily.SERIF -> FontFamily.Serif
                ReaderFontFamily.MONO -> FontFamily.Monospace
                ReaderFontFamily.CURSIVE -> FontFamily.Cursive
            }
        }
        val key = "builtin_${builtIn.name}|$bold|$italic"
        return familyCache.getOrPut(key) {
            FontFamily(resolveAndroidTypeface(builtIn, null, bold, italic))
        }
    }

    private fun applyStyleToTypeface(base: Typeface, bold: Boolean, italic: Boolean): Typeface {
        if (!bold && !italic) return base
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Weight 800 ensures Minikin triggers faux-bold even on Medium-weight single-file CJK fonts
            Typeface.create(base, if (bold) 800 else 400, italic)
        } else {
            val style = when {
                bold && italic -> Typeface.BOLD_ITALIC
                bold -> Typeface.BOLD
                italic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            Typeface.create(base, style)
        }
    }

    suspend fun importFontFolder(context: Context, treeUri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val queue = ArrayDeque<String>()
            queue.add(rootDocId)

            val targetDir = fontsDir(context)
            var importedCount = 0

            while (queue.isNotEmpty()) {
                val parentDocId = queue.removeFirst()
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)

                runCatching {
                    resolver.query(childrenUri, PROJECTION, null, null, null)?.use { cursor ->
                        val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                        val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                        val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                        val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)

                        while (cursor.moveToNext()) {
                            val docId = if (idCol >= 0) cursor.getString(idCol) else continue
                            val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else continue
                            val mime = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty() else ""
                            val size = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else 0L

                            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                                if (!name.startsWith(".")) queue.add(docId)
                                continue
                            }

                            if (!isSupportedFontName(name)) continue

                            val safeName = name.replace(Regex("[/\\\\:*?\"<>|]"), "_")
                            val destFile = File(targetDir, safeName)
                            if (destFile.exists() && size > 0L && destFile.length() == size) {
                                importedCount++
                                continue
                            }

                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                            resolver.openInputStream(docUri)?.use { input ->
                                FileOutputStream(destFile).use { output ->
                                    input.copyTo(output, bufferSize = 32 * 1024)
                                }
                            }
                            if (destFile.exists() && destFile.length() > 0L) {
                                // Validate typeface before counting
                                val valid = runCatching { Typeface.createFromFile(destFile) }.isSuccess
                                if (valid) {
                                    familyCache.remove(destFile.absolutePath)
                                    importedCount++
                                } else {
                                    destFile.delete()
                                }
                            }
                        }
                    }
                }
            }
            importedCount
        }
    }

    /**
     * Extracts and caches the primary embedded TrueType/OpenType font (.ttf/.otf/.ttc) from an EPUB book.
     * Results (including negative ".none" markers) are cached per bookId so subsequent opens take 0ms.
     */
    suspend fun extractBookEmbeddedFont(
        context: Context,
        bookId: Long,
        sourceUri: String?
    ): String? = withContext(Dispatchers.IO) {
        if (sourceUri.isNullOrBlank()) return@withContext null
        val bookDir = File(context.cacheDir, "epub_embedded_fonts/book_$bookId")
        val noneMarker = File(bookDir, ".none")

        if (bookDir.exists()) {
            val cachedFont = bookDir.listFiles()?.firstOrNull { it.isFile && isSupportedFontName(it.name) && it.length() > 0L }
            if (cachedFont != null) return@withContext cachedFont.absolutePath
            if (noneMarker.exists()) return@withContext null
        }

        runCatching {
            val inputStream = if (sourceUri.startsWith("content://") || sourceUri.startsWith("file://")) {
                context.contentResolver.openInputStream(Uri.parse(sourceUri))
            } else {
                val f = File(sourceUri)
                if (f.exists()) f.inputStream() else null
            } ?: return@runCatching null

            bookDir.mkdirs()
            val candidates = mutableListOf<Pair<Int, File>>()

            inputStream.use { raw ->
                ZipInputStream(raw.buffered(64 * 1024)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val name = entry.name
                        if (!entry.isDirectory && !name.startsWith("__MACOSX") && isSupportedFontName(name)) {
                            val baseName = name.substringAfterLast('/').replace(Regex("[/\\\\:*?\"<>|]"), "_")
                            val tmpFile = File(bookDir, "cand_${candidates.size}_$baseName")
                            var copied = 0L
                            var tooLarge = false
                            FileOutputStream(tmpFile).use { fos ->
                                val buf = ByteArray(32 * 1024)
                                while (true) {
                                    val r = zis.read(buf)
                                    if (r <= 0) break
                                    copied += r
                                    if (copied > 24L * 1024L * 1024L) {
                                        tooLarge = true
                                        break
                                    }
                                    fos.write(buf, 0, r)
                                }
                            }
                            if (!tooLarge && copied > 256L) {
                                val valid = runCatching { Typeface.createFromFile(tmpFile) }.isSuccess
                                if (valid) {
                                    candidates.add(scoreEmbeddedFontName(baseName) to tmpFile)
                                } else {
                                    tmpFile.delete()
                                }
                            } else {
                                tmpFile.delete()
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }

            if (candidates.isEmpty()) {
                runCatching { noneMarker.createNewFile() }
                return@runCatching null
            }

            val winner = candidates.maxBy { it.first }.second
            val cleanName = winner.name.substringAfter('_', winner.name).substringAfter('_', winner.name)
            val finalFile = File(bookDir, cleanName.ifBlank { winner.name })
            candidates.forEach { (_, f) ->
                if (f != winner) f.delete()
            }
            if (winner != finalFile) {
                winner.renameTo(finalFile)
            }
            finalFile.absolutePath
        }.getOrNull()
    }

    private fun scoreEmbeddedFontName(name: String): Int {
        val lower = name.lowercase()
        var score = 0
        if (lower.contains("regular") || lower.contains("body") || lower.contains("text") || lower.contains("normal")) score += 40
        if (lower.contains("medium") || lower.contains("book") || lower.contains("roman")) score += 20
        if (lower.contains("batang") || lower.contains("myeongjo") || lower.contains("nanum") ||
            lower.contains("kopub") || lower.contains("ridi") || lower.contains("maruburi") ||
            lower.contains("gothic") || lower.contains("noto") || lower.contains("serif") || lower.contains("sans")
        ) score += 15
        if (lower.contains("bold") || lower.contains("black") || lower.contains("heavy") || lower.contains("extra")) score -= 25
        if (lower.contains("italic") || lower.contains("oblique")) score -= 25
        if (lower.contains("title") || lower.contains("head") || lower.contains("display") || lower.contains("cover")) score -= 20
        if (lower.contains("symbol") || lower.contains("icon") || lower.contains("emoji") || lower.contains("dingbat")) score -= 60
        if (lower.endsWith(".ttf") || lower.endsWith(".otf")) score += 5
        return score
    }

    private fun isSupportedFontName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".ttf") || lower.endsWith(".otf") || lower.endsWith(".ttc")
    }
}
