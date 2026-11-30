package com.rebook.app.data.parser

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.rebook.app.domain.model.BookFormat

data class ScannedBookFile(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
    val format: BookFormat,
    val folderName: String,
    val relativeFolderPath: String
)

/**
 * High-speed SAF directory scanner using DocumentsContract single-cursor projection.
 * Preserves the exact nested folder hierarchy (e.g. "Library/Fiction/SciFi")
 * while avoiding DocumentFile.listFiles() per-file IPC overhead.
 */
object SafFolderScanner {

    private val PROJECTION = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE
    )

    fun scanTree(context: Context, treeUri: Uri): List<ScannedBookFile> {
        val resolver = context.contentResolver
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootName = resolveRootDisplayName(context, treeUri, rootDocId)
        val results = ArrayList<ScannedBookFile>(256)
        val queue = ArrayDeque<Pair<String, String>>()
        queue.add(rootDocId to rootName)

        while (queue.isNotEmpty()) {
            val (parentDocId, parentPath) = queue.removeFirst()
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
                            if (!name.startsWith(".") && name.isNotBlank()) {
                                val nextPath = if (parentPath.isBlank()) name else "$parentPath/$name"
                                queue.add(docId to nextPath)
                            }
                            continue
                        }

                        val format = detectFormat(name, mime) ?: continue
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        results.add(
                            ScannedBookFile(
                                uri = docUri,
                                displayName = name,
                                sizeBytes = size,
                                format = format,
                                folderName = parentPath.substringAfterLast('/').ifBlank { rootName },
                                relativeFolderPath = parentPath
                            )
                        )
                    }
                }
            }
        }
        return results
    }

    private fun resolveRootDisplayName(context: Context, treeUri: Uri, rootDocId: String): String {
        val rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        runCatching {
            context.contentResolver.query(
                rootUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0)?.trim()
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return rootDocId.substringAfterLast(':').substringAfterLast('/').ifBlank { "Library" }
    }

    private fun detectFormat(name: String, mime: String): BookFormat? {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".epub") || mime.contains("epub", ignoreCase = true) -> BookFormat.EPUB
            lower.endsWith(".pdf") || mime.equals("application/pdf", ignoreCase = true) -> BookFormat.PDF
            lower.endsWith(".md") || lower.endsWith(".markdown") || mime.contains("markdown", ignoreCase = true) -> BookFormat.MD
            lower.endsWith(".txt") || mime.equals("text/plain", ignoreCase = true) -> BookFormat.TXT
            else -> null
        }
    }
}
