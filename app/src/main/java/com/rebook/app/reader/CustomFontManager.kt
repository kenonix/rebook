package com.rebook.app.reader

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.ui.text.font.FontFamily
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

    fun loadFontFamily(filePath: String?): FontFamily? {
        if (filePath.isNullOrBlank()) return null
        familyCache[filePath]?.let { return it }
        val file = File(filePath)
        if (!file.exists()) return null
        return runCatching {
            val typeface = Typeface.createFromFile(file)
            FontFamily(typeface).also { familyCache[filePath] = it }
        }.getOrNull()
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
