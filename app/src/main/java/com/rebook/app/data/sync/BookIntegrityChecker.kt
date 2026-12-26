package com.rebook.app.data.sync

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.rebook.app.data.local.entity.BookEntity
import com.rebook.app.data.parser.SafFolderScanner
import com.rebook.app.data.parser.ScannedBookFile
import com.rebook.app.data.preferences.ReaderPreferencesRepository
import com.rebook.app.data.repository.LibraryRepository
import com.rebook.app.domain.model.BookFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.Properties
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class IntegrityIssue(
    val bookId: Long,
    val title: String,
    val format: String,
    val folderPath: String,
    val fileName: String,
    val sourceUri: String,
    val expectedSize: Long,
    val actualSize: Long,
    val reason: String
)

data class IntegrityScanState(
    val isScanning: Boolean = false,
    val isRepairing: Boolean = false,
    val hasCompletedScan: Boolean = false,
    val totalBooks: Int = 0,
    val checkedBooks: Int = 0,
    val healthyBooks: Int = 0,
    val relinkedBooks: Int = 0,
    val repairedBooks: Int = 0,
    val currentMessage: String = "",
    val issues: List<IntegrityIssue> = emptyList(),
    val repairLogs: List<String> = emptyList()
)

/**
 * Standalone Library Book Integrity Checker & Auto-Repair Engine.
 * - Parallel verification of all books in the library (EPUB ZIP/CRC, PDF PdfRenderer, TXT/MD)
 * - Auto-repair via:
 *   1) SFTP server healthy copy download & atomic replacement (if SFTP configured)
 *   2) Offline EPUB ZIP stream salvage/repack fallback when only trailing bytes or non-essential entries are damaged
 * - Exportable human-readable corrupted files report (.txt / clipboard)
 */
