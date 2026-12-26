package com.rebook.app.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.rebook.app.data.local.dao.AnnotationDao
import com.rebook.app.data.local.dao.BookDao
import com.rebook.app.data.local.dao.BookHashBatchItem
import com.rebook.app.data.local.dao.ReadingSessionDao
import com.rebook.app.data.local.entity.AnnotationEntity
import com.rebook.app.data.local.entity.BookEntity
import com.rebook.app.data.local.entity.ChapterEntity
import com.rebook.app.data.local.entity.FolderSettingsEntity
import com.rebook.app.data.local.entity.ReadingSessionEntity
import com.rebook.app.data.local.entity.toDomain
import com.rebook.app.data.local.entity.toEntity
import com.rebook.app.data.parser.BookImportDispatcher
import com.rebook.app.data.parser.SafFolderScanner
import com.rebook.app.data.parser.SampleBooksProvider
import com.rebook.app.data.parser.ScannedBookFile
import com.rebook.app.data.sync.BookFileHashes
import com.rebook.app.data.sync.BookHashEngine
import com.rebook.app.domain.model.AnnotationType
import com.rebook.app.domain.model.Book
import com.rebook.app.domain.model.BookAnnotation
import com.rebook.app.domain.model.Chapter
import com.rebook.app.domain.model.HighlightTone
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.domain.model.ReadingSession
import com.rebook.app.domain.model.SearchHit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class RemovedMissingBookEntry(
    val title: String,
    val fileName: String = "",
    val folderPath: String,
    val format: String,
    val sourceUri: String,
    val fileSizeBytes: Long = 0L,
    val removedAt: Long = System.currentTimeMillis()
)

data class FolderImportProgress(
    val totalDiscovered: Int = 0,
    val processedCount: Int = 0,
    val newlyIndexedCount: Int = 0,
    val skippedDuplicates: Int = 0,
    val relinkedCount: Int = 0,
    val removedMissingCount: Int = 0,
    val removedMissingBooks: List<RemovedMissingBookEntry> = emptyList(),
    val dedupedCount: Int = 0,
    val isScanning: Boolean = false,
    val isFinished: Boolean = false,
    val workers: Int = 6
)

fun buildRemovedMissingReportText(items: List<RemovedMissingBookEntry>): String {
    val sdf = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
    val sb = StringBuilder()
    sb.appendLine("# Rebook 삭제된(원본 없는) 책 목록")
    sb.appendLine("# 생성 시각: ${sdf.format(java.util.Date())}")
    sb.appendLine("# 총 건수: ${items.size}권")
    sb.appendLine("------------------------------------------------------------")
    if (items.isEmpty()) {
        sb.appendLine("삭제된(원본 없는) 책 내역이 없습니다.")
    } else {
        items.forEachIndexed { idx, item ->
            val folder = item.folderPath.ifBlank { "루트" }
            val whenStr = if (item.removedAt > 0L) sdf.format(java.util.Date(item.removedAt)) else "-"
            val sizeKb = if (item.fileSizeBytes > 0L) "${(item.fileSizeBytes / 1024L).coerceAtLeast(1L)} KB" else "-"
            sb.appendLine("${idx + 1}. [${item.format.uppercase(java.util.Locale.US)}] ${item.title}")
            if (item.fileName.isNotBlank()) {
                sb.appendLine("   - 파일명: ${item.fileName}")
            }
            sb.appendLine("   - 폴더: $folder")
            sb.appendLine("   - 크기: $sizeKb | 삭제 시각: $whenStr")
            sb.appendLine("   - 원본 경로: ${item.sourceUri}")
        }
    }
    return sb.toString()
}

