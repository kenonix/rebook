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

    fun scanTree(
        context: Context,
        treeUri: Uri,
        includeRootNameInPath: Boolean = false
    ): List<ScannedBookFile> {
        val resolver = context.contentResolver
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootName = resolveRootDisplayName(context, treeUri, rootDocId)
        val results = ArrayList<ScannedBookFile>(256)
        val queue = ArrayDeque<Pair<String, String>>()
        queue.add(rootDocId to (if (includeRootNameInPath) rootName else ""))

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
                                folderName = parentPath.substringAfterLast('/').ifBlank { "Library" },
                                relativeFolderPath = parentPath
                            )
                        )
                    }
                }
            }
        }
        return results
    }

    fun resolveTreeDisplayName(context: Context, treeUri: Uri): String {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrDefault("")
        return if (rootDocId.isNotBlank()) {
            resolveRootDisplayName(context, treeUri, rootDocId)
        } else {
            treeUri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')?.ifBlank { "Library" } ?: "Library"
        }
    }

    /**
     * Resolves the exact relative subfolder path of [docUri] inside [treeUri] (without the tree's root name).
     * Uses Unicode NFC normalization and case-insensitive prefix matching so Korean NFD/NFC or FAT/exFAT
     * casing differences never cause mismatches.
     * Returns `""` for files directly in the tree root, `"A/B"` for files in `<root>/A/B/book.epub`,
     * or `null` if [docUri] is not inside [treeUri].
     */
    fun resolveRelativeFolderInTree(treeUri: Uri, docUri: Uri): String? {
        return runCatching {
            val treeDocId = java.text.Normalizer.normalize(
                DocumentsContract.getTreeDocumentId(treeUri).trimEnd('/'),
                java.text.Normalizer.Form.NFC
            )
            val docId = java.text.Normalizer.normalize(
                DocumentsContract.getDocumentId(docUri),
                java.text.Normalizer.Form.NFC
            )
            val remainder = when {
                treeDocId.endsWith(":") && docId.startsWith(treeDocId, ignoreCase = true) ->
                    docId.substring(treeDocId.length)
                docId.startsWith("$treeDocId/", ignoreCase = true) ->
                    docId.substring(treeDocId.length + 1)
                else -> return@runCatching null
            }.trimStart('/')
            if (remainder.isBlank()) ""
            else if ('/' in remainder) remainder.substringBeforeLast('/').trim('/')
            else ""
        }.getOrNull()
    }

    /**
     * Lists direct child subfolder names inside [treeUri] at [currentRelativePath] ("" = root of Main Folder).
     * Uses single-directory DocumentsContract cursor query so the Library displays ALL physical subfolders
     * 1:1 (including empty folders that don't have books yet).
     */
    fun listDirectSubfolders(
        context: Context,
        treeUri: Uri,
        currentRelativePath: String
    ): List<String> {
        return runCatching {
            val resolver = context.contentResolver
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val cleanRel = currentRelativePath.trim('/')
            var targetDocId = rootDocId

            if (cleanRel.isNotEmpty()) {
                for (segment in cleanRel.split('/').filter { it.isNotBlank() }) {
                    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, targetDocId)
                    var foundDocId: String? = null
                    resolver.query(
                        childrenUri,
                        arrayOf(
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_MIME_TYPE
                        ),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                        val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                        val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                        val targetNorm = java.text.Normalizer.normalize(segment, java.text.Normalizer.Form.NFC)
                        while (cursor.moveToNext()) {
                            val mime = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty() else ""
                            if (mime != DocumentsContract.Document.MIME_TYPE_DIR) continue
                            val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else continue
                            val nameNorm = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFC)
                            if (nameNorm.equals(targetNorm, ignoreCase = true)) {
                                foundDocId = if (idCol >= 0) cursor.getString(idCol) else null
                                break
                            }
                        }
                    }
                    targetDocId = foundDocId ?: return@runCatching emptyList()
                }
            }

            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, targetDocId)
            val dirs = mutableListOf<String>()
            resolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext()) {
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty() else ""
                    if (mime != DocumentsContract.Document.MIME_TYPE_DIR) continue
                    val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty().trim() else continue
                    if (name.isNotBlank() && !name.startsWith(".")) {
                        dirs.add(name)
                    }
                }
            }
            dirs.sortedBy { it.lowercase() }
        }.getOrDefault(emptyList())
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
