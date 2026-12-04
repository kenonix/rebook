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

    private fun isSupportedFontName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".ttf") || lower.endsWith(".otf") || lower.endsWith(".ttc")
    }
}