class BookIntegrityChecker(
    private val context: Context,
    private val libraryRepository: LibraryRepository,
    private val sftpConfigRepository: SftpConfigRepository,
    private val preferencesRepository: ReaderPreferencesRepository
) {
    companion object {
        private const val IO_BUFFER = 128 * 1024

        fun buildReportText(state: IntegrityScanState): String {
            val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            val sb = StringBuilder()
            sb.appendLine("# Rebook 서재 무결성 검사 리포트")
            sb.appendLine("# 생성 시각: ${sdf.format(Date())}")
            sb.appendLine("# 전체 검사: ${state.totalBooks}권 | 정상: ${state.healthyBooks}권 | 위치 재연결: ${state.relinkedBooks}권 | 복원됨: ${state.repairedBooks}권 | 손상 남음: ${state.issues.size}권")
            sb.appendLine("============================================================")
            if (state.issues.isEmpty()) {
                sb.appendLine("손상된 파일이 없습니다. 모든 책이 정상입니다.")
            } else {
                state.issues.forEachIndexed { idx, item ->
                    val folder = item.folderPath.ifBlank { "(루트)" }
                    sb.appendLine("${idx + 1}. [${item.format}] ${item.title}")
                    sb.appendLine("   - 폴더: $folder")
                    sb.appendLine("   - 파일명: ${item.fileName}")
                    sb.appendLine("   - 크기: 실제 ${item.actualSize}B / 기록 ${item.expectedSize}B")
                    sb.appendLine("   - 원인: ${item.reason}")
                }
            }
            if (state.repairLogs.isNotEmpty()) {
                sb.appendLine()
                sb.appendLine("--- 복원 처리 내역 ---")
                state.repairLogs.forEach { sb.appendLine("• $it") }
            }
            return sb.toString()
        }
    }

    private val opMutex = Mutex()
    private val _state = MutableStateFlow(IntegrityScanState())
    val state: StateFlow<IntegrityScanState> = _state.asStateFlow()

    fun reset() {
        if (!_state.value.isScanning && !_state.value.isRepairing) {
            _state.value = IntegrityScanState()
        }
    }

    private fun resolveFileName(book: BookEntity): String {
        val uriStr = book.sourceUri.orEmpty()
        if (uriStr.startsWith("file://")) {
            val n = File(Uri.parse(uriStr).path.orEmpty()).name
            if (n.isNotBlank()) return n
        } else if (uriStr.startsWith("content://")) {
            runCatching {
                context.contentResolver.query(Uri.parse(uriStr), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c ->
                        if (c.moveToFirst()) {
                            val n = c.getString(0)
                            if (!n.isNullOrBlank()) return n
                        }
                    }
            }
        } else if (uriStr.isNotBlank()) {
            val n = File(uriStr).name
            if (n.isNotBlank()) return n
        }
        val safeTitle = book.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "book_${book.id}" }
        val ext = book.format.lowercase(Locale.US)
        return if (safeTitle.lowercase(Locale.US).endsWith(".$ext")) safeTitle else "$safeTitle.$ext"
    }

    private fun stagingDir(): File = File(context.filesDir, "integrity_staging").apply { mkdirs() }

    private fun copyUriToTempFile(sourceUri: String, ext: String): Pair<File?, String?> {
        val tmp = File.createTempFile("rebook_chk_", ".$ext", stagingDir())
        return try {
            val ins = when {
                sourceUri.startsWith("content://") -> context.contentResolver.openInputStream(Uri.parse(sourceUri))
                sourceUri.startsWith("file://") -> {
                    val p = Uri.parse(sourceUri).path
                    val f = if (p != null) File(p) else null
                    if (f != null && f.isFile) FileInputStream(f) else null
                }
                else -> {
                    val f = File(sourceUri)
                    if (f.isFile) FileInputStream(f) else null
                }
            }
            if (ins == null) {
                tmp.delete()
                return null to "원본 파일을 찾을 수 없거나 접근 권한이 없습니다"
            }
            ins.use { input ->
                BufferedOutputStream(FileOutputStream(tmp), IO_BUFFER).use { bos ->
                    input.copyTo(bos, IO_BUFFER)
                }
            }
            tmp to null
        } catch (t: Throwable) {
            runCatching { tmp.delete() }
            null to "파일 읽기 실패: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun verifyFileOnDisk(file: File, format: String): String? {
        if (!file.isFile) return "파일이 존재하지 않습니다"
        if (file.length() <= 0L) return "빈 파일(0 바이트)"
        return when (format.lowercase(Locale.US)) {
            "epub" -> verifyEpubDeep(file)
            "pdf" -> verifyPdfDeep(file)
            "txt", "md" -> verifyTextDeep(file)
            else -> null
        }
    }

    private fun verifyEpubDeep(file: File): String? {
        return try {
            val header = ByteArray(4)
            FileInputStream(file).use { fis ->
                if (fis.read(header) < 2 || header[0] != 0x50.toByte() || header[1] != 0x4B.toByte()) {
                    return "EPUB ZIP 헤더 손상 (PK 시그니처 없음)"
                }
            }
            ZipFile(file).use { zip ->
                var hasStructure = false
                var entryCount = 0
                var checkedStreams = 0
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    entryCount++
                    val lower = e.name.lowercase(Locale.US)
                    val isCore = lower == "meta-inf/container.xml" || lower.endsWith(".opf") ||
                        lower.endsWith(".xhtml") || lower.endsWith(".html") || lower.endsWith(".htm")
                    if (isCore) {
                        hasStructure = true
                        if (!e.isDirectory && e.size > 0L && checkedStreams < 12) {
                            zip.getInputStream(e).use { ins ->
                                val buf = ByteArray(8192)
                                while (ins.read(buf) > 0) { /* verify deflate/CRC */ }
                            }
                            checkedStreams++
                        }
                    }
                }
                if (entryCount == 0) return "EPUB 내부 엔트리가 비어 있음"
                if (!hasStructure) return "EPUB 필수 구조(container.xml/OPF/HTML) 누락"
            }
            null
        } catch (t: Throwable) {
            "EPUB ZIP 손상: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun verifyPdfWithAndroidRenderer(sourceUri: String): Boolean {
        return runCatching {
            val pfd = if (sourceUri.startsWith("content://")) {
                context.contentResolver.openFileDescriptor(Uri.parse(sourceUri), "r")
            } else {
                val path = if (sourceUri.startsWith("file://")) Uri.parse(sourceUri).path else sourceUri
                if (!path.isNullOrBlank() && File(path).isFile) {
                    ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
                } else null
            } ?: return@runCatching false
            pfd.use { fd ->
                PdfRenderer(fd).use { renderer ->
                    renderer.pageCount > 0
                }
            }
        }.getOrDefault(false)
    }

    private fun verifyPdfDeep(file: File): String? {
        return try {
            val header = ByteArray(5)
            FileInputStream(file).use { fis ->
                if (fis.read(header) < 5 || String(header, Charsets.US_ASCII) != "%PDF-") {
                    return "PDF 헤더 손상 (%PDF- 시그니처 없음)"
                }
            }
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) return "PDF 페이지 수가 0임"
                }
            }
            null
        } catch (t: Throwable) {
            "PDF 손상: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun verifyTextDeep(file: File): String? {
        return try {
            val sample = ByteArray(minOf(file.length(), 8192L).toInt())
            FileInputStream(file).use { fis ->
                val n = fis.read(sample)
                if (n <= 0) return "텍스트 파일이 비어 있음"
                var nulCount = 0
                for (i in 0 until n) {
                    if (sample[i] == 0.toByte()) nulCount++
                }
                if (nulCount > n / 4) return "텍스트 파일 바이너리 손상 (NUL 바이트 과다)"
            }
            null
        } catch (t: Throwable) {
            "텍스트 읽기 오류: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    suspend fun scanAllBooks(): IntegrityScanState = withContext(Dispatchers.IO) {
        if (!opMutex.tryLock()) return@withContext _state.value
        try {
            val books = libraryRepository.getAllBooksSnapshot().filter { !it.sourceUri.isNullOrBlank() }
            val total = books.size
            if (total == 0) {
                val emptyState = IntegrityScanState(
                    isScanning = false,
                    hasCompletedScan = true,
                    totalBooks = 0,
                    checkedBooks = 0,
                    healthyBooks = 0,
                    currentMessage = "검사할 책 파일이 없습니다."
                )
                _state.value = emptyState
                return@withContext emptyState
            }

            _state.value = IntegrityScanState(
                isScanning = true,
                totalBooks = total,
                checkedBooks = 0,
                currentMessage = "서재 무결성 검사 시작 (${total}권)…"
            )

            val checked = AtomicInteger(0)
            val healthy = AtomicInteger(0)
            val issues = Collections.synchronizedList(mutableListOf<IntegrityIssue>())
            val scanLogs = Collections.synchronizedList(mutableListOf<String>())
            val bookById = books.associateBy { it.id }
            val missingBooksToRelink = mutableListOf<Pair<BookEntity, String>>()
            val healthyNeedHashIds = Collections.synchronizedList(mutableListOf<BookEntity>())

            // Rust + Rayon multi-threaded zero-copy batch verification (32 books/chunk to stay well below FD limits)
            val chunkSize = 32
            for (chunk in books.chunked(chunkSize)) {
                val nativeTasks = ArrayList<uniffi.rebook_core.NativeIntegrityTask>(chunk.size)
                val openFailedIds = HashMap<Long, String>()

                for (book in chunk) {
                    val src = book.sourceUri.orEmpty()
                    if (src.startsWith("content://")) {
                        val pfd = runCatching {
                            context.contentResolver.openFileDescriptor(Uri.parse(src), "r")
                        }.getOrNull()
                        if (pfd != null) {
                            nativeTasks.add(
                                uniffi.rebook_core.NativeIntegrityTask(
                                    bookId = book.id,
                                    fd = pfd.detachFd(),
                                    filePath = "",
                                    format = book.format
                                )
                            )
                        } else {
                            openFailedIds[book.id] = "원본 파일을 찾을 수 없거나 접근 권한이 없습니다"
                        }
                    } else {
                        val diskPath = if (src.startsWith("file://")) {
                            Uri.parse(src).path.orEmpty()
                        } else {
                            src
                        }
                        if (diskPath.isNotBlank() && File(diskPath).isFile) {
                            nativeTasks.add(
                                uniffi.rebook_core.NativeIntegrityTask(
                                    bookId = book.id,
                                    fd = -1,
                                    filePath = diskPath,
                                    format = book.format
                                )
                            )
                        } else {
                            openFailedIds[book.id] = "원본 파일이 삭제되었거나 이동되었습니다"
                        }
                    }
                }

                // Defer open failures for hash-based move detection & auto-relink!
                for ((bId, reason) in openFailedIds) {
                    val b = bookById[bId] ?: continue
                    missingBooksToRelink.add(b to reason)
                }

                // Execute Rayon all-core parallel verification in Rust native core
                if (nativeTasks.isNotEmpty()) {
                    val nativeResults = runCatching {
                        uniffi.rebook_core.verifyBooksBatchNative(nativeTasks)
                    }.getOrNull()

                    if (nativeResults != null) {
                        for (res in nativeResults) {
                            val b = bookById[res.bookId] ?: continue
                            var err = res.errorReason
                            // Secondary PdfRenderer cross-check prevents false-positive %%EOF errors on valid PDFs
                            if (err != null && b.format.equals("PDF", ignoreCase = true) && !b.sourceUri.isNullOrBlank()) {
                                val pdfOpensCleanly = verifyPdfWithAndroidRenderer(b.sourceUri)
                                if (pdfOpensCleanly) {
                                    err = null
                                }
                            }
                            if (err != null) {
                                issues.add(
                                    IntegrityIssue(
                                        bookId = b.id,
                                        title = b.title,
                                        format = b.format,
                                        folderPath = b.folderPath,
                                        fileName = resolveFileName(b),
                                        sourceUri = b.sourceUri.orEmpty(),
                                        expectedSize = b.fileSizeBytes,
                                        actualSize = res.actualSize.toLong(),
                                        reason = err
                                    )
                                )
                            } else {
                                healthy.incrementAndGet()
                                if (b.contentHash.isBlank() || b.quickHash.isBlank() ||
                                    (res.actualSize > 0UL && b.fileSizeBytes != res.actualSize.toLong())
                                ) {
                                    healthyNeedHashIds.add(b)
                                }
                            }
                        }
                    } else {
                        for (t in nativeTasks) {
                            if (t.fd >= 0) {
                                runCatching { ParcelFileDescriptor.adoptFd(t.fd).close() }
                            }
                        }
                        // Kotlin fallback only if native library failed to load
                        val sem = Semaphore(4)
                        coroutineScope {
                            chunk.filter { it.id !in openFailedIds }.map { book ->
                                async(Dispatchers.IO) {
                                    sem.withPermit {
                                        val src = book.sourceUri.orEmpty()
                                        val ext = book.format.lowercase(Locale.US)
                                        var tempCopy: File? = null
                                        try {
                                            val directFile: File? = when {
                                                src.startsWith("file://") -> Uri.parse(src).path?.let { File(it) }
                                                !src.startsWith("content://") -> File(src)
                                                else -> null
                                            }
                                            val (fileToCheck, openErr) = if (directFile != null) {
                                                if (directFile.isFile) directFile to null
                                                else null to "원본 파일이 삭제되었거나 이동되었습니다"
                                            } else {
                                                val pair = copyUriToTempFile(src, ext)
                                                tempCopy = pair.first
                                                pair
                                            }
                                            val actualSize = fileToCheck?.length() ?: 0L
                                            val errReason = openErr ?: verifyFileOnDisk(fileToCheck!!, ext)
                                            if (errReason != null) {
                                                issues.add(
                                                    IntegrityIssue(
                                                        bookId = book.id,
                                                        title = book.title,
                                                        format = book.format,
                                                        folderPath = book.folderPath,
                                                        fileName = resolveFileName(book),
                                                        sourceUri = src,
                                                        expectedSize = book.fileSizeBytes,
                                                        actualSize = actualSize,
                                                        reason = errReason
                                                    )
                                                )
                                            } else {
                                                healthy.incrementAndGet()
                                                if (book.contentHash.isBlank() || book.quickHash.isBlank()) {
                                                    healthyNeedHashIds.add(book)
                                                }
                                            }
                                        } finally {
                                            runCatching { tempCopy?.delete() }
                                        }
                                    }
                                }
                            }.awaitAll()
                        }
                    }
                }

                val done = checked.addAndGet(chunk.size)
                _state.value = _state.value.copy(
                    checkedBooks = done,
                    healthyBooks = healthy.get(),
                    currentMessage = "Rust 멀티스레드 검사 중 ($done / $total)…",
                    issues = issues.toList()
                )
            }

            // Phase 2: Attempt hash-based automatic relinking for any books whose URI failed to open (moved files!)
            var relinkedCount = 0
            if (missingBooksToRelink.isNotEmpty()) {
                _state.value = _state.value.copy(
                    currentMessage = "이동된 파일 해시 추적 및 자동 재연결 중 (${missingBooksToRelink.size}건)…"
                )
                val candidateFiles = collectAllAccessibleBookCandidates()
                val alreadyBoundUris = books
                    .filter { b -> missingBooksToRelink.none { it.first.id == b.id } }
                    .mapNotNull { it.sourceUri }
                    .toHashSet()
                val freeCandidates = candidateFiles.filter { it.uri.toString() !in alreadyBoundUris }

                val (relinkedIds, _) = libraryRepository.relinkMissingBooksAgainstScanned(
                    missingBooks = missingBooksToRelink.map { it.first },
                    candidates = freeCandidates
                )

                if (relinkedIds.isNotEmpty()) {
                    val refreshedById = libraryRepository.getAllBooksSnapshot().associateBy { it.id }
                    val relinkedBooks = relinkedIds.mapNotNull { refreshedById[it] }
                    val verifyTasks = ArrayList<uniffi.rebook_core.NativeIntegrityTask>(relinkedBooks.size)
                    for (rb in relinkedBooks) {
                        val src = rb.sourceUri.orEmpty()
                        if (src.startsWith("content://")) {
                            val pfd = runCatching { context.contentResolver.openFileDescriptor(Uri.parse(src), "r") }.getOrNull()
                            if (pfd != null) {
                                verifyTasks.add(
                                    uniffi.rebook_core.NativeIntegrityTask(
                                        bookId = rb.id,
                                        fd = pfd.detachFd(),
                                        filePath = "",
                                        format = rb.format
                                    )
                                )
                            }
                        } else {
                            val p = if (src.startsWith("file://")) Uri.parse(src).path.orEmpty() else src
                            if (p.isNotBlank() && File(p).isFile) {
                                verifyTasks.add(
                                    uniffi.rebook_core.NativeIntegrityTask(
                                        bookId = rb.id,
                                        fd = -1,
                                        filePath = p,
                                        format = rb.format
                                    )
                                )
                            }
                        }
                    }

                    val relinkVerifyErrById = HashMap<Long, Pair<Long, String?>>()
                    if (verifyTasks.isNotEmpty()) {
                        val nativeRes = runCatching {
                            uniffi.rebook_core.verifyBooksBatchNative(verifyTasks)
                        }.getOrNull()
                        if (nativeRes != null) {
                            for (r in nativeRes) {
                                val rb = refreshedById[r.bookId]
                                var err = r.errorReason
                                if (err != null && rb != null && rb.format.equals("PDF", ignoreCase = true) && !rb.sourceUri.isNullOrBlank()) {
                                    if (verifyPdfWithAndroidRenderer(rb.sourceUri)) err = null
                                }
                                relinkVerifyErrById[r.bookId] = r.actualSize.toLong() to err
                            }
                        } else {
                            for (t in verifyTasks) {
                                if (t.fd >= 0) runCatching { ParcelFileDescriptor.adoptFd(t.fd).close() }
                            }
                        }
                    }

                    for (rb in relinkedBooks) {
                        val oldBook = bookById[rb.id]
                        val oldFolder = oldBook?.folderPath?.ifBlank { "(루트)" } ?: "(루트)"
                        val newFolder = rb.folderPath.ifBlank { "(루트)" }
                        val vResult = relinkVerifyErrById[rb.id]
                        if (vResult == null || vResult.second == null) {
                            relinkedCount++
                            healthy.incrementAndGet()
                            scanLogs.add("[위치 자동 재연결] ${rb.title} ($oldFolder → $newFolder)")
                        } else {
                            issues.add(
                                IntegrityIssue(
                                    bookId = rb.id,
                                    title = rb.title,
                                    format = rb.format,
                                    folderPath = rb.folderPath,
                                    fileName = resolveFileName(rb),
                                    sourceUri = rb.sourceUri.orEmpty(),
                                    expectedSize = rb.fileSizeBytes,
                                    actualSize = vResult.first,
                                    reason = vResult.second!!
                                )
                            )
                        }
                    }
                }

                // Only truly missing books (not found anywhere by hash) become issues
                for ((b, reason) in missingBooksToRelink) {
                    if (b.id !in relinkedIds) {
                        issues.add(
                            IntegrityIssue(
                                bookId = b.id,
                                title = b.title,
                                format = b.format,
                                folderPath = b.folderPath,
                                fileName = resolveFileName(b),
                                sourceUri = b.sourceUri.orEmpty(),
                                expectedSize = b.fileSizeBytes,
                                actualSize = 0L,
                                reason = reason
                            )
                        )
                    }
                }
            }

            // Phase 3: Populate embedded SHA-256 hash DB for any healthy books still missing hashes (parallel Rust)
            if (healthyNeedHashIds.isNotEmpty()) {
                val hashWorkers = runCatching { sftpConfigRepository.getConfig().parallelWorkers }.getOrDefault(4).coerceIn(1, 6)
                _state.value = _state.value.copy(
                    currentMessage = "Rust 병렬 책 해시 DB 인덱싱 중 (0/${healthyNeedHashIds.size} · ${hashWorkers}워커)…"
                )
                runCatching {
                    libraryRepository.ensureBooksHashed(
                        books = healthyNeedHashIds.toList(),
                        computeFullHash = true,
                        workers = hashWorkers
                    ) { done, tot ->
                        _state.value = _state.value.copy(
                            currentMessage = "Rust 병렬 책 해시 DB 인덱싱 중 ($done/$tot · ${hashWorkers}워커)…"
                        )
                    }
                }
            }

            val finalIssues = issues.sortedBy { it.title.lowercase(Locale.US) }
            val relinkSuffix = if (relinkedCount > 0) " · 위치 재연결 ${relinkedCount}권" else ""
            val finalState = IntegrityScanState(
                isScanning = false,
                hasCompletedScan = true,
                totalBooks = total,
                checkedBooks = total,
                healthyBooks = healthy.get(),
                relinkedBooks = relinkedCount,
                repairedBooks = 0,
                currentMessage = if (finalIssues.isEmpty()) {
                    "검사 완료: 전체 ${total}권 모두 정상입니다.$relinkSuffix"
                } else {
                    "검사 완료: 정상 ${healthy.get()}권$relinkSuffix · 손상 ${finalIssues.size}권 발견"
                },
                issues = finalIssues,
                repairLogs = scanLogs.toList()
            )
            _state.value = finalState
            finalState
        } finally {
            opMutex.unlock()
        }
    }

    private suspend fun collectAllAccessibleBookCandidates(): List<ScannedBookFile> {
        val candidates = mutableListOf<ScannedBookFile>()
        val seenUris = hashSetOf<String>()

        val treeUris = linkedSetOf<Uri>()
        val (prefMainUri, _) = runCatching { preferencesRepository.getMainLibraryFolder() }.getOrDefault("" to "")
        val sftpCfg = runCatching { sftpConfigRepository.getConfig() }.getOrNull()
        val canonicalMainUri = prefMainUri.ifBlank { sftpCfg?.localTreeUri.orEmpty() }
        if (canonicalMainUri.isNotBlank()) {
            runCatching { treeUris.add(Uri.parse(canonicalMainUri)) }
        } else {
            runCatching {
                context.contentResolver.persistedUriPermissions
                    .filter { it.isReadPermission && it.uri.toString().contains("/tree/") }
                    .forEach { treeUris.add(it.uri) }
            }
        }

        for (treeUri in treeUris) {
            runCatching { SafFolderScanner.scanTree(context, treeUri, includeRootNameInPath = false) }
                .getOrDefault(emptyList())
                .forEach { sf ->
                    if (seenUris.add(sf.uri.toString())) {
                        candidates.add(sf)
                    }
                }
        }

        // Also scan internal app sftp_library directory
        val internalRoot = File(context.filesDir, "sftp_library")
        if (internalRoot.exists()) {
            fun walk(dir: File, relFolder: String) {
                val children = dir.listFiles() ?: return
                for (f in children) {
                    val name = f.name
                    if (name.startsWith(".") || name.endsWith(".part") || name.endsWith(".tmp")) continue
                    if (f.isDirectory) {
                        val next = if (relFolder.isEmpty()) name else "$relFolder/$name"
                        walk(f, next)
                    } else if (f.isFile && f.length() > 0L) {
                        val fmt = when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
                            "epub" -> BookFormat.EPUB
                            "pdf" -> BookFormat.PDF
                            "md", "markdown" -> BookFormat.MD
                            "txt" -> BookFormat.TXT
                            else -> null
                        } ?: continue
                        val uri = Uri.fromFile(f)
                        if (seenUris.add(uri.toString())) {
                            candidates.add(
                                ScannedBookFile(
                                    uri = uri,
                                    displayName = name,
                                    sizeBytes = f.length(),
                                    format = fmt,
                                    folderName = relFolder.substringAfterLast('/').ifBlank { "Library" },
                                    relativeFolderPath = relFolder
                                )
                            )
                        }
                    }
                }
            }
            walk(internalRoot, "")
        }

        return candidates
    }

    /**
     * Attempts to restore corrupted books:
     * 1) If SFTP is configured, looks up a healthy matching file on SFTP, verifies it, and restores it.
     * 2) Otherwise (for partially damaged EPUBs), attempts offline ZIP stream salvage & repack.
     */
    suspend fun repairIssues(): IntegrityScanState = withContext(Dispatchers.IO) {
        if (!opMutex.tryLock()) return@withContext _state.value
        val cur = _state.value
        if (cur.issues.isEmpty()) {
            opMutex.unlock()
            return@withContext cur
        }

        var sftpSession: Session? = null
        var sftpChannel: ChannelSftp? = null
        try {
            _state.value = cur.copy(
                isRepairing = true,
                currentMessage = "손상 파일 복원 준비 중 (${cur.issues.size}건)…"
            )

            // 1) Optionally connect to SFTP server to index healthy remote backups
            val sftpConfig = sftpConfigRepository.getConfig()
            val (prefMainUri, _) = runCatching { preferencesRepository.getMainLibraryFolder() }.getOrDefault("" to "")
            val effectiveMainTreeUri = prefMainUri.ifBlank { sftpConfig.localTreeUri }
            val remoteByFileName = HashMap<String, String>()
            if (sftpConfig.isConfigured) {
                runCatching {
                    _state.value = _state.value.copy(currentMessage = "SFTP 서버에서 정상 원본 검색 중…")
                    val jsch = JSch()
                    if (sftpConfig.usePrivateKey && sftpConfig.privateKeyPem.isNotBlank()) {
                        val keyBytes = sftpConfig.privateKeyPem.trim().toByteArray(Charsets.UTF_8)
                        val passBytes = if (sftpConfig.privateKeyPassphrase.isNotEmpty()) {
                            sftpConfig.privateKeyPassphrase.toByteArray(Charsets.UTF_8)
                        } else null
                        jsch.addIdentity("rebook-repair-key", keyBytes, null, passBytes)
                    }
                    val sess = jsch.getSession(
                        sftpConfig.username.trim(),
                        sftpConfig.host.trim(),
                        sftpConfig.port.coerceIn(1, 65535)
                    )
                    if (!sftpConfig.usePrivateKey) sess.setPassword(sftpConfig.password)
                    sess.setConfig(Properties().apply {
                        put("StrictHostKeyChecking", "no")
                    })
                    sess.connect(12_000)
                    val ch = sess.openChannel("sftp") as ChannelSftp
                    ch.connect(12_000)
                    sftpSession = sess
                    sftpChannel = ch

                    val root = "/" + sftpConfig.remotePath.trim().replace('\\', '/').trim('/')
                    indexRemoteFiles(ch, if (root == "/") "/" else root, remoteByFileName)
                }
            }

            val remainingIssues = mutableListOf<IntegrityIssue>()
            val logs = mutableListOf<String>()
            var repairedCount = cur.repairedBooks

            cur.issues.forEachIndexed { idx, issue ->
                _state.value = _state.value.copy(
                    currentMessage = "복원 시도 (${idx + 1}/${cur.issues.size}): ${issue.title}"
                )

                var restored = false

                // Strategy A: Restore from verified healthy SFTP server copy
                val remotePath = remoteByFileName[issue.fileName.lowercase(Locale.US)]
                val ch = sftpChannel
                if (ch != null && remotePath != null) {
                    val dlTmp = File.createTempFile("rebook_restore_", ".part", stagingDir())
                    try {
                        BufferedOutputStream(FileOutputStream(dlTmp), IO_BUFFER).use { bos ->
                            ch.get(remotePath, bos)
                        }
                        val checkErr = verifyFileOnDisk(dlTmp, issue.format)
                        if (checkErr == null) {
                            val newUri = writeRestoredBytesToTarget(issue, dlTmp, effectiveMainTreeUri)
                            if (newUri != null) {
                                libraryRepository.updateRestoredBookFile(
                                    bookId = issue.bookId,
                                    newSourceUri = newUri.toString(),
                                    newFileSizeBytes = dlTmp.length()
                                )
                                // Clear unpacked EPUB web cache so fresh restored content renders immediately
                                runCatching {
                                    File(context.cacheDir, "epub_web_cache/book_${issue.bookId}").deleteRecursively()
                                }
                                restored = true
                                repairedCount++
                                logs.add("[SFTP 복원 성공] ${issue.title} (${issue.fileName})")
                            }
                        } else {
                            logs.add("[SFTP 원본도 손상] ${issue.fileName}: $checkErr")
                        }
                    } catch (t: Throwable) {
                        logs.add("[SFTP 복원 실패] ${issue.fileName}: ${t.message}")
                    } finally {
                        runCatching { dlTmp.delete() }
                    }
                }

                // Strategy B: Offline EPUB ZIP salvage/repack fallback
                if (!restored && issue.format.equals("EPUB", ignoreCase = true) && issue.actualSize > 0L) {
                    val salvaged = trySalvageEpub(issue)
                    if (salvaged != null) {
                        try {
                            val newUri = writeRestoredBytesToTarget(issue, salvaged, effectiveMainTreeUri)
                            if (newUri != null) {
                                libraryRepository.updateRestoredBookFile(
                                    bookId = issue.bookId,
                                    newSourceUri = newUri.toString(),
                                    newFileSizeBytes = salvaged.length()
                                )
                                runCatching {
                                    File(context.cacheDir, "epub_web_cache/book_${issue.bookId}").deleteRecursively()
                                }
                                restored = true
                                repairedCount++
                                logs.add("[ZIP 구조 복구 성공] ${issue.title} (${issue.fileName})")
                            }
                        } finally {
                            runCatching { salvaged.delete() }
                        }
                    }
                }

                if (!restored) {
                    remainingIssues.add(issue)
                }
            }

            val updated = _state.value.copy(
                isRepairing = false,
                healthyBooks = cur.totalBooks - remainingIssues.size,
                repairedBooks = repairedCount,
                issues = remainingIssues,
                repairLogs = cur.repairLogs + logs,
                currentMessage = if (remainingIssues.isEmpty()) {
                    "복원 완료: 모든 손상 파일이 정상 복구되었습니다!"
                } else {
                    "복원 완료: ${repairedCount - cur.repairedBooks}권 복구 · ${remainingIssues.size}권 복구 불가"
                }
            )
            _state.value = updated
            updated
        } finally {
            runCatching { sftpChannel?.disconnect() }
            runCatching { sftpSession?.disconnect() }
            opMutex.unlock()
        }
    }

    private fun indexRemoteFiles(sftp: ChannelSftp, dir: String, out: MutableMap<String, String>) {
        val entries = runCatching { sftp.ls(dir) }.getOrNull() ?: return
        for (obj in entries) {
            val e = obj as? ChannelSftp.LsEntry ?: continue
            val name = e.filename ?: continue
            if (name == "." || name == ".." || name.startsWith(".") || name.endsWith(".part")) continue
            val attrs = e.attrs ?: continue
            val full = if (dir == "/") "/$name" else "${dir.trimEnd('/')}/$name"
            if (attrs.isDir) {
                indexRemoteFiles(sftp, full, out)
            } else if (!attrs.isLink && attrs.size > 0L) {
                out.putIfAbsent(name.lowercase(Locale.US), full)
            }
        }
    }

    private fun trySalvageEpub(issue: IntegrityIssue): File? {
        val (srcCopy, _) = copyUriToTempFile(issue.sourceUri, "epub")
        if (srcCopy == null) return null
        val outFile = File.createTempFile("rebook_salvage_", ".epub", stagingDir())
        return try {
            // Fast path: native Rust ZIP salvage/repack
            val nativeOk = runCatching {
                uniffi.rebook_core.salvageEpubNative(srcCopy.absolutePath, outFile.absolutePath)
            }.getOrDefault(false)
            if (nativeOk && outFile.isFile && outFile.length() > 0L) {
                return outFile
            }
            var salvagedEntries = 0
            ZipInputStream(BufferedInputStream(FileInputStream(srcCopy), IO_BUFFER)).use { zis ->
                ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER)).use { zos ->
                    val seen = HashSet<String>()
                    while (true) {
                        val entry = runCatching { zis.nextEntry }.getOrNull() ?: break
                        val name = entry.name ?: continue
                        if (!seen.add(name)) continue
                        try {
                            val data = zis.readBytes()
                            zos.putNextEntry(ZipEntry(name))
                            zos.write(data)
                            zos.closeEntry()
                            salvagedEntries++
                        } catch (_: Throwable) {
                            // Skip only the unreadable entry and salvage the rest
                        }
                    }
                }
            }
            if (salvagedEntries > 0 && verifyEpubDeep(outFile) == null) {
                outFile
            } else {
                outFile.delete()
                null
            }
        } catch (_: Throwable) {
            runCatching { outFile.delete() }
            null
        } finally {
            runCatching { srcCopy.delete() }
        }
    }

    private fun writeRestoredBytesToTarget(
        issue: IntegrityIssue,
        healthyFile: File,
        mainTreeUri: String
    ): Uri? {
        val src = issue.sourceUri
        // 1) Overwrite existing content:// URI if writable
        if (src.startsWith("content://")) {
            val uri = Uri.parse(src)
            val wrote = runCatching {
                context.contentResolver.openOutputStream(uri, "wt")?.use { os ->
                    BufferedOutputStream(os, IO_BUFFER).use { bos ->
                        BufferedInputStream(FileInputStream(healthyFile), IO_BUFFER).use { bis ->
                            bis.copyTo(bos, IO_BUFFER)
                        }
                        bos.flush()
                    }
                } != null
            }.getOrDefault(false)
            if (wrote) return uri
        }

        // 2) Overwrite existing file:// path if writable
        if (src.startsWith("file://")) {
            val p = Uri.parse(src).path
            if (!p.isNullOrBlank()) {
                val dest = File(p)
                dest.parentFile?.mkdirs()
                val wrote = runCatching {
                    BufferedInputStream(FileInputStream(healthyFile), IO_BUFFER).use { bis ->
                        BufferedOutputStream(FileOutputStream(dest), IO_BUFFER).use { bos ->
                            bis.copyTo(bos, IO_BUFFER)
                        }
                    }
                    true
                }.getOrDefault(false)
                if (wrote) return Uri.fromFile(dest)
            }
        }

        // 3) Fallback: write to the exact matching subfolder inside Main Library SAF folder
        if (mainTreeUri.isNotBlank()) {
            val safRoot = runCatching {
                DocumentFile.fromTreeUri(context, Uri.parse(mainTreeUri))
            }.getOrNull()
            if (safRoot != null && safRoot.canWrite()) {
                var targetDir: DocumentFile = safRoot
                val cleanSub = issue.folderPath.trim('/')
                if (cleanSub.isNotEmpty() && !cleanSub.equals("Inbox", ignoreCase = true) && !cleanSub.equals("Library", ignoreCase = true)) {
                    for (seg in cleanSub.split('/').filter { it.isNotBlank() }) {
                        targetDir = targetDir.findFile(seg)?.takeIf { it.isDirectory }
                            ?: targetDir.createDirectory(seg)
                            ?: targetDir
                    }
                }
                val mime = when (issue.format.lowercase(Locale.US)) {
                    "epub" -> "application/epub+zip"
                    "pdf" -> "application/pdf"
                    "md" -> "text/markdown"
                    else -> "text/plain"
                }
                val doc = targetDir.findFile(issue.fileName) ?: targetDir.createFile(mime, issue.fileName)
                if (doc != null) {
                    val wrote = runCatching {
                        context.contentResolver.openOutputStream(doc.uri, "wt")?.use { os ->
                            BufferedOutputStream(os, IO_BUFFER).use { bos ->
                                BufferedInputStream(FileInputStream(healthyFile), IO_BUFFER).use { bis ->
                                    bis.copyTo(bos, IO_BUFFER)
                                }
                            }
                        } != null
                    }.getOrDefault(false)
                    if (wrote) return doc.uri
                }
            }
        }

        // 4) Final fallback: save into matching subfolder inside app internal sftp_library directory
        val baseDir = File(context.filesDir, "sftp_library").apply { mkdirs() }
        val cleanSub = issue.folderPath.trim('/')
        val destDir = if (cleanSub.isNotEmpty() && !cleanSub.equals("Inbox", ignoreCase = true) && !cleanSub.equals("Library", ignoreCase = true)) {
            File(baseDir, cleanSub).apply { mkdirs() }
        } else baseDir
        val dest = File(destDir, issue.fileName)
        return runCatching {
            BufferedInputStream(FileInputStream(healthyFile), IO_BUFFER).use { bis ->
                BufferedOutputStream(FileOutputStream(dest), IO_BUFFER).use { bos ->
                    bis.copyTo(bos, IO_BUFFER)
                }
            }
            Uri.fromFile(dest)
        }.getOrNull()
    }
}