class LibraryRepository(
    private val context: Context,
    private val bookDao: BookDao,
    private val annotationDao: AnnotationDao,
    private val sessionDao: ReadingSessionDao
) {
    private val syncImportMutex = Mutex()
    private val removedHistoryFile: java.io.File
        get() = java.io.File(context.filesDir, "removed_missing_history.json")

    suspend fun loadRemovedMissingHistory(): List<RemovedMissingBookEntry> = withContext(Dispatchers.IO) {
        val file = removedHistoryFile
        if (!file.isFile) return@withContext emptyList()
        runCatching {
            val arr = org.json.JSONArray(file.readText(Charsets.UTF_8))
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        RemovedMissingBookEntry(
                            title = obj.optString("title", ""),
                            fileName = obj.optString("fileName", ""),
                            folderPath = obj.optString("folderPath", ""),
                            format = obj.optString("format", ""),
                            sourceUri = obj.optString("sourceUri", ""),
                            fileSizeBytes = obj.optLong("fileSizeBytes", 0L),
                            removedAt = obj.optLong("removedAt", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun appendRemovedMissingHistory(newEntries: List<RemovedMissingBookEntry>): List<RemovedMissingBookEntry> =
        withContext(Dispatchers.IO) {
            if (newEntries.isEmpty()) return@withContext loadRemovedMissingHistory()
            val existing = loadRemovedMissingHistory()
            val combined = (newEntries + existing).take(2000)
            runCatching {
                val arr = org.json.JSONArray()
                for (item in combined) {
                    arr.put(
                        org.json.JSONObject().apply {
                            put("title", item.title)
                            put("fileName", item.fileName)
                            put("folderPath", item.folderPath)
                            put("format", item.format)
                            put("sourceUri", item.sourceUri)
                            put("fileSizeBytes", item.fileSizeBytes)
                            put("removedAt", item.removedAt)
                        }
                    )
                }
                removedHistoryFile.writeText(arr.toString(2), Charsets.UTF_8)
                java.io.File(context.filesDir, "removed_missing_latest.txt")
                    .writeText(buildRemovedMissingReportText(combined), Charsets.UTF_8)
            }
            combined
        }

    suspend fun clearRemovedMissingHistory() = withContext(Dispatchers.IO) {
        runCatching { removedHistoryFile.delete() }
        runCatching { java.io.File(context.filesDir, "removed_missing_latest.txt").delete() }
    }

    private fun normalizeFileNameKey(raw: String): String =
        java.text.Normalizer.normalize(raw.trim(), java.text.Normalizer.Form.NFC).lowercase(java.util.Locale.US)

    private fun canonicalSourceUriKey(sourceUri: String?): String? {
        if (sourceUri.isNullOrBlank()) return null
        return when {
            sourceUri.startsWith("content://") -> {
                val parsed = runCatching { Uri.parse(sourceUri) }.getOrNull() ?: return null
                val docId = runCatching { android.provider.DocumentsContract.getDocumentId(parsed) }.getOrNull()
                if (!docId.isNullOrBlank()) {
                    "doc::${normalizeFileNameKey(docId)}"
                } else {
                    "uri::${normalizeFileNameKey(Uri.decode(sourceUri))}"
                }
            }
            sourceUri.startsWith("file://") -> {
                val path = runCatching { Uri.parse(sourceUri).path }.getOrNull()
                if (!path.isNullOrBlank()) "file::${normalizeFileNameKey(path)}" else null
            }
            else -> "raw::${normalizeFileNameKey(sourceUri)}"
        }
    }

    /**
     * Removes duplicate library rows pointing to the same physical file:
     * 1) Exact same canonical document/file URI (even if folderPath label differed), or
     * 2) Same folderPath + same NFC-normalized filename + format.
     * Books with the same filename in DIFFERENT folders are never merged.
     * Always keeps the entry with the highest reading progress.
     */
    suspend fun deduplicateLibraryBooks(): Int = withContext(Dispatchers.IO) {
        val all = bookDao.getAllBooks()
        if (all.size <= 1) return@withContext 0
        val toDelete = linkedSetOf<Long>()
        val keeperComparator = compareBy<BookEntity>(
            { it.progress },
            { it.lastReadAt },
            { it.folderPath.length },
            { it.fileSizeBytes },
            { -it.id }
        )

        // Pass 1: Deduplicate identical physical files by canonical URI / SAF documentId
        val byUri = all.mapNotNull { b -> canonicalSourceUriKey(b.sourceUri)?.let { it to b } }
            .groupBy({ it.first }, { it.second })
        for ((_, group) in byUri) {
            if (group.size <= 1) continue
            val keeper = group.maxWithOrNull(keeperComparator) ?: continue
            var mergedContentHash = keeper.contentHash
            var mergedQuickHash = keeper.quickHash
            group.forEach { b ->
                if (b.id != keeper.id) {
                    annotationDao.reassignBookId(b.id, keeper.id)
                    sessionDao.reassignBookId(b.id, keeper.id)
                    if (mergedContentHash.isBlank() && b.contentHash.isNotBlank()) mergedContentHash = b.contentHash
                    if (mergedQuickHash.isBlank() && b.quickHash.isNotBlank()) mergedQuickHash = b.quickHash
                    toDelete.add(b.id)
                }
            }
            if ((mergedContentHash != keeper.contentHash || mergedQuickHash != keeper.quickHash) &&
                (mergedContentHash.isNotBlank() || mergedQuickHash.isNotBlank())
            ) {
                bookDao.updateBookHashes(keeper.id, mergedContentHash, mergedQuickHash, keeper.fileSizeBytes)
            }
        }

        // Pass 2: Deduplicate same folder + same filename + same format among remaining rows
        val remaining = all.filter { it.id !in toDelete }
        val byFolderAndName = remaining.groupBy { b ->
            val fname = b.sourceUri?.takeIf { it.isNotBlank() }?.let {
                runCatching { extractDisplayFileName(Uri.parse(it)) }.getOrNull()
            }?.takeIf { it.isNotBlank() }
                ?: "${b.title}.${b.format}"
            val folderKey = normalizeFileNameKey(b.folderPath.trim('/'))
            "$folderKey/${normalizeFileNameKey(fname)}::${b.format.lowercase(java.util.Locale.US)}"
        }
        for ((_, group) in byFolderAndName) {
            if (group.size <= 1) continue
            val keeper = group.maxWithOrNull(keeperComparator) ?: continue
            var mergedContentHash = keeper.contentHash
            var mergedQuickHash = keeper.quickHash
            group.forEach { b ->
                if (b.id != keeper.id) {
                    annotationDao.reassignBookId(b.id, keeper.id)
                    sessionDao.reassignBookId(b.id, keeper.id)
                    if (mergedContentHash.isBlank() && b.contentHash.isNotBlank()) mergedContentHash = b.contentHash
                    if (mergedQuickHash.isBlank() && b.quickHash.isNotBlank()) mergedQuickHash = b.quickHash
                    toDelete.add(b.id)
                }
            }
            if ((mergedContentHash != keeper.contentHash || mergedQuickHash != keeper.quickHash) &&
                (mergedContentHash.isNotBlank() || mergedQuickHash.isNotBlank())
            ) {
                bookDao.updateBookHashes(keeper.id, mergedContentHash, mergedQuickHash, keeper.fileSizeBytes)
            }
        }

        if (toDelete.isNotEmpty()) {
            toDelete.toList().chunked(200).forEach { batch -> bookDao.deleteBooks(batch) }
        }
        toDelete.size
    }

    /**
     * Ensures accessible books in DB have their SHA-256 contentHash and quickHash computed and persisted.
     * Runs in parallel via Rust + Rayon pinned to [workers] threads and writes all updates in a single
     * Room @Transaction batch.
     */
    suspend fun ensureBooksHashed(
        books: List<BookEntity>,
        computeFullHash: Boolean = true,
        workers: Int = 4,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): List<BookEntity> = withContext(Dispatchers.IO) {
        val needsHash = books.filter { b ->
            !b.sourceUri.isNullOrBlank() && (
                (computeFullHash && b.contentHash.isBlank()) ||
                    b.quickHash.isBlank()
                )
        }
        if (needsHash.isEmpty()) return@withContext books

        val batchInput = needsHash.map { it.id to it.sourceUri!! }
        val computed = BookHashEngine.computeBatch(
            context = context,
            items = batchInput,
            computeFullHash = computeFullHash,
            workers = workers,
            onProgress = onProgress
        )
        if (computed.isEmpty()) return@withContext books

        val updatedMap = HashMap<Long, BookEntity>(computed.size)
        val dbBatch = ArrayList<BookHashBatchItem>(computed.size)
        for (b in needsHash) {
            val h = computed[b.id] ?: continue
            val finalContent = h.contentHash.ifBlank { b.contentHash }
            val finalQuick = h.quickHash.ifBlank { b.quickHash }
            val finalSize = if (h.fileSize > 0L) h.fileSize else b.fileSizeBytes
            if (finalContent != b.contentHash || finalQuick != b.quickHash || finalSize != b.fileSizeBytes) {
                dbBatch.add(BookHashBatchItem(b.id, finalContent, finalQuick, finalSize))
                updatedMap[b.id] = b.copy(
                    contentHash = finalContent,
                    quickHash = finalQuick,
                    fileSizeBytes = finalSize
                )
            }
        }
        if (dbBatch.isNotEmpty()) {
            dbBatch.chunked(200).forEach { chunk ->
                bookDao.updateBookHashesBatch(chunk)
            }
        }
        books.map { updatedMap[it.id] ?: it }
    }

    suspend fun updateBookHashes(
        bookId: Long,
        contentHash: String,
        quickHash: String,
        fileSizeBytes: Long
    ) = withContext(Dispatchers.IO) {
        bookDao.updateBookHashes(bookId, contentHash, quickHash, fileSizeBytes)
    }

    suspend fun relinkMovedBook(
        bookId: Long,
        newSourceUri: String,
        newFolderPath: String,
        newCollection: String,
        fileSizeBytes: Long,
        contentHash: String = "",
        quickHash: String = ""
    ) = withContext(Dispatchers.IO) {
        bookDao.relinkMovedBook(
            bookId = bookId,
            sourceUri = newSourceUri,
            folderPath = newFolderPath.trim('/'),
            collection = newCollection.take(24).ifBlank { "Library" },
            fileSizeBytes = fileSizeBytes,
            contentHash = contentHash,
            quickHash = quickHash
        )
    }

    /**
     * Non-destructive move tracker: matches books whose old [BookEntity.sourceUri] no longer exists
     * against newly discovered files by contentHash -> quickHash -> unique legacy (size + filename + format).
     * Relinks matched rows in-place so reading progress, bookmarks, highlights, and notes stay 100% intact.
     *
     * @return Pair(relinkedBookIds, consumedCandidateUris)
     */
    suspend fun relinkMissingBooksAgainstScanned(
        missingBooks: List<BookEntity>,
        candidates: List<ScannedBookFile>,
        workers: Int = 4
    ): Pair<Set<Long>, Set<String>> = withContext(Dispatchers.IO) {
        if (missingBooks.isEmpty() || candidates.isEmpty()) {
            return@withContext emptySet<Long>() to emptySet<String>()
        }

        val missingSizes = missingBooks.mapNotNull { it.fileSizeBytes.takeIf { s -> s > 0L } }.toHashSet()
        val hasUnsizedMissing = missingBooks.any { it.fileSizeBytes <= 0L }
        val filteredCandidates = candidates.filter { c ->
            hasUnsizedMissing || c.sizeBytes <= 0L || c.sizeBytes in missingSizes
        }
        if (filteredCandidates.isEmpty()) {
            return@withContext emptySet<Long>() to emptySet<String>()
        }

        val hasAnyHashedMissing = missingBooks.any { it.contentHash.isNotBlank() || it.quickHash.isNotBlank() }
        val candHashByIdx: Map<Long, BookFileHashes> = if (hasAnyHashedMissing) {
            val needFull = missingBooks.any { it.contentHash.isNotBlank() }
            BookHashEngine.computeBatch(
                context = context,
                items = filteredCandidates.mapIndexed { idx, f -> idx.toLong() to f.uri.toString() },
                computeFullHash = needFull,
                workers = workers
            )
        } else {
            emptyMap()
        }

        val candByContentHash = HashMap<String, MutableList<Pair<ScannedBookFile, BookFileHashes>>>()
        val candByQuickHash = HashMap<String, MutableList<Pair<ScannedBookFile, BookFileHashes>>>()
        filteredCandidates.forEachIndexed { idx, f ->
            val h = candHashByIdx[idx.toLong()] ?: return@forEachIndexed
            if (h.contentHash.isNotBlank()) {
                candByContentHash.getOrPut(h.contentHash) { mutableListOf() }.add(f to h)
            }
            if (h.quickHash.isNotBlank()) {
                candByQuickHash.getOrPut(h.quickHash) { mutableListOf() }.add(f to h)
            }
        }

        val relinkedIds = hashSetOf<Long>()
        val consumedUris = hashSetOf<String>()

        for (book in missingBooks) {
            var matchedFile: ScannedBookFile? = null
            var matchedHashes: BookFileHashes? = null

            // 1) Exact SHA-256 contentHash match
            if (book.contentHash.isNotBlank()) {
                val hit = candByContentHash[book.contentHash]
                    ?.firstOrNull { it.first.uri.toString() !in consumedUris }
                if (hit != null) {
                    matchedFile = hit.first
                    matchedHashes = hit.second
                }
            }

            // 2) Exact quickHash (size + head 64KiB + tail 64KiB) match
            if (matchedFile == null && book.quickHash.isNotBlank()) {
                val hit = candByQuickHash[book.quickHash]
                    ?.firstOrNull { it.first.uri.toString() !in consumedUris }
                if (hit != null) {
                    matchedFile = hit.first
                    matchedHashes = hit.second
                }
            }

            // 3) Legacy pre-v6 fallback (only when DB row had no hash yet):
            //    unique match on exact fileSizeBytes + normalized filename + format
            if (matchedFile == null && book.contentHash.isBlank() && book.quickHash.isBlank() && book.fileSizeBytes > 0L) {
                val oldName = book.sourceUri?.takeIf { it.isNotBlank() }?.let {
                    runCatching { extractDisplayFileName(Uri.parse(it)) }.getOrNull()
                }?.takeIf { it.isNotBlank() }?.let(::normalizeFileNameKey)
                if (!oldName.isNullOrBlank()) {
                    val legacyHits = filteredCandidates.filter { c ->
                        c.uri.toString() !in consumedUris &&
                            c.sizeBytes == book.fileSizeBytes &&
                            c.format.name.equals(book.format, ignoreCase = true) &&
                            normalizeFileNameKey(c.displayName) == oldName
                    }
                    if (legacyHits.size == 1) {
                        matchedFile = legacyHits.first()
                        matchedHashes = BookHashEngine.computeForUri(context, matchedFile.uri.toString(), computeFullHash = true)
                    }
                }
            }

            if (matchedFile != null) {
                val uriStr = matchedFile.uri.toString()
                val hashes = matchedHashes ?: BookHashEngine.computeForUri(context, uriStr, computeFullHash = true)
                relinkMovedBook(
                    bookId = book.id,
                    newSourceUri = uriStr,
                    newFolderPath = matchedFile.relativeFolderPath,
                    newCollection = matchedFile.folderName.ifBlank { "Library" },
                    fileSizeBytes = hashes?.fileSize ?: matchedFile.sizeBytes,
                    contentHash = hashes?.contentHash ?: book.contentHash,
                    quickHash = hashes?.quickHash ?: book.quickHash
                )
                relinkedIds.add(book.id)
                consumedUris.add(uriStr)
            }
        }

        relinkedIds to consumedUris
    }
    val booksFlow: Flow<List<Book>> = bookDao.observeAllBooks().map { list -> list.map { it.toDomain() } }
    val folderSettingsFlow: Flow<Map<String, PageTurnDirection>> =
        bookDao.observeAllFolderSettings().map { list ->
            list.mapNotNull { entity ->
                runCatching { PageTurnDirection.valueOf(entity.pageTurnDirection) }.getOrNull()?.let {
                    entity.folderPath.trim('/') to it
                }
            }.toMap()
        }
    val allAnnotationsFlow: Flow<List<BookAnnotation>> =
        annotationDao.observeAllAnnotations().map { list -> list.map { it.toDomain() } }
    val sessionsFlow: Flow<List<ReadingSession>> =
        sessionDao.observeAllSessions().map { list -> list.map { it.toDomain() } }

    fun observeBook(bookId: Long): Flow<Book?> = bookDao.observeBook(bookId).map { it?.toDomain() }

    fun observeChapters(bookId: Long): Flow<List<Chapter>> =
        bookDao.observeChaptersForBook(bookId).map { list -> list.map { it.toDomain() } }

    fun observeAnnotationsForBook(bookId: Long): Flow<List<BookAnnotation>> =
        annotationDao.observeAnnotationsForBook(bookId).map { list -> list.map { it.toDomain() } }

    suspend fun ensureSeeded() = withContext(Dispatchers.IO) {
        if (bookDao.getBookCount() == 0) {
            val seeds = SampleBooksProvider.createSeedBooks()
            val insertedIds = seeds.map { seed ->
                bookDao.insertBookWithChapters(seed.book, seed.chapters)
            }
            val now = System.currentTimeMillis()
            val day = 86_400_000L
            // Seed a few sample annotations & recent reading sessions so Notes and Stats screens are alive immediately
            if (insertedIds.isNotEmpty()) {
                val firstId = insertedIds.first()
                annotationDao.insertAnnotation(
                    BookAnnotation(
                        bookId = firstId,
                        bookTitle = "고요한 도구의 미학",
                        chapterIndex = 0,
                        chapterTitle = "01. 조용한 인터페이스의 미학",
                        paragraphIndex = 0,
                        type = AnnotationType.HIGHLIGHT,
                        excerpt = "좋은 도구는 사용자가 도구의 존재를 잊게 만든다.",
                        note = "인터페이스 설계의 핵심 원칙",
                        tone = HighlightTone.AMBER,
                        createdAt = now - 3_600_000L
                    ).toEntity()
                )
                sessionDao.insertSession(
                    ReadingSessionEntity(
                        bookId = firstId,
                        bookTitle = "고요한 도구의 미학",
                        startedAt = now - 2 * 3_600_000L,
                        durationSeconds = 1140,
                        pagesTurned = 14
                    )
                )
                sessionDao.insertSession(
                    ReadingSessionEntity(
                        bookId = insertedIds.getOrElse(1) { firstId },
                        bookTitle = "The Craft of Deep Reading",
                        startedAt = now - day,
                        durationSeconds = 1920,
                        pagesTurned = 22
                    )
                )
                sessionDao.insertSession(
                    ReadingSessionEntity(
                        bookId = firstId,
                        bookTitle = "고요한 도구의 미학",
                        startedAt = now - 2 * day,
                        durationSeconds = 1560,
                        pagesTurned = 18
                    )
                )
            }
        }
    }

    suspend fun importBook(uri: Uri): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val uriStr = uri.toString()
            val existingBooks = bookDao.getAllBooks()

            // 1) Exact URI match -> open existing book without creating an Inbox duplicate
            val exactUriMatch = existingBooks
                .filter { it.sourceUri == uriStr }
                .sortedBy { it.folderPath.equals("Inbox", ignoreCase = true) }
                .firstOrNull()
            if (exactUriMatch != null) {
                return@runCatching exactUriMatch.id
            }

            val parsed = BookImportDispatcher.parseFromUri(context, uri)
            val incomingFileName = extractDisplayFileName(uri).lowercase()
            val incomingHashes = BookHashEngine.computeForUri(context, uriStr, computeFullHash = true)

            // 1.5) Content hash match -> if existing book's old URI is missing, relink it instead of duplicating!
            if (incomingHashes != null && incomingHashes.contentHash.isNotBlank()) {
                val hashMatch = existingBooks.firstOrNull { b ->
                    b.contentHash == incomingHashes.contentHash ||
                        (incomingHashes.quickHash.isNotBlank() && b.quickHash == incomingHashes.quickHash)
                }
                if (hashMatch != null) {
                    val oldSrc = hashMatch.sourceUri.orEmpty()
                    if (oldSrc.isBlank() || !checkBookSourceExists(oldSrc)) {
                        relinkMovedBook(
                            bookId = hashMatch.id,
                            newSourceUri = uriStr,
                            newFolderPath = hashMatch.folderPath,
                            newCollection = hashMatch.collection,
                            fileSizeBytes = incomingHashes.fileSize,
                            contentHash = incomingHashes.contentHash,
                            quickHash = incomingHashes.quickHash
                        )
                    } else if (hashMatch.contentHash.isBlank() || hashMatch.quickHash.isBlank()) {
                        bookDao.updateBookHashes(
                            hashMatch.id,
                            incomingHashes.contentHash,
                            incomingHashes.quickHash,
                            incomingHashes.fileSize
                        )
                    }
                    return@runCatching hashMatch.id
                }
            }

            // 2) Same file already in library (same format + same size + same title or filename) -> do NOT duplicate into Inbox
            val sameFileMatch = existingBooks
                .filter { b ->
                    b.format.equals(parsed.format.name, ignoreCase = true) &&
                        parsed.fileSizeBytes > 0L &&
                        b.fileSizeBytes == parsed.fileSizeBytes &&
                        (
                            b.title.trim().equals(parsed.title.trim(), ignoreCase = true) ||
                                (incomingFileName.isNotBlank() && b.sourceUri != null &&
                                    extractDisplayFileName(Uri.parse(b.sourceUri)).equals(incomingFileName, ignoreCase = true))
                            )
                }
                .sortedBy { it.folderPath.equals("Inbox", ignoreCase = true) }
                .firstOrNull()
            if (sameFileMatch != null) {
                val oldSrc = sameFileMatch.sourceUri.orEmpty()
                if (oldSrc.isBlank() || !checkBookSourceExists(oldSrc)) {
                    relinkMovedBook(
                        bookId = sameFileMatch.id,
                        newSourceUri = uriStr,
                        newFolderPath = sameFileMatch.folderPath,
                        newCollection = sameFileMatch.collection,
                        fileSizeBytes = incomingHashes?.fileSize ?: parsed.fileSizeBytes,
                        contentHash = incomingHashes?.contentHash.orEmpty(),
                        quickHash = incomingHashes?.quickHash.orEmpty()
                    )
                } else if (incomingHashes != null && (sameFileMatch.contentHash.isBlank() || sameFileMatch.quickHash.isBlank())) {
                    bookDao.updateBookHashes(
                        sameFileMatch.id,
                        incomingHashes.contentHash,
                        incomingHashes.quickHash,
                        incomingHashes.fileSize
                    )
                }
                return@runCatching sameFileMatch.id
            }

            val accents = listOf(0xFF18181B, 0xFF0F766E, 0xFF4338CA, 0xFF9A3412, 0xFF1D4ED8, 0xFF3F3F46)
            val chosenAccent = accents[parsed.title.hashCode().and(0x7fffffff) % accents.size]
            val bookEntity = BookEntity(
                title = parsed.title,
                author = parsed.author,
                format = parsed.format.name,
                collection = "Inbox",
                folderPath = "Inbox",
                coverPath = parsed.coverPath,
                accentHex = chosenAccent,
                totalChapters = parsed.pageCountOverride ?: parsed.chapters.size.coerceAtLeast(1),
                totalWords = parsed.totalWords,
                fileSizeBytes = incomingHashes?.fileSize ?: parsed.fileSizeBytes,
                currentChapterIndex = 0,
                currentParagraphIndex = 0,
                progress = 0f,
                isFavorite = false,
                isCompleted = false,
                isContentParsed = true,
                addedAt = System.currentTimeMillis(),
                lastReadAt = 0L,
                sourceUri = uri.toString(),
                contentHash = incomingHashes?.contentHash.orEmpty(),
                quickHash = incomingHashes?.quickHash.orEmpty()
            )
            if (parsed.chapters.isEmpty()) {
                bookDao.insertBook(bookEntity)
            } else {
                val chapterEntities = parsed.chapters.map { ch ->
                    ChapterEntity(
                        bookId = 0,
                        chapterIndex = ch.index,
                        title = ch.title,
                        content = ch.content,
                        wordCount = ch.wordCount,
                        depth = ch.depth
                    )
                }
                bookDao.insertBookWithChapters(bookEntity, chapterEntities)
            }
        }
    }

    /**
     * High-throughput folder import pipeline for thousands of books:
     * 1) Single-cursor SAF tree scan (zero DocumentFile IPC overhead)
     * 2) Bounded Coroutine concurrency (6 IO workers) for Stage-1 metadata extraction
     * 3) Bulk Room transactions (100 books/batch)
     * Full chapters are hydrated lazily on first open via [ensureBookContentHydrated].
     */
    fun importFolder(treeUri: Uri): Flow<FolderImportProgress> = flow {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }

        emit(FolderImportProgress(isScanning = true))
        val discovered = SafFolderScanner.scanTree(context, treeUri)
        if (discovered.isEmpty()) {
            emit(FolderImportProgress(totalDiscovered = 0, isScanning = false, isFinished = true))
            return@flow
        }

        val existingBooks = bookDao.getAllBooks()
        val existingUris = existingBooks.mapNotNull { it.sourceUri }.toHashSet()
        val existingCanonKeys = existingBooks.mapNotNull { canonicalSourceUriKey(it.sourceUri) }.toHashSet()
        val existingFolderNameKeys = existingBooks.map { b ->
            val fname = b.sourceUri?.takeIf { it.isNotBlank() }?.let {
                runCatching { extractDisplayFileName(Uri.parse(it)) }.getOrNull()
            }?.takeIf { it.isNotBlank() } ?: "${b.title}.${b.format}"
            "${normalizeFileNameKey(b.folderPath.trim('/'))}/${normalizeFileNameKey(fname)}::${b.format.lowercase(java.util.Locale.US)}"
        }.toHashSet()

        val unmatchedDiscovered = discovered.filter { file ->
            val uriStr = file.uri.toString()
            val canonKey = canonicalSourceUriKey(uriStr)
            val folderNameKey = "${normalizeFileNameKey(file.relativeFolderPath.trim('/'))}/${normalizeFileNameKey(file.displayName)}::${file.format.name.lowercase(java.util.Locale.US)}"
            uriStr !in existingUris &&
                (canonKey == null || canonKey !in existingCanonKeys) &&
                folderNameKey !in existingFolderNameKeys
        }

        // Auto-relink any existing books whose previous sourceUri broke due to file move/rename
        val discoveredUris = discovered.map { it.uri.toString() }.toHashSet()
        val discoveredCanons = discovered.mapNotNull { canonicalSourceUriKey(it.uri.toString()) }.toHashSet()
        val missingExisting = if (unmatchedDiscovered.isNotEmpty()) {
            existingBooks.filter { b ->
                val src = b.sourceUri.orEmpty()
                if (src.isBlank() || src in discoveredUris) false
                else {
                    val c = canonicalSourceUriKey(src)
                    if (c != null && c in discoveredCanons) false
                    else !checkBookSourceExists(src)
                }
            }
        } else emptyList()

        val (relinkedIds, consumedUris) = relinkMissingBooksAgainstScanned(missingExisting, unmatchedDiscovered)
        val toIndex = if (consumedUris.isEmpty()) unmatchedDiscovered else {
            unmatchedDiscovered.filter { it.uri.toString() !in consumedUris }
        }
        val skipped = discovered.size - toIndex.size

        emit(
            FolderImportProgress(
                totalDiscovered = discovered.size,
                processedCount = skipped,
                newlyIndexedCount = 0,
                skippedDuplicates = skipped,
                relinkedCount = relinkedIds.size,
                isScanning = false
            )
        )

        val accents = listOf(0xFF18181B, 0xFF0F766E, 0xFF4338CA, 0xFF9A3412, 0xFF1D4ED8, 0xFF3F3F46)
        val batchSize = 100
        val concurrencyLimit = 6
        val semaphore = Semaphore(concurrencyLimit)
        var newlyIndexed = 0
        var processed = skipped

        for (chunk in toIndex.chunked(batchSize)) {
            val chunkHashes = BookHashEngine.computeBatch(
                context = context,
                items = chunk.mapIndexed { idx, file -> idx.toLong() to file.uri.toString() },
                computeFullHash = true
            )
            val entities = coroutineScope {
                chunk.mapIndexed { idx, file ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val meta = BookImportDispatcher.parseMetadataFast(context, file)
                            val accent = accents[meta.title.hashCode().and(0x7fffffff) % accents.size]
                            val h = chunkHashes[idx.toLong()]
                            BookEntity(
                                title = meta.title,
                                author = meta.author,
                                format = meta.format.name,
                                collection = file.folderName.take(24).ifBlank { "Imported" },
                                folderPath = file.relativeFolderPath,
                                coverPath = meta.coverPath,
                                accentHex = accent,
                                totalChapters = meta.estimatedChapters,
                                totalWords = (meta.fileSizeBytes / 6L).toInt().coerceAtLeast(100),
                                fileSizeBytes = h?.fileSize?.takeIf { it > 0L } ?: meta.fileSizeBytes,
                                currentChapterIndex = 0,
                                currentParagraphIndex = 0,
                                progress = 0f,
                                isFavorite = false,
                                isCompleted = false,
                                isContentParsed = file.format == com.rebook.app.domain.model.BookFormat.PDF,
                                addedAt = System.currentTimeMillis(),
                                lastReadAt = 0L,
                                sourceUri = file.uri.toString(),
                                contentHash = h?.contentHash.orEmpty(),
                                quickHash = h?.quickHash.orEmpty()
                            )
                        }
                    }
                }.awaitAll()
            }

            bookDao.insertBooks(entities)
            newlyIndexed += entities.size
            processed += chunk.size
            emit(
                FolderImportProgress(
                    totalDiscovered = discovered.size,
                    processedCount = processed,
                    newlyIndexedCount = newlyIndexed,
                    skippedDuplicates = skipped,
                    relinkedCount = relinkedIds.size,
                    isScanning = false,
                    isFinished = false,
                    workers = concurrencyLimit
                )
            )
        }

        emit(
            FolderImportProgress(
                totalDiscovered = discovered.size,
                processedCount = discovered.size,
                newlyIndexedCount = newlyIndexed,
                skippedDuplicates = skipped,
                relinkedCount = relinkedIds.size,
                isScanning = false,
                isFinished = true,
                workers = concurrencyLimit
            )
        )
    }.flowOn(Dispatchers.IO)

    /**
     * Re-scans all previously loaded SAF folders (both persisted in DataStore and
     * Android's persistedUriPermissions) to pick up newly added books without duplicating existing ones.
     * Automatically detects & relinks moved files by contentHash/quickHash before any cleanup so
     * moved books and their reading progress/annotations are never lost.
     */
    fun rescanLoadedFolders(
        savedFolderUris: Set<String>,
        removeMissingFiles: Boolean = false
    ): Flow<FolderImportProgress> = flow {
        val persistedTreeUris = context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri }
            .filter { uri ->
                val s = uri.toString()
                s.contains("/tree/")
            }
        val combinedUris = linkedSetOf<Uri>()
        savedFolderUris.forEach { runCatching { combinedUris.add(Uri.parse(it)) } }
        combinedUris.addAll(persistedTreeUris)

        emit(FolderImportProgress(isScanning = true))
        val discovered = mutableListOf<com.rebook.app.data.parser.ScannedBookFile>()
        val seenUris = hashSetOf<String>()
        val seenCanonKeys = hashSetOf<String>()
        for (treeUri in combinedUris) {
            runCatching {
                SafFolderScanner.scanTree(context, treeUri)
            }.getOrDefault(emptyList()).forEach { file ->
                val uriStr = file.uri.toString()
                val canonKey = canonicalSourceUriKey(uriStr)
                val isNewUri = seenUris.add(uriStr)
                val isNewCanon = canonKey == null || seenCanonKeys.add(canonKey)
                if (isNewUri && isNewCanon) {
                    discovered.add(file)
                }
            }
        }

        // Step 1: ALWAYS attempt hash-based auto-relink for moved books BEFORE any missing check or indexing!
        val initialBooks = bookDao.getAllBooks()
        val initialUris = initialBooks.mapNotNull { it.sourceUri }.toHashSet()
        val initialCanonKeys = initialBooks.mapNotNull { canonicalSourceUriKey(it.sourceUri) }.toHashSet()
        val initialFolderNameKeys = initialBooks.map { b ->
            val fname = b.sourceUri?.takeIf { it.isNotBlank() }?.let {
                runCatching { extractDisplayFileName(Uri.parse(it)) }.getOrNull()
            }?.takeIf { it.isNotBlank() } ?: "${b.title}.${b.format}"
            "${normalizeFileNameKey(b.folderPath.trim('/'))}/${normalizeFileNameKey(fname)}::${b.format.lowercase(java.util.Locale.US)}"
        }.toHashSet()

        val unmatchedDiscoveredPre = discovered.filter { file ->
            val uriStr = file.uri.toString()
            val canonKey = canonicalSourceUriKey(uriStr)
            val folderNameKey = "${normalizeFileNameKey(file.relativeFolderPath.trim('/'))}/${normalizeFileNameKey(file.displayName)}::${file.format.name.lowercase(java.util.Locale.US)}"
            uriStr !in initialUris &&
                (canonKey == null || canonKey !in initialCanonKeys) &&
                folderNameKey !in initialFolderNameKeys
        }
        val missingBeforeRelink = initialBooks.filter { b ->
            val src = b.sourceUri.orEmpty()
            if (src.isBlank() || src in seenUris) false
            else {
                val canon = canonicalSourceUriKey(src)
                if (canon != null && canon in seenCanonKeys) false
                else !checkBookSourceExists(src)
            }
        }
        val (relinkedIds, consumedRelinkUris) = relinkMissingBooksAgainstScanned(
            missingBooks = missingBeforeRelink,
            candidates = unmatchedDiscoveredPre
        )
        val relinkedCount = relinkedIds.size

        // Optional cleanup: remove DB entries (never physical files) whose underlying file truly no longer exists
        var removedMissing = 0
        val removedMissingEntries = mutableListOf<RemovedMissingBookEntry>()
        if (removeMissingFiles) {
            val missingIds = mutableListOf<Long>()
            val removedAtNow = System.currentTimeMillis()
            for (b in missingBeforeRelink) {
                if (b.id in relinkedIds) continue
                missingIds.add(b.id)
                val fname = b.sourceUri?.takeIf { it.isNotBlank() }?.let {
                    runCatching { extractDisplayFileName(Uri.parse(it)) }.getOrNull()
                }.orEmpty()
                removedMissingEntries.add(
                    RemovedMissingBookEntry(
                        title = b.title,
                        fileName = fname,
                        folderPath = b.folderPath,
                        format = b.format,
                        sourceUri = b.sourceUri.orEmpty(),
                        fileSizeBytes = b.fileSizeBytes,
                        removedAt = removedAtNow
                    )
                )
            }
            if (missingIds.isNotEmpty()) {
                missingIds.chunked(200).forEach { batch ->
                    bookDao.deleteBooks(batch)
                }
                removedMissing = missingIds.size
                appendRemovedMissingHistory(removedMissingEntries)
            }
        }

        // Auto-deduplicate any duplicate entries pointing to the same physical file
        val deduped = deduplicateLibraryBooks()

        if (discovered.isEmpty()) {
            emit(
                FolderImportProgress(
                    totalDiscovered = 0,
                    relinkedCount = relinkedCount,
                    removedMissingCount = removedMissing,
                    removedMissingBooks = removedMissingEntries,
                    dedupedCount = deduped,
                    isScanning = false,
                    isFinished = true
                )
            )
            return@flow
        }

        val existingBooks = bookDao.getAllBooks()
        val existingUris = existingBooks.mapNotNull { it.sourceUri }.toHashSet()
        val existingCanonKeys = existingBooks.mapNotNull { canonicalSourceUriKey(it.sourceUri) }.toHashSet()
        val existingFolderNameKeys = existingBooks.map { b ->
            val fname = b.sourceUri?.takeIf { it.isNotBlank() }?.let {
                runCatching { extractDisplayFileName(Uri.parse(it)) }.getOrNull()
            }?.takeIf { it.isNotBlank() } ?: "${b.title}.${b.format}"
            "${normalizeFileNameKey(b.folderPath.trim('/'))}/${normalizeFileNameKey(fname)}::${b.format.lowercase(java.util.Locale.US)}"
        }.toHashSet()

        val toIndex = discovered.filter { file ->
            val uriStr = file.uri.toString()
            val canonKey = canonicalSourceUriKey(uriStr)
            val folderNameKey = "${normalizeFileNameKey(file.relativeFolderPath.trim('/'))}/${normalizeFileNameKey(file.displayName)}::${file.format.name.lowercase(java.util.Locale.US)}"
            uriStr !in consumedRelinkUris &&
                uriStr !in existingUris &&
                (canonKey == null || canonKey !in existingCanonKeys) &&
                folderNameKey !in existingFolderNameKeys
        }
        val skipped = discovered.size - toIndex.size

        emit(
            FolderImportProgress(
                totalDiscovered = discovered.size,
                processedCount = skipped,
                newlyIndexedCount = 0,
                skippedDuplicates = skipped,
                relinkedCount = relinkedCount,
                isScanning = false
            )
        )

        val accents = listOf(0xFF18181B, 0xFF0F766E, 0xFF4338CA, 0xFF9A3412, 0xFF1D4ED8, 0xFF3F3F46)
        val batchSize = 100
        val concurrencyLimit = 6
        val semaphore = Semaphore(concurrencyLimit)
        var newlyIndexed = 0
        var processed = skipped

        for (chunk in toIndex.chunked(batchSize)) {
            val chunkHashes = BookHashEngine.computeBatch(
                context = context,
                items = chunk.mapIndexed { idx, file -> idx.toLong() to file.uri.toString() },
                computeFullHash = true
            )
            val entities = coroutineScope {
                chunk.mapIndexed { idx, file ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val meta = BookImportDispatcher.parseMetadataFast(context, file)
                            val accent = accents[meta.title.hashCode().and(0x7fffffff) % accents.size]
                            val h = chunkHashes[idx.toLong()]
                            BookEntity(
                                title = meta.title,
                                author = meta.author,
                                format = meta.format.name,
                                collection = file.folderName.take(24).ifBlank { "Imported" },
                                folderPath = file.relativeFolderPath,
                                coverPath = meta.coverPath,
                                accentHex = accent,
                                totalChapters = meta.estimatedChapters,
                                totalWords = (meta.fileSizeBytes / 6L).toInt().coerceAtLeast(100),
                                fileSizeBytes = h?.fileSize?.takeIf { it > 0L } ?: meta.fileSizeBytes,
                                currentChapterIndex = 0,
                                currentParagraphIndex = 0,
                                progress = 0f,
                                isFavorite = false,
                                isCompleted = false,
                                isContentParsed = file.format == com.rebook.app.domain.model.BookFormat.PDF,
                                addedAt = System.currentTimeMillis(),
                                lastReadAt = 0L,
                                sourceUri = file.uri.toString(),
                                contentHash = h?.contentHash.orEmpty(),
                                quickHash = h?.quickHash.orEmpty()
                            )
                        }
                    }
                }.awaitAll()
            }

            bookDao.insertBooks(entities)
            newlyIndexed += entities.size
            processed += chunk.size
            emit(
                FolderImportProgress(
                    totalDiscovered = discovered.size,
                    processedCount = processed,
                    newlyIndexedCount = newlyIndexed,
                    skippedDuplicates = skipped,
                    relinkedCount = relinkedCount,
                    isScanning = false,
                    isFinished = false,
                    workers = concurrencyLimit
                )
            )
        }

        emit(
            FolderImportProgress(
                totalDiscovered = discovered.size,
                processedCount = discovered.size,
                newlyIndexedCount = newlyIndexed,
                skippedDuplicates = skipped,
                relinkedCount = relinkedCount,
                removedMissingCount = removedMissing,
                removedMissingBooks = removedMissingEntries,
                dedupedCount = deduped,
                isScanning = false,
                isFinished = true,
                workers = concurrencyLimit
            )
        )
    }.flowOn(Dispatchers.IO)

    private fun checkBookSourceExists(sourceUri: String): Boolean {
        return runCatching {
            when {
                sourceUri.startsWith("content://") -> {
                    context.contentResolver.openFileDescriptor(Uri.parse(sourceUri), "r")?.use { true } ?: false
                }
                sourceUri.startsWith("file://") -> {
                    val path = Uri.parse(sourceUri).path
                    !path.isNullOrBlank() && java.io.File(path).isFile
                }
                else -> java.io.File(sourceUri).isFile
            }
        }.getOrDefault(false)
    }

    /**
     * Re-scans and regenerates cover thumbnails for all books in the library that have a sourceUri.
     * EPUB covers are extracted in parallel batches using Rust + UniFFI + Rayon directly over
     * Android SAF file descriptors (zero temp-file copy, zero BitmapFactory re-encoding).
     */
    fun rescanAllBookCovers(): Flow<Pair<Int, Int>> = flow {
        val books = bookDao.getAllBooks().filter { !it.sourceUri.isNullOrBlank() }
        val total = books.size
        if (total == 0) {
            emit(0 to 0)
            return@flow
        }
        com.rebook.app.data.parser.CoverExtractor.clearMemoryCache()
        emit(0 to total)

        val epubBooks = books.filter { it.format == com.rebook.app.domain.model.BookFormat.EPUB.name }
        val otherBooks = books.filter { it.format != com.rebook.app.domain.model.BookFormat.EPUB.name }
        var done = 0

        // 1. Batch-extract EPUB covers in Rust + Rayon (32 FDs per batch)
        for (chunk in epubBooks.chunked(32)) {
            val tasks = mutableListOf<uniffi.rebook_core.NativeCoverTask>()
            val fallbackBooks = mutableListOf<BookEntity>()
            val chunkById = chunk.associateBy { it.id }

            for (book in chunk) {
                val uri = runCatching { Uri.parse(book.sourceUri!!) }.getOrNull()
                val fd = uri?.let {
                    runCatching {
                        context.contentResolver.openFileDescriptor(it, "r")?.detachFd()
                    }.getOrNull()
                }
                if (fd != null && fd >= 0) {
                    val outPath = com.rebook.app.data.parser.CoverExtractor
                        .coverFileForKey(context, book.sourceUri!!)
                        .absolutePath
                    tasks.add(
                        uniffi.rebook_core.NativeCoverTask(
                            bookId = book.id,
                            fd = fd,
                            outCoverPath = outPath
                        )
                    )
                } else {
                    fallbackBooks.add(book)
                }
            }

            if (tasks.isNotEmpty()) {
                val batchResults = runCatching {
                    uniffi.rebook_core.extractEpubCoversBatch(tasks)
                }.getOrNull()

                if (batchResults != null) {
                    for (res in batchResults) {
                        val path = res.coverPath
                        if (!path.isNullOrBlank()) {
                            bookDao.updateCoverPath(res.bookId, path)
                        } else {
                            chunkById[res.bookId]?.let { fallbackBooks.add(it) }
                        }
                    }
                } else {
                    // Close FDs if native library could not be invoked
                    for (t in tasks) {
                        runCatching {
                            android.os.ParcelFileDescriptor.adoptFd(t.fd).close()
                        }
                    }
                    fallbackBooks.addAll(chunk)
                }
            }

            // Fallback for non-seekable SAF providers (e.g. cloud streams)
            if (fallbackBooks.isNotEmpty()) {
                val sem = Semaphore(4)
                val fbUpdated = coroutineScope {
                    fallbackBooks.map { book ->
                        async(Dispatchers.IO) {
                            sem.withPermit {
                                val uri = runCatching { Uri.parse(book.sourceUri!!) }.getOrNull() ?: return@withPermit null
                                val newCover = runCatching {
                                    context.contentResolver.openInputStream(uri)?.use { stream ->
                                        com.rebook.app.data.parser.EpubParser.parseMetadataAndCoverFast(
                                            context = context,
                                            inputStream = stream,
                                            cacheKey = uri.toString(),
                                            fileName = "${book.title}.epub",
                                            fileSizeBytes = book.fileSizeBytes
                                        ).coverPath
                                    }
                                }.getOrNull()
                                if (!newCover.isNullOrBlank()) book.id to newCover else null
                            }
                        }
                    }.awaitAll().filterNotNull()
                }
                fbUpdated.forEach { (id, path) -> bookDao.updateCoverPath(id, path) }
            }

            done += chunk.size
            emit(done.coerceAtMost(total) to total)
        }

        // 2. Re-extract PDF covers in parallel
        val pdfSemaphore = Semaphore(4)
        for (chunk in otherBooks.chunked(16)) {
            val updated = coroutineScope {
                chunk.map { book ->
                    async(Dispatchers.IO) {
                        pdfSemaphore.withPermit {
                            if (book.format != com.rebook.app.domain.model.BookFormat.PDF.name) return@withPermit null
                            val uri = runCatching { Uri.parse(book.sourceUri!!) }.getOrNull() ?: return@withPermit null
                            val newCover = com.rebook.app.data.parser.CoverExtractor
                                .extractPdfCoverAndPageCount(context, uri).first
                            if (!newCover.isNullOrBlank()) book.id to newCover else null
                        }
                    }
                }.awaitAll().filterNotNull()
            }
            updated.forEach { (bookId, coverPath) ->
                bookDao.updateCoverPath(bookId, coverPath)
            }
            done += chunk.size
            emit(done.coerceAtMost(total) to total)
        }

        com.rebook.app.data.parser.CoverExtractor.clearMemoryCache()
    }.flowOn(Dispatchers.IO)

    /**
     * Stage-2 on-demand hydration: parses full chapters into Room only when the user
     * actually opens a lazy-indexed book.
     */
    suspend fun ensureBookContentHydrated(bookId: Long, forceReparse: Boolean = false): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val book = bookDao.getBookById(bookId) ?: return@runCatching
            if (book.format == com.rebook.app.domain.model.BookFormat.PDF.name) return@runCatching
            if (!forceReparse && book.isContentParsed && bookDao.getChaptersForBook(bookId).isNotEmpty()) {
                return@runCatching
            }
            val uriString = book.sourceUri ?: return@runCatching
            val parsed = BookImportDispatcher.parseFromUri(context, Uri.parse(uriString))
            val chapterEntities = parsed.chapters.map { ch ->
                ChapterEntity(
                    bookId = bookId,
                    chapterIndex = ch.index,
                    title = ch.title,
                    content = ch.content,
                    wordCount = ch.wordCount,
                    depth = ch.depth
                )
            }
            if (forceReparse) {
                bookDao.deleteChaptersForBook(bookId)
            }
            bookDao.hydrateBookChapters(bookId, chapterEntities, parsed.totalWords)
            if (!parsed.coverPath.isNullOrBlank()) {
                bookDao.updateCoverPath(bookId, parsed.coverPath)
            }
        }
    }

    suspend fun updateReadingProgress(
        bookId: Long,
        chapterIndex: Int,
        paragraphIndex: Int,
        progress: Float
    ) = withContext(Dispatchers.IO) {
        val clamped = progress.coerceIn(0f, 1f)
        bookDao.updateProgress(
            bookId = bookId,
            chapterIndex = chapterIndex,
            paragraphIndex = paragraphIndex,
            progress = clamped,
            isCompleted = clamped >= 0.98f,
            lastReadAt = System.currentTimeMillis()
        )
    }

    suspend fun toggleFavorite(bookId: Long, current: Boolean) = withContext(Dispatchers.IO) {
        bookDao.updateFavorite(bookId, !current)
    }

    suspend fun updateCollection(bookId: Long, collection: String) = withContext(Dispatchers.IO) {
        bookDao.updateCollection(bookId, collection.trim().ifBlank { "Inbox" })
    }

    suspend fun setBookPageTurnDirection(bookId: Long, direction: PageTurnDirection?) = withContext(Dispatchers.IO) {
        bookDao.updateBookPageTurnDirection(bookId, direction?.name)
    }

    suspend fun setFolderPageTurnDirection(folderPath: String, direction: PageTurnDirection?) = withContext(Dispatchers.IO) {
        val cleanPath = folderPath.trim('/')
        if (direction == null) {
            bookDao.deleteFolderSettings(cleanPath)
        } else {
            bookDao.upsertFolderSettings(FolderSettingsEntity(cleanPath, direction.name))
        }
    }

    fun resolveEffectiveDirection(
        book: Book?,
        folderSettings: Map<String, PageTurnDirection>,
        globalDefault: PageTurnDirection
    ): PageTurnDirection {
        if (book == null) return globalDefault
        book.pageTurnDirectionOverride?.let { return it }
        val normalizedPath = book.folderPath.trim('/')
        if (normalizedPath.isNotEmpty()) {
            // Longest matching folder path wins (e.g. "Library/Manga/OnePiece" -> "Library/Manga" -> "Library")
            var cursor = normalizedPath
            while (cursor.isNotEmpty()) {
                folderSettings[cursor]?.let { return it }
                cursor = if ('/' in cursor) cursor.substringBeforeLast('/') else ""
            }
        }
        return folderSettings[""] ?: globalDefault
    }

    suspend fun saveBackgroundImage(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = java.io.File(context.filesDir, "backgrounds").apply { if (!exists()) mkdirs() }
            val outFile = java.io.File(dir, "reader_bg_${System.currentTimeMillis()}.jpg")
            context.contentResolver.openInputStream(uri)?.use { input ->
                java.io.FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            } ?: error("Cannot open selected image.")
            outFile.absolutePath
        }
    }

    suspend fun deleteBook(bookId: Long) = withContext(Dispatchers.IO) {
        bookDao.deleteBook(bookId)
    }

    /** Removes books ONLY from Rebook's database/cache; never deletes original files on device storage. */
    suspend fun deleteBooksFromAppOnly(bookIds: Collection<Long>) = withContext(Dispatchers.IO) {
        val ids = bookIds.toList()
        if (ids.isEmpty()) return@withContext
        bookDao.deleteBooks(ids)
    }

    /** Moves selected books (e.g. from Inbox) into the root Library ("") or a chosen library folder. */
    suspend fun moveBooksToFolder(bookIds: Collection<Long>, targetFolderPath: String) = withContext(Dispatchers.IO) {
        val ids = bookIds.toList()
        if (ids.isEmpty()) return@withContext
        val cleanPath = targetFolderPath.trim().trim('/')
        val collectionLabel = if (cleanPath.isBlank()) "Library" else cleanPath.substringAfterLast('/')
        bookDao.moveBooksToFolder(ids, cleanPath, collectionLabel)
    }

    private fun extractDisplayFileName(uri: Uri): String {
        val decoded = runCatching { Uri.decode(uri.lastPathSegment.orEmpty()) }.getOrDefault(uri.lastPathSegment.orEmpty())
        return decoded.substringAfterLast('/').substringAfterLast(':')
    }

    suspend fun addAnnotation(annotation: BookAnnotation) = withContext(Dispatchers.IO) {
        annotationDao.insertAnnotation(annotation.toEntity())
    }

    suspend fun deleteAnnotation(annotationId: Long) = withContext(Dispatchers.IO) {
        annotationDao.deleteAnnotation(annotationId)
    }

    suspend fun toggleBookmark(
        book: Book,
        chapter: Chapter,
        paragraphIndex: Int,
        alreadyBookmarked: Boolean
    ) = withContext(Dispatchers.IO) {
        if (alreadyBookmarked) {
            annotationDao.deleteBookmarkAt(book.id, chapter.index, paragraphIndex)
        } else {
            val excerpt = chapter.paragraphs.getOrNull(paragraphIndex)?.take(120) ?: chapter.title
            annotationDao.insertAnnotation(
                BookAnnotation(
                    bookId = book.id,
                    bookTitle = book.title,
                    chapterIndex = chapter.index,
                    chapterTitle = chapter.title,
                    paragraphIndex = paragraphIndex,
                    type = AnnotationType.BOOKMARK,
                    excerpt = excerpt,
                    note = "",
                    tone = HighlightTone.SKY,
                    createdAt = System.currentTimeMillis()
                ).toEntity()
            )
        }
    }

    suspend fun searchInBook(bookId: Long, query: String): List<SearchHit> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return@withContext emptyList()
        val chapters = bookDao.getChaptersForBook(bookId).map { it.toDomain() }
        val hits = mutableListOf<SearchHit>()
        for (chapter in chapters) {
            chapter.paragraphs.forEachIndexed { pIdx, paragraph ->
                val matchIdx = paragraph.indexOf(trimmed, ignoreCase = true)
                if (matchIdx >= 0) {
                    val start = (matchIdx - 40).coerceAtLeast(0)
                    val end = (matchIdx + trimmed.length + 70).coerceAtMost(paragraph.length)
                    val prefix = if (start > 0) "…" else ""
                    val suffix = if (end < paragraph.length) "…" else ""
                    hits.add(
                        SearchHit(
                            chapterIndex = chapter.index,
                            chapterTitle = chapter.title,
                            paragraphIndex = pIdx,
                            snippet = "$prefix${paragraph.substring(start, end)}$suffix"
                        )
                    )
                    if (hits.size >= 80) return@withContext hits
                }
            }
        }
        hits
    }

    suspend fun recordReadingSession(
        bookId: Long,
        bookTitle: String,
        startedAt: Long,
        durationSeconds: Int,
        pagesTurned: Int
    ) = withContext(Dispatchers.IO) {
        if (durationSeconds >= 5) {
            sessionDao.insertSession(
                ReadingSessionEntity(
                    bookId = bookId,
                    bookTitle = bookTitle,
                    startedAt = startedAt,
                    durationSeconds = durationSeconds,
                    pagesTurned = pagesTurned
                )
            )
        }
    }

    // =========================================================================
    // SFTP Sync helpers (non-destructive, fingerprint-matched upsert)
    // =========================================================================

    suspend fun getAllBooksSnapshot(): List<BookEntity> = withContext(Dispatchers.IO) {
        bookDao.getAllBooks()
    }

    suspend fun getAllAnnotationsSnapshot(): List<AnnotationEntity> = withContext(Dispatchers.IO) {
        annotationDao.getAllAnnotations()
    }

    suspend fun applySyncedProgress(
        bookId: Long,
        chapterIndex: Int,
        paragraphIndex: Int,
        progress: Float,
        isCompleted: Boolean,
        lastReadAt: Long
    ) = withContext(Dispatchers.IO) {
        bookDao.updateProgress(
            bookId = bookId,
            chapterIndex = chapterIndex,
            paragraphIndex = paragraphIndex,
            progress = progress,
            isCompleted = isCompleted,
            lastReadAt = lastReadAt
        )
    }

    suspend fun insertSyncedAnnotation(entity: AnnotationEntity): Long = withContext(Dispatchers.IO) {
        annotationDao.insertAnnotation(entity)
    }

    /**
     * Imports a verified book URI (either internal `file://` or external SD card SAF `content://`)
     * downloaded from SFTP into Room DB without creating duplicates.
     * Uses Rust native parser for fast metadata & cover extraction.
     */
    suspend fun importSyncedBookUri(
        uri: Uri,
        fileName: String,
        fileSizeBytes: Long,
        folderPath: String,
        precomputedContentHash: String = "",
        precomputedQuickHash: String = ""
    ): Long? = withContext(Dispatchers.IO) {
        if (fileSizeBytes <= 0L) return@withContext null
        val uriStr = uri.toString()
        val incomingCanonUri = canonicalSourceUriKey(uriStr)
        val incomingNorm = normalizeFileNameKey(fileName)
        val cleanFolder = folderPath.trim('/')
        val incomingFolderNorm = normalizeFileNameKey(cleanFolder)

        val computedHashes = if (precomputedContentHash.isBlank() || precomputedQuickHash.isBlank()) {
            BookHashEngine.computeForUri(context, uriStr, computeFullHash = true)
        } else null
        val effContentHash = precomputedContentHash.ifBlank { computedHashes?.contentHash.orEmpty() }
        val effQuickHash = precomputedQuickHash.ifBlank { computedHashes?.quickHash.orEmpty() }
        val effSize = computedHashes?.fileSize?.takeIf { it > 0L } ?: fileSizeBytes

        fun isSameFolder(existingFolder: String): Boolean {
            val ef = normalizeFileNameKey(existingFolder.trim('/'))
            if (ef == incomingFolderNorm) return true
            // Also match when existingFolder has a single root prefix (e.g. "Books/C#" vs "C#")
            if (incomingFolderNorm.isNotEmpty() && ef.endsWith("/$incomingFolderNorm")) return true
            if (ef.isNotEmpty() && incomingFolderNorm.endsWith("/$ef")) return true
            return false
        }

        val preBooks = bookDao.getAllBooks()
        val preDup = preBooks.firstOrNull { b ->
            b.sourceUri == uriStr ||
                (incomingCanonUri != null && canonicalSourceUriKey(b.sourceUri) == incomingCanonUri) ||
                (
                    isSameFolder(b.folderPath) &&
                        b.sourceUri != null &&
                        normalizeFileNameKey(extractDisplayFileName(Uri.parse(b.sourceUri))) == incomingNorm
                    )
        }
        if (preDup != null) {
            if (preDup.fileSizeBytes != effSize || preDup.sourceUri != uriStr ||
                (effContentHash.isNotBlank() && preDup.contentHash != effContentHash) ||
                (effQuickHash.isNotBlank() && preDup.quickHash != effQuickHash)
            ) {
                bookDao.updateBook(
                    preDup.copy(
                        fileSizeBytes = effSize,
                        sourceUri = uriStr,
                        contentHash = effContentHash.ifBlank { preDup.contentHash },
                        quickHash = effQuickHash.ifBlank { preDup.quickHash }
                    )
                )
            }
            return@withContext null
        }

        // If an existing book with the exact same hash has a broken old sourceUri, relink it!
        if (effContentHash.isNotBlank() || effQuickHash.isNotBlank()) {
            val brokenHashMatch = preBooks.firstOrNull { b ->
                val sameHash = (effContentHash.isNotBlank() && b.contentHash == effContentHash) ||
                    (effQuickHash.isNotBlank() && b.quickHash == effQuickHash)
                sameHash && (b.sourceUri.isNullOrBlank() || !checkBookSourceExists(b.sourceUri))
            }
            if (brokenHashMatch != null) {
                val collectionName = if (cleanFolder.isEmpty()) "Library" else cleanFolder.substringBefore('/')
                relinkMovedBook(
                    bookId = brokenHashMatch.id,
                    newSourceUri = uriStr,
                    newFolderPath = cleanFolder,
                    newCollection = collectionName,
                    fileSizeBytes = effSize,
                    contentHash = effContentHash,
                    quickHash = effQuickHash
                )
                return@withContext null
            }
        }

        val parsed = runCatching { BookImportDispatcher.parseFromUri(context, uri) }.getOrNull()
            ?: return@withContext null

        // Serialize final dedupe check + insert so parallel SFTP workers never insert the same book twice
        syncImportMutex.withLock {
            val existingBooks = bookDao.getAllBooks()
            val sameExisting = existingBooks.firstOrNull { b ->
                b.sourceUri == uriStr ||
                    (incomingCanonUri != null && canonicalSourceUriKey(b.sourceUri) == incomingCanonUri) ||
                    (
                        isSameFolder(b.folderPath) &&
                            b.sourceUri != null &&
                            normalizeFileNameKey(extractDisplayFileName(Uri.parse(b.sourceUri))) == incomingNorm
                        ) ||
                    (
                        isSameFolder(b.folderPath) &&
                            b.format.equals(parsed.format.name, ignoreCase = true) &&
                            b.fileSizeBytes == effSize &&
                            b.title.trim().equals(parsed.title.trim(), ignoreCase = true)
                        )
            }
            if (sameExisting != null) {
                if (sameExisting.fileSizeBytes != effSize || sameExisting.sourceUri != uriStr ||
                    (effContentHash.isNotBlank() && sameExisting.contentHash != effContentHash) ||
                    (effQuickHash.isNotBlank() && sameExisting.quickHash != effQuickHash)
                ) {
                    bookDao.updateBook(
                        sameExisting.copy(
                            fileSizeBytes = effSize,
                            sourceUri = uriStr,
                            contentHash = effContentHash.ifBlank { sameExisting.contentHash },
                            quickHash = effQuickHash.ifBlank { sameExisting.quickHash }
                        )
                    )
                }
                return@withLock null
            }

            val collectionName = if (cleanFolder.isEmpty()) "Library" else cleanFolder.substringBefore('/')
            val accents = listOf(0xFF18181B, 0xFF0F766E, 0xFF4338CA, 0xFF9A3412, 0xFF1D4ED8, 0xFF3F3F46)
            val chosenAccent = accents[parsed.title.hashCode().and(0x7fffffff) % accents.size]

            val bookEntity = BookEntity(
                title = parsed.title,
                author = parsed.author,
                format = parsed.format.name,
                collection = collectionName,
                folderPath = cleanFolder,
                coverPath = parsed.coverPath,
                accentHex = chosenAccent,
                totalChapters = parsed.pageCountOverride ?: parsed.chapters.size.coerceAtLeast(1),
                totalWords = parsed.totalWords,
                fileSizeBytes = effSize,
                currentChapterIndex = 0,
                currentParagraphIndex = 0,
                progress = 0f,
                isFavorite = false,
                isCompleted = false,
                isContentParsed = parsed.chapters.isNotEmpty(),
                addedAt = System.currentTimeMillis(),
                lastReadAt = 0L,
                sourceUri = uriStr,
                contentHash = effContentHash,
                quickHash = effQuickHash
            )

            if (parsed.chapters.isEmpty()) {
                bookDao.insertBook(bookEntity)
            } else {
                val chapterEntities = parsed.chapters.map { ch ->
                    ChapterEntity(
                        bookId = 0,
                        chapterIndex = ch.index,
                        title = ch.title,
                        content = ch.content,
                        wordCount = ch.wordCount,
                        depth = ch.depth
                    )
                }
                bookDao.insertBookWithChapters(bookEntity, chapterEntities)
            }
        }
    }

    suspend fun importSyncedLocalFile(file: java.io.File, folderPath: String): Long? {
        if (!file.isFile || file.length() <= 0L) return null
        return importSyncedBookUri(
            uri = Uri.fromFile(file),
            fileName = file.name,
            fileSizeBytes = file.length(),
            folderPath = folderPath
        )
    }

    suspend fun updateRestoredBookFile(
        bookId: Long,
        newSourceUri: String,
        newFileSizeBytes: Long
    ) = withContext(Dispatchers.IO) {
        val existing = bookDao.getBookById(bookId) ?: return@withContext
        val newHashes = BookHashEngine.computeForUri(context, newSourceUri, computeFullHash = true)
        bookDao.deleteChaptersForBook(bookId)
        bookDao.updateBook(
            existing.copy(
                sourceUri = newSourceUri,
                fileSizeBytes = newHashes?.fileSize?.takeIf { it > 0L } ?: newFileSizeBytes,
                isContentParsed = false,
                contentHash = newHashes?.contentHash ?: existing.contentHash,
                quickHash = newHashes?.quickHash ?: existing.quickHash
            )
        )
    }
}
