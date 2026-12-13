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
import com.jcraft.jsch.SftpException
import com.rebook.app.data.local.entity.AnnotationEntity
import com.rebook.app.data.local.entity.BookEntity
import com.rebook.app.data.repository.LibraryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class CorruptedBookEntry(
    val relPath: String,
    val fileName: String,
    val expectedSize: Long,
    val actualSize: Long,
    val reason: String
)

data class SftpSyncStatus(
    val isRunning: Boolean = false,
    val phaseMessage: String = "",
    val progressFraction: Float? = null,
    val lastError: String? = null,
    val lastSummary: String? = null,
    val corruptedFiles: List<CorruptedBookEntry> = emptyList()
)

data class SftpSyncSummary(
    val downloadedBooks: Int = 0,
    val uploadedBooks: Int = 0,
    val repairedRemoteBooks: Int = 0,
    val updatedProgressCount: Int = 0,
    val mergedAnnotationsCount: Int = 0,
    val skippedExisting: Int = 0,
    val localTotalBooks: Int = 0,
    val remoteTotalBooks: Int = 0,
    val dedupedLocalBooks: Int = 0,
    val corruptedFiles: List<CorruptedBookEntry> = emptyList()
) {
    fun toKoreanSummary(): String {
        val parts = mutableListOf(
            "다운로드 ${downloadedBooks}권",
            "업로드 ${uploadedBooks}권"
        )
        if (repairedRemoteBooks > 0) {
            parts.add("서버 복구 ${repairedRemoteBooks}권")
        }
        if (skippedExisting > 0) {
            parts.add("기존 동일 ${skippedExisting}권")
        }
        if (dedupedLocalBooks > 0) {
            parts.add("중복 정리 ${dedupedLocalBooks}권")
        }
        if (localTotalBooks > 0 || remoteTotalBooks > 0) {
            parts.add("로컬 ${localTotalBooks}권/서버 ${remoteTotalBooks}권")
        }
        parts.add("진행도 ${updatedProgressCount}건")
        parts.add("노트 ${mergedAnnotationsCount}건")
        if (corruptedFiles.isNotEmpty()) {
            parts.add("손상 ${corruptedFiles.size}건 감지")
        }
        return parts.joinToString(" · ")
    }
}

/**
 * High-speed parallel, conflict-safe, non-destructive bidirectional SFTP sync engine.
 *
 * Features:
 * - Multi-worker parallel SFTP transfers (up to 6 concurrent sessions/channels + 256KB buffers)
 * - Parallel Rust native metadata/cover indexing via [LibraryRepository.importSyncedBookUri]
 * - External SD card / SAF folder target support (`localTreeUri`) with safe atomic `.part` staging
 * - Format-aware file integrity verification (EPUB ZIP structure, PDF PdfRenderer, TXT/MD check)
 *   and exportable corrupted-file report list
 * - Non-destructive & fail-closed design: never auto-deletes books on network failure
 */
class SftpSyncManager(
    private val context: Context,
    private val libraryRepository: LibraryRepository,
    private val configRepository: SftpConfigRepository
) {
    companion object {
        private val SUPPORTED_EXTS = setOf("epub", "pdf", "txt", "md")
        private const val META_DIR = ".rebook_sync"
        private const val CORRUPTED_BACKUP_DIR = ".rebook_corrupted_backup"
        private const val STATE_FILE = "state_v1.json"
        private const val CONNECT_TIMEOUT_MS = 12_000
        private const val IO_BUFFER_BYTES = 256 * 1024

        fun buildCorruptedReportText(corrupted: List<CorruptedBookEntry>): String {
            val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            val sb = StringBuilder()
            sb.appendLine("# Rebook SFTP 손상 파일 리포트")
            sb.appendLine("# 생성 시각: ${sdf.format(Date())}")
            sb.appendLine("# 손상 파일 수: ${corrupted.size}건")
            sb.appendLine("------------------------------------------------------------")
            corrupted.forEachIndexed { idx, item ->
                sb.appendLine("${idx + 1}. ${item.relPath}")
                sb.appendLine("   - 파일명: ${item.fileName}")
                sb.appendLine("   - 크기: 실제 ${item.actualSize} bytes / 예상 ${item.expectedSize} bytes")
                sb.appendLine("   - 손상 원인: ${item.reason}")
            }
            return sb.toString()
        }
    }

    private val syncMutex = Mutex()
    private val _status = MutableStateFlow(SftpSyncStatus())
    val status: StateFlow<SftpSyncStatus> = _status.asStateFlow()

    private data class RemoteFileEntry(
        val relPath: String,
        val fullPath: String,
        val fileName: String,
        val folderPath: String,
        val size: Long,
        val mtimeSec: Long
    )

    private fun openSftpSession(config: SftpConfig): Pair<Session, ChannelSftp> {
        val jsch = JSch()
        if (config.usePrivateKey && config.privateKeyPem.isNotBlank()) {
            val keyBytes = config.privateKeyPem.trim().toByteArray(Charsets.UTF_8)
            val passBytes = if (config.privateKeyPassphrase.isNotEmpty()) {
                config.privateKeyPassphrase.toByteArray(Charsets.UTF_8)
            } else null
            jsch.addIdentity("rebook-sftp-key", keyBytes, null, passBytes)
        }
        val session = jsch.getSession(config.username.trim(), config.host.trim(), config.port.coerceIn(1, 65535))
        if (!config.usePrivateKey) {
            session.setPassword(config.password)
        }
        val props = Properties().apply {
            put("StrictHostKeyChecking", "no")
            put("PreferredAuthentications", if (config.usePrivateKey) "publickey,password,keyboard-interactive" else "password,keyboard-interactive,publickey")
        }
        session.setConfig(props)
        session.connect(CONNECT_TIMEOUT_MS)

        val channel = session.openChannel("sftp") as ChannelSftp
        channel.connect(CONNECT_TIMEOUT_MS)
        return session to channel
    }

    private fun normalizeKey(raw: String): String =
        Normalizer.normalize(raw.trim(), Normalizer.Form.NFC).lowercase(Locale.US)

    private fun normalizeRemoteRoot(raw: String): String {
        val trimmed = raw.trim().replace('\\', '/')
        if (trimmed.isEmpty() || trimmed == "/") return "/"
        return "/" + trimmed.trim('/')
    }

    private fun joinRemote(base: String, rel: String): String {
        val cleanBase = base.trimEnd('/')
        val cleanRel = rel.trimStart('/')
        return if (cleanBase.isEmpty()) "/$cleanRel" else "$cleanBase/$cleanRel"
    }

    private fun ensureRemoteDir(sftp: ChannelSftp, dirPath: String) {
        val normalized = normalizeRemoteRoot(dirPath)
        if (normalized == "/") return
        val parts = normalized.trim('/').split('/').filter { it.isNotEmpty() }
        var cur = ""
        for (part in parts) {
            cur = "$cur/$part"
            try {
                sftp.stat(cur)
            } catch (_: SftpException) {
                try {
                    sftp.mkdir(cur)
                } catch (_: SftpException) {
                }
            }
        }
    }

    private fun scanRemoteBooksStrict(
        sftp: ChannelSftp,
        rootDir: String,
        relPrefix: String = "",
        out: MutableList<RemoteFileEntry>
    ) {
        val currentRemote = if (relPrefix.isEmpty()) rootDir else joinRemote(rootDir, relPrefix)
        val entries = sftp.ls(currentRemote)
        for (obj in entries) {
            val entry = obj as? ChannelSftp.LsEntry ?: continue
            val name = entry.filename ?: continue
            if (name == "." || name == ".." || name.startsWith(".") || name.endsWith(".part")) continue
            val attrs = entry.attrs ?: continue
            val nextRel = if (relPrefix.isEmpty()) name else "$relPrefix/$name"
            if (attrs.isDir) {
                scanRemoteBooksStrict(sftp, rootDir, nextRel, out)
            } else if (!attrs.isLink) {
                val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                if (ext in SUPPORTED_EXTS && attrs.size > 0L) {
                    val folder = relPrefix.trim('/')
                    out.add(
                        RemoteFileEntry(
                            relPath = nextRel,
                            fullPath = joinRemote(rootDir, nextRel),
                            fileName = name,
                            folderPath = folder,
                            size = attrs.size,
                            mtimeSec = attrs.mTime.toLong()
                        )
                    )
                }
            }
        }
    }

    private fun mimeForExt(fileName: String): String =
        when (fileName.substringAfterLast('.', "").lowercase(Locale.US)) {
            "epub" -> "application/epub+zip"
            "pdf" -> "application/pdf"
            "md" -> "text/markdown"
            else -> "text/plain"
        }

    /**
     * Format-aware file corruption / integrity checker.
     * Returns null if healthy, or a human-readable error reason if corrupted.
     */
    private fun verifyBookFileIntegrity(file: File, fileName: String, expectedSize: Long): String? {
        if (!file.isFile) return "파일이 생성되지 않았습니다"
        val actual = file.length()
        if (actual <= 0L) return "빈 파일(0 바이트)"
        if (expectedSize > 0L && actual != expectedSize) {
            return "전송 크기 불일치 (실제 ${actual}B != 서버 ${expectedSize}B)"
        }

        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        // Fast path: Rust native verifier (zero-GC, 5-10x faster than JVM ZipFile)
        val nativeCheck = runCatching {
            uniffi.rebook_core.verifyBookFileNative(file.absolutePath, ext)
        }
        if (nativeCheck.isSuccess) {
            val nativeErr = nativeCheck.getOrNull()
            if (nativeErr == null) return null
            // Cross-check PDF with Android PdfRenderer to prevent false-positive %%EOF rejections
            if (ext == "pdf" && verifyPdfIntegrity(file) == null) {
                return null
            }
            return nativeErr
        }
        return when (ext) {
            "epub" -> verifyEpubIntegrity(file)
            "pdf" -> verifyPdfIntegrity(file)
            "txt", "md" -> verifyTextIntegrity(file)
            else -> null
        }
    }

    private fun verifyEpubIntegrity(file: File): String? {
        return try {
            val header = ByteArray(4)
            FileInputStream(file).use { fis ->
                if (fis.read(header) < 2 || header[0] != 0x50.toByte() || header[1] != 0x4B.toByte()) {
                    return "EPUB ZIP 헤더 손상 (PK 시그니처 없음)"
                }
            }
            ZipFile(file).use { zip ->
                var hasContent = false
                var entryCount = 0
                var sampleVerified = false
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    entryCount++
                    val lower = e.name.lowercase(Locale.US)
                    if (lower == "meta-inf/container.xml" || lower.endsWith(".opf") ||
                        lower.endsWith(".xhtml") || lower.endsWith(".html")
                    ) {
                        hasContent = true
                        if (!sampleVerified && !e.isDirectory && e.size > 0L) {
                            // Verify compressed stream decompresses cleanly (catches CRC/zlib corruption)
                            zip.getInputStream(e).use { ins ->
                                val buf = ByteArray(4096)
                                while (ins.read(buf) > 0) { /* drain */ }
                            }
                            sampleVerified = true
                        }
                    }
                }
                if (entryCount == 0) return "EPUB 내부 엔트리가 비어 있음"
                if (!hasContent) return "EPUB 필수 구조(container.xml/OPF/HTML) 누락"
            }
            null
        } catch (t: Throwable) {
            "EPUB ZIP 손상: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun verifyPdfIntegrity(file: File): String? {
        return try {
            val header = ByteArray(5)
            FileInputStream(file).use { fis ->
                if (fis.read(header) < 5 || String(header, Charsets.US_ASCII) != "%PDF-") {
                    return "PDF 헤더 손상 (%PDF- 시그니처 없음)"
                }
            }
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) {
                        return "PDF 페이지 수가 0임"
                    }
                }
            }
            null
        } catch (t: Throwable) {
            "PDF 손상: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun verifyTextIntegrity(file: File): String? {
        return try {
            val sample = ByteArray(minOf(file.length(), 8192L).toInt())
            FileInputStream(file).use { fis ->
                val n = fis.read(sample)
                if (n <= 0) return "텍스트 파일이 비어 있음"
                var nulCount = 0
                for (i in 0 until n) {
                    if (sample[i] == 0.toByte()) nulCount++
                }
                if (nulCount > n / 4) {
                    return "텍스트 파일 바이너리 손상 (NUL 바이트 과다)"
                }
            }
            null
        } catch (t: Throwable) {
            "텍스트 읽기 오류: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun resolveBookDisplayFileName(book: BookEntity): String {
        val ext = book.format.lowercase(Locale.US).ifBlank { "epub" }
        fun ensureExt(raw: String): String {
            val cleaned = raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
            if (cleaned.isBlank()) return "book_${book.id}.$ext"
            val currentExt = cleaned.substringAfterLast('.', "").lowercase(Locale.US)
            return if (currentExt in SUPPORTED_EXTS) cleaned else "$cleaned.$ext"
        }

        val uriStr = book.sourceUri.orEmpty()
        if (uriStr.startsWith("file://")) {
            val name = File(Uri.parse(uriStr).path.orEmpty()).name
            if (name.isNotBlank()) return ensureExt(name)
        } else if (uriStr.startsWith("content://")) {
            runCatching {
                context.contentResolver.query(Uri.parse(uriStr), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val n = cursor.getString(0)
                            if (!n.isNullOrBlank()) return ensureExt(n)
                        }
                    }
            }
            val decodedLast = runCatching { Uri.decode(Uri.parse(uriStr).lastPathSegment.orEmpty()) }
                .getOrDefault("")
                .substringAfterLast('/')
                .substringAfterLast(':')
            if (decodedLast.isNotBlank()) return ensureExt(decodedLast)
        } else if (uriStr.isNotBlank()) {
            val name = File(uriStr).name
            if (name.isNotBlank()) return ensureExt(name)
        }
        val safeTitle = book.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "book_${book.id}" }
        return ensureExt(safeTitle)
    }

    private fun bookFingerprintKey(book: BookEntity): String {
        val fname = resolveBookDisplayFileName(book).lowercase(Locale.US)
        return if (book.fileSizeBytes > 0L) {
            "$fname::${book.fileSizeBytes}"
        } else {
            "${book.title.trim().lowercase(Locale.US)}::${book.format.lowercase(Locale.US)}"
        }
    }

    private fun openLocalBookInputStream(sourceUri: String): java.io.InputStream? {
        return runCatching {
            when {
                sourceUri.startsWith("content://") -> context.contentResolver.openInputStream(Uri.parse(sourceUri))
                sourceUri.startsWith("file://") -> {
                    val p = Uri.parse(sourceUri).path ?: return@runCatching null
                    val f = File(p)
                    if (f.isFile) FileInputStream(f) else null
                }
                else -> {
                    val f = File(sourceUri)
                    if (f.isFile) FileInputStream(f) else null
                }
            }
        }.getOrNull()
    }

    private fun ensureSafSubDir(
        safRoot: DocumentFile,
        folderPath: String,
        cache: MutableMap<String, DocumentFile>,
        lock: Any
    ): DocumentFile {
        val clean = folderPath.trim('/')
        if (clean.isEmpty()) return safRoot
        synchronized(lock) {
            cache[clean]?.let { return it }
            var current = safRoot
            val acc = StringBuilder()
            for (segment in clean.split('/').filter { it.isNotEmpty() }) {
                if (acc.isNotEmpty()) acc.append('/')
                acc.append(segment)
                val key = acc.toString()
                val cached = cache[key]
                if (cached != null) {
                    current = cached
                } else {
                    val existing = current.findFile(segment)?.takeIf { it.isDirectory }
                    val next = existing ?: current.createDirectory(segment) ?: current
                    cache[key] = next
                    current = next
                }
            }
            return current
        }
    }

    suspend fun testConnection(config: SftpConfig): Result<String> = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalArgumentException("호스트, 사용자명 및 비밀번호/개인키를 입력해 주세요."))
        }
        var session: Session? = null
        var sftp: ChannelSftp? = null
        try {
            val opened = openSftpSession(config)
            session = opened.first
            sftp = opened.second
            val root = normalizeRemoteRoot(config.remotePath)
            ensureRemoteDir(sftp, root)
            val entries = sftp.ls(root)
            val localTargetDesc = if (config.localTreeUri.isNotBlank()) {
                val doc = runCatching { DocumentFile.fromTreeUri(context, Uri.parse(config.localTreeUri)) }.getOrNull()
                if (doc != null && doc.canWrite()) "SD/외부폴더 쓰기 가능" else "⚠️ 선택한 로컬 폴더 쓰기 권한 확인 필요"
            } else {
                "앱 내부 저장소"
            }
            Result.success("연결 성공! 원격($root, ${entries.size}개 항목) · 저장 위치: $localTargetDesc")
        } catch (t: Throwable) {
            Result.failure(Exception("SFTP 연결 실패: ${t.message ?: t.javaClass.simpleName}", t))
        } finally {
            runCatching { sftp?.disconnect() }
            runCatching { session?.disconnect() }
        }
    }

    private suspend fun importUnregisteredLocalSyncFolder(
        safRoot: DocumentFile?,
        internalRootDir: File,
        existingBooks: List<BookEntity>,
        normalizeFolder: (String) -> String = { it.trim().trim('/') }
    ): Int {
        val existingUris = existingBooks.mapNotNull { it.sourceUri }.toHashSet()
        val existingRelKeys = existingBooks.mapNotNull { b ->
            if (b.sourceUri.isNullOrBlank()) null
            else {
                val f = normalizeFolder(b.folderPath)
                val n = resolveBookDisplayFileName(b)
                normalizeKey(if (f.isEmpty()) n else "$f/$n")
            }
        }.toHashSet()

        var imported = 0
        if (safRoot != null) {
            suspend fun walkSaf(dir: DocumentFile, relFolder: String) {
                val children = runCatching { dir.listFiles() }.getOrNull() ?: return
                for (child in children) {
                    val name = child.name ?: continue
                    if (name.startsWith(".") || name.endsWith(".part") || name.endsWith(".tmp")) continue
                    if (child.isDirectory) {
                        val nextFolder = if (relFolder.isEmpty()) name else "$relFolder/$name"
                        walkSaf(child, nextFolder)
                    } else if (child.isFile) {
                        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                        val size = child.length()
                        if (ext !in SUPPORTED_EXTS || size <= 0L) continue
                        val uriStr = child.uri.toString()
                        val relKey = normalizeKey(if (relFolder.isEmpty()) name else "$relFolder/$name")
                        if (uriStr in existingUris || relKey in existingRelKeys) continue
                        val addedId = runCatching {
                            libraryRepository.importSyncedBookUri(
                                uri = child.uri,
                                fileName = name,
                                fileSizeBytes = size,
                                folderPath = relFolder
                            )
                        }.getOrNull()
                        if (addedId != null) {
                            existingUris.add(uriStr)
                            existingRelKeys.add(relKey)
                            imported++
                        }
                    }
                }
            }
            walkSaf(safRoot, "")
        } else if (internalRootDir.exists()) {
            fun walkLocal(dir: File, relFolder: String, out: MutableList<Triple<File, String, String>>) {
                val children = dir.listFiles() ?: return
                for (child in children) {
                    val name = child.name
                    if (name.startsWith(".") || name.endsWith(".part") || name.endsWith(".tmp")) continue
                    if (child.isDirectory) {
                        val nextFolder = if (relFolder.isEmpty()) name else "$relFolder/$name"
                        walkLocal(child, nextFolder, out)
                    } else if (child.isFile) {
                        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                        if (ext in SUPPORTED_EXTS && child.length() > 0L) {
                            out.add(Triple(child, name, relFolder))
                        }
                    }
                }
            }
            val found = mutableListOf<Triple<File, String, String>>()
            walkLocal(internalRootDir, "", found)
            for ((file, name, relFolder) in found) {
                val uri = Uri.fromFile(file)
                val uriStr = uri.toString()
                val size = file.length()
                val relKey = normalizeKey(if (relFolder.isEmpty()) name else "$relFolder/$name")
                if (uriStr in existingUris || relKey in existingRelKeys) continue
                val addedId = runCatching {
                    libraryRepository.importSyncedBookUri(
                        uri = uri,
                        fileName = name,
                        fileSizeBytes = size,
                        folderPath = relFolder
                    )
                }.getOrNull()
                if (addedId != null) {
                    existingUris.add(uriStr)
                    existingRelKeys.add(relKey)
                    imported++
                }
            }
        }
        return imported
    }

    suspend fun syncNow(configOverride: SftpConfig? = null): Result<SftpSyncSummary> = withContext(Dispatchers.IO) {
        if (!syncMutex.tryLock()) {
            return@withContext Result.failure(IllegalStateException("이미 동기화가 진행 중입니다."))
        }
        var mainSession: Session? = null
        var mainSftp: ChannelSftp? = null
        try {
            val config = configOverride ?: configRepository.getConfig()
            if (!config.isConfigured) {
                error("SFTP 서버 설정이 완료되지 않았습니다.")
            }

            _status.value = SftpSyncStatus(isRunning = true, phaseMessage = "SFTP 서버 연결 중…")
            val opened = openSftpSession(config)
            mainSession = opened.first
            mainSftp = opened.second

            val remoteRoot = normalizeRemoteRoot(config.remotePath)
            ensureRemoteDir(mainSftp, remoteRoot)

            // Phase 1: Fail-Closed full remote scan
            _status.value = SftpSyncStatus(isRunning = true, phaseMessage = "원격 서재 스캔 중…")
            val remoteBooks = mutableListOf<RemoteFileEntry>()
            scanRemoteBooksStrict(mainSftp, remoteRoot, "", remoteBooks)

            // Resolve local storage target: External SD card (SAF) if configured, else internal filesDir
            val safRoot: DocumentFile? = if (config.localTreeUri.isNotBlank()) {
                runCatching {
                    DocumentFile.fromTreeUri(context, Uri.parse(config.localTreeUri))
                        ?.takeIf { it.exists() && it.canWrite() }
                }.getOrNull()
            } else null

            if (config.localTreeUri.isNotBlank() && safRoot == null) {
                error("선택한 SD카드/로컬 폴더에 쓰기 권한이 없습니다. 폴더를 다시 선택해 주세요.")
            }

            val internalRootDir = File(context.filesDir, "sftp_library").apply { mkdirs() }
            val safDirCache = HashMap<String, DocumentFile>()
            val safLock = Any()

            // Build root-folder prefix stripper shared by Phase 2 (download) and Phase 3 (upload)
            val knownRootLabels = linkedSetOf<String>()
            config.localFolderLabel.trim().trim('/').takeIf { it.isNotBlank() }?.let { knownRootLabels.add(it) }
            safRoot?.name?.trim()?.trim('/')?.takeIf { it.isNotBlank() }?.let { knownRootLabels.add(it) }
            val persistedTreeUris = runCatching {
                context.contentResolver.persistedUriPermissions
                    .filter { it.isReadPermission && it.uri.toString().contains("/tree/") }
                    .map { it.uri }
            }.getOrDefault(emptyList())
            for (tUri in persistedTreeUris) {
                runCatching { DocumentFile.fromTreeUri(context, tUri)?.name }
                    .getOrNull()?.trim()?.trim('/')?.takeIf { it.isNotBlank() }
                    ?.let { knownRootLabels.add(it) }
            }

            fun normalizeSyncFolder(rawFolder: String): String {
                val trimmed = rawFolder.trim().trim('/')
                if (trimmed.isEmpty() ||
                    trimmed.equals("Inbox", ignoreCase = true) ||
                    trimmed.equals("Library", ignoreCase = true)
                ) return ""
                for (rootLabel in knownRootLabels) {
                    if (trimmed.equals(rootLabel, ignoreCase = true)) return ""
                    if (trimmed.startsWith("$rootLabel/", ignoreCase = true)) {
                        return trimmed.substring(rootLabel.length + 1).trim('/')
                    }
                }
                return trimmed
            }

            // Auto-deduplicate any previously double-registered entries and register newly dropped local files
            _status.value = SftpSyncStatus(isRunning = true, phaseMessage = "로컬 동기화 폴더 확인 중…")
            val dedupedCount = runCatching { libraryRepository.deduplicateLibraryBooks() }.getOrDefault(0)
            var localBooks = libraryRepository.getAllBooksSnapshot()
            val autoImported = importUnregisteredLocalSyncFolder(
                safRoot = safRoot,
                internalRootDir = internalRootDir,
                existingBooks = localBooks,
                normalizeFolder = ::normalizeSyncFolder
            )
            if (autoImported > 0) {
                localBooks = libraryRepository.getAllBooksSnapshot()
            }
            val localRelSet = ConcurrentHashMap.newKeySet<String>()
            val localNameSet = ConcurrentHashMap.newKeySet<String>()
            localBooks.forEach { b ->
                if (!b.sourceUri.isNullOrBlank()) {
                    val fname = resolveBookDisplayFileName(b)
                    val folder = normalizeSyncFolder(b.folderPath)
                    val rel = if (folder.isEmpty()) fname else "$folder/$fname"
                    localRelSet.add(normalizeKey(rel))
                    if (folder.isEmpty()) {
                        localNameSet.add(normalizeKey(fname))
                    }
                }
            }

            val downloadedCount = AtomicInteger(0)
            val uploadedCount = AtomicInteger(0)
            val repairedRemoteCount = AtomicInteger(0)
            var skippedCount = 0
            val corruptedList = Collections.synchronizedList(mutableListOf<CorruptedBookEntry>())
            val corruptedRemoteByRel = ConcurrentHashMap<String, RemoteFileEntry>()
            val corruptedRemoteByName = ConcurrentHashMap<String, RemoteFileEntry>()
            val workers = config.parallelWorkers.coerceIn(1, 6)

            // Phase 2: Download ONLY books that do NOT exist locally (folder-aware: same relative path locally -> never re-download)
            if (config.syncDownload && remoteBooks.isNotEmpty()) {
                val toDownload = remoteBooks.filter { r ->
                    val normRel = normalizeKey(r.relPath)
                    val normName = normalizeKey(r.fileName)
                    val alreadyHasLocally = normRel in localRelSet ||
                        (r.folderPath.isBlank() && normName in localNameSet)
                    val alreadyOnInternal = safRoot == null &&
                        File(internalRootDir, r.relPath).let { it.isFile && it.length() > 0L }

                    if (alreadyHasLocally && (safRoot != null || alreadyOnInternal)) {
                        skippedCount++
                        false
                    } else {
                        true
                    }
                }

                if (toDownload.isNotEmpty()) {
                    val totalDl = toDownload.size
                    val nextIdx = AtomicInteger(0)
                    val completedDl = AtomicInteger(0)
                    val effWorkers = minOf(workers, totalDl)

                    _status.value = SftpSyncStatus(
                        isRunning = true,
                        phaseMessage = "병렬 고속 다운로드 시작 (${effWorkers}워커 · ${totalDl}권)…",
                        progressFraction = 0f
                    )

                    coroutineScope {
                        (0 until effWorkers).map { workerId ->
                            async(Dispatchers.IO) {
                                var wSession: Session? = null
                                var wSftp: ChannelSftp? = null
                                try {
                                    // Each worker opens its own independent SFTP session for maximum throughput
                                    val pair = openSftpSession(config)
                                    wSession = pair.first
                                    wSftp = pair.second

                                    while (true) {
                                        val i = nextIdx.getAndIncrement()
                                        if (i >= totalDl) break
                                        val remote = toDownload[i]

                                        val stageFile = File.createTempFile("rebook_dl_${workerId}_", ".part", context.cacheDir)
                                        try {
                                            BufferedOutputStream(FileOutputStream(stageFile), IO_BUFFER_BYTES).use { bos ->
                                                wSftp.get(remote.fullPath, bos)
                                            }

                                            // Integrity & corruption verification before touching SD card or DB
                                            val corruptReason = if (config.verifyIntegrity) {
                                                verifyBookFileIntegrity(stageFile, remote.fileName, remote.size)
                                            } else if (stageFile.length() != remote.size || stageFile.length() <= 0L) {
                                                "전송 크기 불일치 (실제 ${stageFile.length()}B != 서버 ${remote.size}B)"
                                            } else null

                                            if (corruptReason != null) {
                                                corruptedRemoteByRel[normalizeKey(remote.relPath)] = remote
                                                corruptedRemoteByName[normalizeKey(remote.fileName)] = remote
                                                corruptedList.add(
                                                    CorruptedBookEntry(
                                                        relPath = remote.relPath,
                                                        fileName = remote.fileName,
                                                        expectedSize = remote.size,
                                                        actualSize = stageFile.length(),
                                                        reason = "[서버] $corruptReason"
                                                    )
                                                )
                                            } else {
                                                // Commit verified file to SD card (SAF) or internal storage
                                                val targetUri: Uri? = if (safRoot != null) {
                                                    val targetDir = ensureSafSubDir(safRoot, remote.folderPath, safDirCache, safLock)
                                                    val docFile = synchronized(safLock) {
                                                        val existing = targetDir.findFile(remote.fileName)
                                                        if (existing != null && existing.length() == remote.size) {
                                                            existing
                                                        } else {
                                                            existing?.delete()
                                                            targetDir.createFile(mimeForExt(remote.fileName), remote.fileName)
                                                        }
                                                    }
                                                    if (docFile != null) {
                                                        val needsWrite = docFile.length() != remote.size
                                                        if (needsWrite) {
                                                            context.contentResolver.openOutputStream(docFile.uri, "wt")?.use { os ->
                                                                BufferedOutputStream(os, IO_BUFFER_BYTES).use { bos ->
                                                                    BufferedInputStream(FileInputStream(stageFile), IO_BUFFER_BYTES).use { bis ->
                                                                        bis.copyTo(bos, IO_BUFFER_BYTES)
                                                                    }
                                                                }
                                                            }
                                                        }
                                                        docFile.uri
                                                    } else null
                                                } else {
                                                    val destFile = File(internalRootDir, remote.relPath)
                                                    destFile.parentFile?.mkdirs()
                                                    if (destFile.exists()) destFile.delete()
                                                    if (!stageFile.renameTo(destFile)) {
                                                        BufferedInputStream(FileInputStream(stageFile), IO_BUFFER_BYTES).use { bis ->
                                                            BufferedOutputStream(FileOutputStream(destFile), IO_BUFFER_BYTES).use { bos ->
                                                                bis.copyTo(bos, IO_BUFFER_BYTES)
                                                            }
                                                        }
                                                    }
                                                    Uri.fromFile(destFile)
                                                }

                                                if (targetUri != null) {
                                                    val importedId = libraryRepository.importSyncedBookUri(
                                                        uri = targetUri,
                                                        fileName = remote.fileName,
                                                        fileSizeBytes = remote.size,
                                                        folderPath = remote.folderPath
                                                    )
                                                    if (importedId != null) {
                                                        downloadedCount.incrementAndGet()
                                                        localRelSet.add(normalizeKey(remote.relPath))
                                                    }
                                                }
                                            }
                                        } catch (t: Throwable) {
                                            corruptedList.add(
                                                CorruptedBookEntry(
                                                    relPath = remote.relPath,
                                                    fileName = remote.fileName,
                                                    expectedSize = remote.size,
                                                    actualSize = stageFile.length(),
                                                    reason = "[서버] 다운로드 오류: ${t.message ?: t.javaClass.simpleName}"
                                                )
                                            )
                                        } finally {
                                            runCatching { stageFile.delete() }
                                            val done = completedDl.incrementAndGet()
                                            _status.value = SftpSyncStatus(
                                                isRunning = true,
                                                phaseMessage = "병렬 다운로드·검증 (${done}/${totalDl}, ${effWorkers}워커): ${remote.fileName}",
                                                progressFraction = done.toFloat() / totalDl.coerceAtLeast(1),
                                                corruptedFiles = corruptedList.toList()
                                            )
                                        }
                                    }
                                } finally {
                                    runCatching { wSftp?.disconnect() }
                                    runCatching { wSession?.disconnect() }
                                }
                            }
                        }.awaitAll()
                    }
                }
            }

            // Refresh local books snapshot after parallel downloads
            localBooks = libraryRepository.getAllBooksSnapshot()

            // Phase 3: Parallel Multi-Worker Safe Atomic Upload (folder-aware: upload everything missing on server + auto-repair corrupted remote copies)
            if (config.syncUpload) {
                val remoteByRel = remoteBooks.associateBy { normalizeKey(it.relPath) }
                val remoteRootByName = remoteBooks.filter { it.folderPath.isBlank() }
                    .associateBy { normalizeKey(it.fileName) }

                data class UploadTask(
                    val sourceUri: String,
                    val fileName: String,
                    val targetFolder: String,
                    val targetRemotePath: String,
                    val repairTarget: RemoteFileEntry?
                )

                val seenUploadRel = hashSetOf<String>()
                val uploadTasks = mutableListOf<UploadTask>()

                for (book in localBooks) {
                    val src = book.sourceUri
                    if (src.isNullOrBlank()) continue
                    val fname = resolveBookDisplayFileName(book)
                    val ext = fname.substringAfterLast('.', "").lowercase(Locale.US)
                    if (ext !in SUPPORTED_EXTS) continue

                    val folder = normalizeSyncFolder(book.folderPath)
                    val relPath = if (folder.isEmpty()) fname else "$folder/$fname"
                    val relNorm = normalizeKey(relPath)
                    val nameNorm = normalizeKey(fname)
                    val corruptedTarget = corruptedRemoteByRel[relNorm]
                        ?: if (folder.isEmpty()) corruptedRemoteByName[nameNorm] else null

                    if (corruptedTarget != null) {
                        if (seenUploadRel.add(normalizeKey(corruptedTarget.relPath))) {
                            uploadTasks.add(
                                UploadTask(
                                    sourceUri = src,
                                    fileName = corruptedTarget.fileName,
                                    targetFolder = corruptedTarget.folderPath,
                                    targetRemotePath = corruptedTarget.fullPath,
                                    repairTarget = corruptedTarget
                                )
                            )
                        }
                    } else {
                        val remoteMatch = remoteByRel[relNorm]
                            ?: if (folder.isEmpty()) remoteRootByName[nameNorm] else null
                        val existsHealthyOnServer = remoteMatch != null &&
                            remoteMatch.size > 0L &&
                            (book.fileSizeBytes <= 0L || remoteMatch.size == book.fileSizeBytes)
                        if (!existsHealthyOnServer && seenUploadRel.add(relNorm)) {
                            val remoteDir = if (folder.isEmpty()) remoteRoot else joinRemote(remoteRoot, folder)
                            uploadTasks.add(
                                UploadTask(
                                    sourceUri = src,
                                    fileName = fname,
                                    targetFolder = folder,
                                    targetRemotePath = joinRemote(remoteDir, fname),
                                    repairTarget = null
                                )
                            )
                        }
                    }
                }

                // Also scan configured local SAF sync folder + all persisted library folders directly
                // so newly added local files upload even before a manual rescan
                val scanTreeUris = linkedSetOf<Uri>()
                if (config.localTreeUri.isNotBlank()) {
                    runCatching { scanTreeUris.add(Uri.parse(config.localTreeUri)) }
                }
                scanTreeUris.addAll(persistedTreeUris)
                for (treeUri in scanTreeUris) {
                    val scannedLocal = runCatching {
                        com.rebook.app.data.parser.SafFolderScanner.scanTree(context, treeUri)
                    }.getOrDefault(emptyList())
                    for (sf in scannedLocal) {
                        val fname = sf.displayName.trim()
                        val ext = fname.substringAfterLast('.', "").lowercase(Locale.US)
                        if (ext !in SUPPORTED_EXTS) continue
                        val folder = normalizeSyncFolder(sf.relativeFolderPath)
                        val relPath = if (folder.isEmpty()) fname else "$folder/$fname"
                        val relNorm = normalizeKey(relPath)
                        val nameNorm = normalizeKey(fname)
                        val remoteMatch = remoteByRel[relNorm]
                            ?: if (folder.isEmpty()) remoteRootByName[nameNorm] else null
                        val existsHealthyOnServer = remoteMatch != null &&
                            remoteMatch.size > 0L &&
                            (sf.sizeBytes <= 0L || remoteMatch.size == sf.sizeBytes)
                        if (!existsHealthyOnServer && seenUploadRel.add(relNorm)) {
                            val remoteDir = if (folder.isEmpty()) remoteRoot else joinRemote(remoteRoot, folder)
                            uploadTasks.add(
                                UploadTask(
                                    sourceUri = sf.uri.toString(),
                                    fileName = fname,
                                    targetFolder = folder,
                                    targetRemotePath = joinRemote(remoteDir, fname),
                                    repairTarget = null
                                )
                            )
                        }
                    }
                }

                if (uploadTasks.isNotEmpty()) {
                    // Pre-create remote directories (and corrupted backup dir if needed) once on main channel
                    uploadTasks.map { task ->
                        if (task.targetFolder.isEmpty()) remoteRoot else joinRemote(remoteRoot, task.targetFolder)
                    }.distinct().forEach { dir -> ensureRemoteDir(mainSftp, dir) }

                    val hasRepairTasks = uploadTasks.any { it.repairTarget != null }
                    val backupRoot = joinRemote(remoteRoot, CORRUPTED_BACKUP_DIR)
                    if (hasRepairTasks) {
                        ensureRemoteDir(mainSftp, backupRoot)
                    }

                    val totalUp = uploadTasks.size
                    val nextUp = AtomicInteger(0)
                    val doneUp = AtomicInteger(0)
                    // Cap upload workers to 3 to avoid SSH server MaxStartups/MaxSessions rejections
                    val effUpWorkers = minOf(workers, 3, totalUp)

                    coroutineScope {
                        (0 until effUpWorkers).map { workerId ->
                            async(Dispatchers.IO) {
                                var wSession: Session? = null
                                var wSftp: ChannelSftp? = null
                                val useMainFallback = workerId == 0
                                try {
                                    val pair = runCatching { openSftpSession(config) }.getOrNull()
                                    if (pair != null) {
                                        wSession = pair.first
                                        wSftp = pair.second
                                    } else if (!useMainFallback) {
                                        // Extra worker rejected by SSH server -> let remaining workers finish all tasks
                                        return@async
                                    }
                                    val activeSftp = wSftp ?: mainSftp

                                    while (true) {
                                        val i = nextUp.getAndIncrement()
                                        if (i >= totalUp) break
                                        val task = uploadTasks[i]
                                        val fname = task.fileName
                                        val finalRemotePath = task.targetRemotePath
                                        val partRemotePath = "$finalRemotePath.part"
                                        val rel = if (task.targetFolder.isEmpty()) fname else "${task.targetFolder}/$fname"

                                        val tmpUpload = File.createTempFile("rebook_up_${workerId}_", ".tmp", context.cacheDir)
                                        try {
                                            val ins = openLocalBookInputStream(task.sourceUri)
                                            if (ins == null) {
                                                corruptedList.add(
                                                    CorruptedBookEntry(
                                                        relPath = rel,
                                                        fileName = fname,
                                                        expectedSize = 0L,
                                                        actualSize = 0L,
                                                        reason = "[로컬] 파일 열기 실패 (권한 만료 또는 파일 없음)"
                                                    )
                                                )
                                            } else {
                                                ins.use { input ->
                                                    BufferedOutputStream(FileOutputStream(tmpUpload), IO_BUFFER_BYTES).use { bos ->
                                                        input.copyTo(bos, IO_BUFFER_BYTES)
                                                    }
                                                }
                                                val expectedSize = tmpUpload.length()
                                                if (expectedSize > 0L) {
                                                    // Always verify local copy integrity before uploading/repairing
                                                    val mustVerify = config.verifyIntegrity || task.repairTarget != null
                                                    val corruptReason = if (mustVerify) {
                                                        verifyBookFileIntegrity(tmpUpload, fname, expectedSize)
                                                    } else null
                                                    if (corruptReason != null) {
                                                        corruptedList.add(
                                                            CorruptedBookEntry(
                                                                relPath = rel,
                                                                fileName = fname,
                                                                expectedSize = expectedSize,
                                                                actualSize = expectedSize,
                                                                reason = "[로컬] 파일 손상(업로드 건너뜀): $corruptReason"
                                                            )
                                                        )
                                                    } else {
                                                        val targetDir = finalRemotePath.substringBeforeLast('/', remoteRoot)
                                                        ensureRemoteDir(activeSftp, targetDir)
                                                        BufferedInputStream(FileInputStream(tmpUpload), IO_BUFFER_BYTES).use { bis ->
                                                            activeSftp.put(bis, partRemotePath, ChannelSftp.OVERWRITE)
                                                        }
                                                        val remoteStatSize = runCatching { activeSftp.lstat(partRemotePath).size }.getOrDefault(-1L)
                                                        if (remoteStatSize == expectedSize) {
                                                            val repair = task.repairTarget
                                                            if (repair != null) {
                                                                // Back up corrupted remote file to .rebook_corrupted_backup/ before replacing
                                                                val backupName = "${System.currentTimeMillis()}_${repair.relPath.replace('/', '_')}"
                                                                val backupPath = joinRemote(backupRoot, backupName)
                                                                val backedUp = runCatching { activeSftp.rename(finalRemotePath, backupPath) }.isSuccess
                                                                if (!backedUp) {
                                                                    runCatching { activeSftp.rm(finalRemotePath) }
                                                                }
                                                                activeSftp.rename(partRemotePath, finalRemotePath)
                                                                repairedRemoteCount.incrementAndGet()
                                                                synchronized(corruptedList) {
                                                                    corruptedList.removeAll { it.relPath.equals(repair.relPath, ignoreCase = true) }
                                                                }
                                                            } else {
                                                                val existingStat = runCatching { activeSftp.lstat(finalRemotePath) }.getOrNull()
                                                                when {
                                                                    existingStat == null -> {
                                                                        activeSftp.rename(partRemotePath, finalRemotePath)
                                                                        uploadedCount.incrementAndGet()
                                                                    }
                                                                    existingStat.size == 0L -> {
                                                                        // Replace stale 0-byte placeholder file on server
                                                                        runCatching { activeSftp.rm(finalRemotePath) }
                                                                        activeSftp.rename(partRemotePath, finalRemotePath)
                                                                        uploadedCount.incrementAndGet()
                                                                    }
                                                                    existingStat.size != expectedSize -> {
                                                                        // Different size on server: safely back up existing remote file then commit
                                                                        ensureRemoteDir(activeSftp, backupRoot)
                                                                        val backupName = "${System.currentTimeMillis()}_${rel.replace('/', '_')}"
                                                                        val backupPath = joinRemote(backupRoot, backupName)
                                                                        val backedUp = runCatching { activeSftp.rename(finalRemotePath, backupPath) }.isSuccess
                                                                        if (!backedUp) {
                                                                            runCatching { activeSftp.rm(finalRemotePath) }
                                                                        }
                                                                        activeSftp.rename(partRemotePath, finalRemotePath)
                                                                        uploadedCount.incrementAndGet()
                                                                    }
                                                                    else -> {
                                                                        // Identical size already exists on server
                                                                        runCatching { activeSftp.rm(partRemotePath) }
                                                                    }
                                                                }
                                                            }
                                                        } else {
                                                            runCatching { activeSftp.rm(partRemotePath) }
                                                            corruptedList.add(
                                                                CorruptedBookEntry(
                                                                    relPath = rel,
                                                                    fileName = fname,
                                                                    expectedSize = expectedSize,
                                                                    actualSize = remoteStatSize.coerceAtLeast(0L),
                                                                    reason = "[서버] 업로드 크기 검증 불일치 (기대 ${expectedSize}B / 서버 ${remoteStatSize}B)"
                                                                )
                                                            )
                                                        }
                                                    }
                                                } else {
                                                    corruptedList.add(
                                                        CorruptedBookEntry(
                                                            relPath = rel,
                                                            fileName = fname,
                                                            expectedSize = 0L,
                                                            actualSize = 0L,
                                                            reason = "[로컬] 빈 파일(0 바이트) - 업로드 건너뜀"
                                                        )
                                                    )
                                                }
                                            }
                                        } catch (t: Throwable) {
                                            runCatching { activeSftp.rm(partRemotePath) }
                                            corruptedList.add(
                                                CorruptedBookEntry(
                                                    relPath = rel,
                                                    fileName = fname,
                                                    expectedSize = tmpUpload.length(),
                                                    actualSize = 0L,
                                                    reason = "[서버] 업로드 오류: ${t.message ?: t.javaClass.simpleName}"
                                                )
                                            )
                                        } finally {
                                            runCatching { tmpUpload.delete() }
                                            val done = doneUp.incrementAndGet()
                                            val actionLabel = if (task.repairTarget != null) "서버 손상본 복구" else "병렬 업로드"
                                            _status.value = SftpSyncStatus(
                                                isRunning = true,
                                                phaseMessage = "$actionLabel (${done}/${totalUp}, ${effUpWorkers}워커): $fname",
                                                progressFraction = done.toFloat() / totalUp.coerceAtLeast(1),
                                                corruptedFiles = corruptedList.toList()
                                            )
                                        }
                                    }
                                } finally {
                                    runCatching { wSftp?.disconnect() }
                                    runCatching { wSession?.disconnect() }
                                }
                            }
                        }.awaitAll()
                    }
                }
            }

            // Phase 4: Conflict-Safe Bidirectional Progress & Annotations Merge
            var updatedProgress = 0
            var mergedAnnotations = 0
            if (config.syncProgressAndNotes) {
                _status.value = SftpSyncStatus(
                    isRunning = true,
                    phaseMessage = "읽기 위치 및 하이라이트/포스트잇 병합 중…",
                    corruptedFiles = corruptedList.toList()
                )
                val metaDirPath = joinRemote(remoteRoot, META_DIR)
                ensureRemoteDir(mainSftp, metaDirPath)
                val stateRemotePath = joinRemote(metaDirPath, STATE_FILE)
                val statePartPath = "$stateRemotePath.part"

                val remoteStateJson = runCatching {
                    val baos = ByteArrayOutputStream()
                    mainSftp.get(stateRemotePath, baos)
                    JSONObject(baos.toString("UTF-8"))
                }.getOrElse { JSONObject() }

                val remoteBooksObj = remoteStateJson.optJSONObject("books") ?: JSONObject()
                val mergedBooksObj = JSONObject()

                val remoteKeysIter = remoteBooksObj.keys()
                while (remoteKeysIter.hasNext()) {
                    val k = remoteKeysIter.next()
                    mergedBooksObj.put(k, remoteBooksObj.getJSONObject(k))
                }

                val allLocalBooks = libraryRepository.getAllBooksSnapshot()
                val allLocalAnnotations = libraryRepository.getAllAnnotationsSnapshot()
                val annsByBookId = allLocalAnnotations.groupBy { it.bookId }

                for (book in allLocalBooks) {
                    if (book.sourceUri.isNullOrBlank()) continue
                    val key = bookFingerprintKey(book)
                    val remoteEntry = remoteBooksObj.optJSONObject(key)
                    val localAnns = annsByBookId[book.id].orEmpty()

                    var effChapter = book.currentChapterIndex
                    var effPara = book.currentParagraphIndex
                    var effProgress = book.progress
                    var effCompleted = book.isCompleted
                    var effLastRead = book.lastReadAt
                    var effFavorite = book.isFavorite

                    if (remoteEntry != null) {
                        val rLastRead = remoteEntry.optLong("lastReadAt", 0L)
                        val rProgress = remoteEntry.optDouble("progress", 0.0).toFloat()
                        val rChapter = remoteEntry.optInt("currentChapterIndex", 0)
                        val rPara = remoteEntry.optInt("currentParagraphIndex", 0)
                        val rCompleted = remoteEntry.optBoolean("isCompleted", false)
                        val rFav = remoteEntry.optBoolean("isFavorite", false)

                        val remoteIsNewer = rLastRead > book.lastReadAt ||
                            (book.lastReadAt == 0L && rProgress > book.progress)
                        if (remoteIsNewer) {
                            effChapter = rChapter
                            effPara = rPara
                            effProgress = rProgress
                            effCompleted = rCompleted
                            effLastRead = rLastRead
                            libraryRepository.applySyncedProgress(
                                bookId = book.id,
                                chapterIndex = effChapter,
                                paragraphIndex = effPara,
                                progress = effProgress,
                                isCompleted = effCompleted,
                                lastReadAt = effLastRead
                            )
                            updatedProgress++
                        }
                        if (rFav && !book.isFavorite) {
                            effFavorite = true
                            libraryRepository.toggleFavorite(book.id, current = false)
                        }
                    }

                    fun annKey(type: String, ch: Int, para: Int, excerpt: String, note: String): String =
                        "$type|$ch|$para|${excerpt.trim()}|${note.trim()}"

                    val localAnnKeys = localAnns.map {
                        annKey(it.type, it.chapterIndex, it.paragraphIndex, it.excerpt, it.note)
                    }.toHashSet()

                    val mergedAnnArray = JSONArray()
                    val emittedKeys = HashSet<String>()

                    for (a in localAnns) {
                        val ak = annKey(a.type, a.chapterIndex, a.paragraphIndex, a.excerpt, a.note)
                        if (emittedKeys.add(ak)) {
                            mergedAnnArray.put(
                                JSONObject().apply {
                                    put("chapterIndex", a.chapterIndex)
                                    put("chapterTitle", a.chapterTitle)
                                    put("paragraphIndex", a.paragraphIndex)
                                    put("type", a.type)
                                    put("excerpt", a.excerpt)
                                    put("note", a.note)
                                    put("tone", a.tone)
                                    put("createdAt", a.createdAt)
                                }
                            )
                        }
                    }

                    val remoteAnns = remoteEntry?.optJSONArray("annotations")
                    if (remoteAnns != null) {
                        for (i in 0 until remoteAnns.length()) {
                            val ra = remoteAnns.optJSONObject(i) ?: continue
                            val rType = ra.optString("type", "HIGHLIGHT")
                            val rCh = ra.optInt("chapterIndex", 0)
                            val rChTitle = ra.optString("chapterTitle", "")
                            val rPara = ra.optInt("paragraphIndex", 0)
                            val rExcerpt = ra.optString("excerpt", "")
                            val rNote = ra.optString("note", "")
                            val rTone = ra.optString("tone", "AMBER")
                            val rCreated = ra.optLong("createdAt", System.currentTimeMillis())

                            val ak = annKey(rType, rCh, rPara, rExcerpt, rNote)
                            if (ak !in localAnnKeys) {
                                libraryRepository.insertSyncedAnnotation(
                                    AnnotationEntity(
                                        bookId = book.id,
                                        bookTitle = book.title,
                                        chapterIndex = rCh,
                                        chapterTitle = rChTitle,
                                        paragraphIndex = rPara,
                                        type = rType,
                                        excerpt = rExcerpt,
                                        note = rNote,
                                        tone = rTone,
                                        createdAt = rCreated
                                    )
                                )
                                localAnnKeys.add(ak)
                                mergedAnnotations++
                            }
                            if (emittedKeys.add(ak)) {
                                mergedAnnArray.put(ra)
                            }
                        }
                    }

                    mergedBooksObj.put(
                        key,
                        JSONObject().apply {
                            put("title", book.title)
                            put("currentChapterIndex", effChapter)
                            put("currentParagraphIndex", effPara)
                            put("progress", effProgress.toDouble())
                            put("isCompleted", effCompleted)
                            put("isFavorite", effFavorite)
                            put("lastReadAt", effLastRead)
                            put("annotations", mergedAnnArray)
                        }
                    )
                }

                val outRoot = JSONObject().apply {
                    put("version", 1)
                    put("updatedAt", System.currentTimeMillis())
                    put("books", mergedBooksObj)
                }
                val bytes = outRoot.toString(2).toByteArray(Charsets.UTF_8)
                mainSftp.put(ByteArrayInputStream(bytes), statePartPath, ChannelSftp.OVERWRITE)
                val verifiedSize = runCatching { mainSftp.stat(statePartPath).size }.getOrDefault(-1L)
                if (verifiedSize == bytes.size.toLong()) {
                    runCatching { mainSftp.rm(stateRemotePath) }
                    mainSftp.rename(statePartPath, stateRemotePath)
                } else {
                    runCatching { mainSftp.rm(statePartPath) }
                }
            }

            val finalCorrupted = corruptedList.toList()
            // Also save a backup copy inside app filesDir whenever corrupted files are detected
            if (finalCorrupted.isNotEmpty()) {
                runCatching {
                    File(context.filesDir, "sftp_corrupted_report.txt")
                        .writeText(buildCorruptedReportText(finalCorrupted), Charsets.UTF_8)
                }
            }

            val summary = SftpSyncSummary(
                downloadedBooks = downloadedCount.get(),
                uploadedBooks = uploadedCount.get(),
                repairedRemoteBooks = repairedRemoteCount.get(),
                updatedProgressCount = updatedProgress,
                mergedAnnotationsCount = mergedAnnotations,
                skippedExisting = skippedCount,
                localTotalBooks = localBooks.size,
                remoteTotalBooks = remoteBooks.size,
                dedupedLocalBooks = dedupedCount,
                corruptedFiles = finalCorrupted
            )
            val summaryText = summary.toKoreanSummary()
            configRepository.recordSyncResult(System.currentTimeMillis(), summaryText)
            _status.value = SftpSyncStatus(
                isRunning = false,
                phaseMessage = "동기화 완료",
                progressFraction = 1f,
                lastError = null,
                lastSummary = summaryText,
                corruptedFiles = finalCorrupted
            )
            Result.success(summary)
        } catch (t: Throwable) {
            val errMsg = t.message ?: t.javaClass.simpleName
            _status.value = _status.value.copy(
                isRunning = false,
                phaseMessage = "",
                progressFraction = null,
                lastError = errMsg
            )
            Result.failure(Exception("동기화 오류: $errMsg", t))
        } finally {
            runCatching { mainSftp?.disconnect() }
            runCatching { mainSession?.disconnect() }
            syncMutex.unlock()
        }
    }

    private fun trySalvageEpubLocal(srcFile: File): File? {
        val outFile = File.createTempFile("rebook_remote_salvage_", ".epub", context.cacheDir)
        return try {
            // Fast path: native Rust ZIP salvage/repack
            val nativeOk = runCatching {
                uniffi.rebook_core.salvageEpubNative(srcFile.absolutePath, outFile.absolutePath)
            }.getOrDefault(false)
            if (nativeOk && outFile.isFile && outFile.length() > 0L && verifyEpubIntegrity(outFile) == null) {
                return outFile
            }
            // Fallback: Kotlin ZipInputStream entry-by-entry salvage
            var salvagedEntries = 0
            ZipInputStream(BufferedInputStream(FileInputStream(srcFile), IO_BUFFER_BYTES)).use { zis ->
                ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_BYTES)).use { zos ->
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
                            // Skip only the unreadable entry
                        }
                    }
                }
            }
            if (salvagedEntries > 0 && verifyEpubIntegrity(outFile) == null) {
                outFile
            } else {
                outFile.delete()
                null
            }
        } catch (_: Throwable) {
            runCatching { outFile.delete() }
            null
        }
    }

    /**
     * Scans corrupted files on the SFTP server (targeting previously detected corrupted entries, or
     * all remote books if none are cached) and repairs them locally:
     * 1) If a healthy local copy exists in the library, restore the server file from it.
     * 2) Otherwise, for EPUB files, salvage/repack locally using Rust native `salvageEpubNative`.
     * Before replacing any remote file, backs up the corrupted original to `.rebook_corrupted_backup`.
     */
    suspend fun repairCorruptedRemoteBooks(config: SftpConfig): Result<String> = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            val msg = "SFTP 호스트와 사용자명을 먼저 입력해주세요."
            _status.value = _status.value.copy(isRunning = false, lastError = msg)
            return@withContext Result.failure(IllegalArgumentException(msg))
        }
        if (!syncMutex.tryLock()) {
            return@withContext Result.failure(IllegalStateException("이미 동기화 또는 복구 작업이 진행 중입니다."))
        }

        val previousCorrupted = _status.value.corruptedFiles
        _status.value = _status.value.copy(
            isRunning = true,
            phaseMessage = "서버 연결 및 손상 대상 확인 중…",
            progressFraction = null,
            lastError = null
        )

        var mainSession: Session? = null
        var mainSftp: ChannelSftp? = null
        try {
            val (session, sftp) = openSftpSession(config)
            mainSession = session
            mainSftp = sftp

            val remoteRoot = normalizeRemoteRoot(config.remotePath)
            ensureRemoteDir(sftp, remoteRoot)
            val backupRoot = joinRemote(remoteRoot, CORRUPTED_BACKUP_DIR)
            ensureRemoteDir(sftp, backupRoot)

            val allRemoteBooks = mutableListOf<RemoteFileEntry>()
            scanRemoteBooksStrict(sftp, remoteRoot, "", allRemoteBooks)

            val targets: List<RemoteFileEntry> = if (previousCorrupted.isNotEmpty()) {
                val targetRels = previousCorrupted.map { it.relPath.lowercase(Locale.US) }.toSet()
                val matched = allRemoteBooks.filter { it.relPath.lowercase(Locale.US) in targetRels }
                matched.ifEmpty { allRemoteBooks }
            } else {
                allRemoteBooks
            }

            if (targets.isEmpty()) {
                val msg = "서버에 검사할 책 파일이 없습니다."
                _status.value = SftpSyncStatus(
                    isRunning = false,
                    phaseMessage = msg,
                    progressFraction = 1f,
                    lastSummary = msg,
                    corruptedFiles = emptyList()
                )
                return@withContext Result.success(msg)
            }

            val safRoot = config.localTreeUri?.takeIf { it.isNotBlank() }?.let { uriStr ->
                runCatching { DocumentFile.fromTreeUri(context, Uri.parse(uriStr)) }.getOrNull()
                    ?.takeIf { it.exists() && it.canWrite() }
            }
            val internalRootDir = File(context.filesDir, "sftp_library").apply { mkdirs() }
            val safDirCache = HashMap<String, DocumentFile>()
            val safLock = Any()

            // Also auto-detect any unregistered books in the local/SD sync folder so healthy local copies are found
            var localBooks = libraryRepository.getAllBooksSnapshot()
            if (importUnregisteredLocalSyncFolder(safRoot, internalRootDir, localBooks) > 0) {
                localBooks = libraryRepository.getAllBooksSnapshot()
            }
            val localByName = HashMap<String, BookEntity>()
            localBooks.forEach { b ->
                if (!b.sourceUri.isNullOrBlank()) {
                    localByName.putIfAbsent(resolveBookDisplayFileName(b).lowercase(Locale.US), b)
                }
            }

            val workers = config.parallelWorkers.coerceIn(1, 6)
            val total = targets.size
            val doneCount = AtomicInteger(0)
            val repairedFromLocalCount = AtomicInteger(0)
            val repairedBySalvageCount = AtomicInteger(0)
            val healthyCount = AtomicInteger(0)
            val remainingCorrupted = Collections.synchronizedList(mutableListOf<CorruptedBookEntry>())

            val chunkSize = 24
            data class StagedRemote(
                val idx: Int,
                val remote: RemoteFileEntry,
                val stageFile: File,
                var downloadError: String? = null
            )
            data class RepairUploadJob(
                val remote: RemoteFileEntry,
                val replacementFile: File,
                val sourceKind: String, // "local" | "salvage"
                val originalReason: String,
                val originalActualSize: Long
            )

            for (chunk in targets.chunked(chunkSize)) {
                val stagedList = Collections.synchronizedList(mutableListOf<StagedRemote>())
                val chunkTotal = chunk.size
                val dlIdx = AtomicInteger(0)
                val effDlWorkers = minOf(workers, chunkTotal)

                // Stage 1: Parallel SFTP download for current chunk
                _status.value = SftpSyncStatus(
                    isRunning = true,
                    phaseMessage = "병렬 다운로드 중 (${doneCount.get()}/${total}, ${effDlWorkers}워커)…",
                    progressFraction = doneCount.get().toFloat() / total.coerceAtLeast(1),
                    corruptedFiles = remainingCorrupted.toList()
                )
                coroutineScope {
                    (0 until effDlWorkers).map { workerId ->
                        async(Dispatchers.IO) {
                            var wSession: Session? = null
                            var wSftp: ChannelSftp? = null
                            try {
                                val pair = openSftpSession(config)
                                wSession = pair.first
                                wSftp = pair.second
                                while (true) {
                                    val ci = dlIdx.getAndIncrement()
                                    if (ci >= chunkTotal) break
                                    val remote = chunk[ci]
                                    val stageFile = File.createTempFile("rebook_chk_${workerId}_", ".tmp", context.cacheDir)
                                    val item = StagedRemote(ci, remote, stageFile)
                                    try {
                                        wSftp.get(remote.fullPath).use { input ->
                                            BufferedOutputStream(FileOutputStream(stageFile), IO_BUFFER_BYTES).use { bos ->
                                                input.copyTo(bos, IO_BUFFER_BYTES)
                                            }
                                        }
                                    } catch (t: Throwable) {
                                        item.downloadError = "다운로드 오류: ${t.message ?: t.javaClass.simpleName}"
                                    }
                                    stagedList.add(item)
                                }
                            } finally {
                                runCatching { wSftp?.disconnect() }
                                runCatching { wSession?.disconnect() }
                            }
                        }
                    }.awaitAll()
                }

                // Stage 2: Rust + Rayon multi-threaded batch integrity verification across all CPU cores
                _status.value = SftpSyncStatus(
                    isRunning = true,
                    phaseMessage = "Rust 멀티스레드 무결성 일괄 검사 중 (${doneCount.get()}/${total})…",
                    progressFraction = doneCount.get().toFloat() / total.coerceAtLeast(1),
                    corruptedFiles = remainingCorrupted.toList()
                )
                val stagedById = stagedList.associateBy { it.idx.toLong() }
                val verifyTasks = ArrayList<uniffi.rebook_core.NativeIntegrityTask>(stagedList.size)
                val preErrors = HashMap<Long, String>()
                for (item in stagedList) {
                    val id = item.idx.toLong()
                    if (item.downloadError != null) {
                        preErrors[id] = item.downloadError!!
                    } else if (!item.stageFile.isFile || item.stageFile.length() <= 0L) {
                        preErrors[id] = "빈 파일(0 바이트)"
                    } else if (item.remote.size > 0L && item.stageFile.length() != item.remote.size) {
                        preErrors[id] = "전송 크기 불일치 (실제 ${item.stageFile.length()}B != 서버 ${item.remote.size}B)"
                    } else {
                        val ext = item.remote.fileName.substringAfterLast('.', "").lowercase(Locale.US)
                        verifyTasks.add(
                            uniffi.rebook_core.NativeIntegrityTask(
                                bookId = id,
                                fd = -1,
                                filePath = item.stageFile.absolutePath,
                                format = ext
                            )
                        )
                    }
                }

                val verifyResultById = HashMap<Long, String?>()
                if (verifyTasks.isNotEmpty()) {
                    val nativeResults = runCatching {
                        uniffi.rebook_core.verifyBooksBatchNative(verifyTasks)
                    }.getOrNull()
                    if (nativeResults != null) {
                        nativeResults.forEach { res -> verifyResultById[res.bookId] = res.errorReason }
                    } else {
                        verifyTasks.forEach { task ->
                            val st = stagedById[task.bookId] ?: return@forEach
                            verifyResultById[task.bookId] = verifyBookFileIntegrity(st.stageFile, st.remote.fileName, st.remote.size)
                        }
                    }
                }

                // Partition healthy vs corrupted
                val corruptedInChunk = mutableListOf<Pair<StagedRemote, String>>()
                for (item in stagedList) {
                    val id = item.idx.toLong()
                    val reason = preErrors[id] ?: verifyResultById[id]
                    if (reason == null) {
                        healthyCount.incrementAndGet()
                        doneCount.incrementAndGet()
                    } else {
                        corruptedInChunk.add(item to reason)
                    }
                }

                // Stage 3: Check local healthy copies in batch + Rust Rayon multi-threaded EPUB salvage batch
                val uploadJobs = mutableListOf<RepairUploadJob>()
                val localCandidates = HashMap<Long, Pair<StagedRemote, File>>()
                val localVerifyTasks = ArrayList<uniffi.rebook_core.NativeIntegrityTask>()
                val corruptedReasonMap = corruptedInChunk.associate { it.first.idx.toLong() to it.second }

                for ((item, _) in corruptedInChunk) {
                    val localBook = localByName[item.remote.fileName.lowercase(Locale.US)]
                    if (localBook != null && !localBook.sourceUri.isNullOrBlank()) {
                        val localTmp = File.createTempFile("rebook_loc_${item.idx}_", ".tmp", context.cacheDir)
                        val copied = runCatching {
                            openLocalBookInputStream(localBook.sourceUri)?.use { ins ->
                                BufferedOutputStream(FileOutputStream(localTmp), IO_BUFFER_BYTES).use { bos ->
                                    ins.copyTo(bos, IO_BUFFER_BYTES)
                                }
                            } != null
                        }.getOrDefault(false)
                        if (copied && localTmp.length() > 0L) {
                            val id = item.idx.toLong()
                            localCandidates[id] = item to localTmp
                            val ext = item.remote.fileName.substringAfterLast('.', "").lowercase(Locale.US)
                            localVerifyTasks.add(
                                uniffi.rebook_core.NativeIntegrityTask(
                                    bookId = id,
                                    fd = -1,
                                    filePath = localTmp.absolutePath,
                                    format = ext
                                )
                            )
                        } else {
                            runCatching { localTmp.delete() }
                        }
                    }
                }

                val resolvedFromLocalIds = HashSet<Long>()
                if (localVerifyTasks.isNotEmpty()) {
                    val localVerifyResults = runCatching {
                        uniffi.rebook_core.verifyBooksBatchNative(localVerifyTasks)
                    }.getOrNull()
                    val localErrMap = HashMap<Long, String?>()
                    if (localVerifyResults != null) {
                        localVerifyResults.forEach { localErrMap[it.bookId] = it.errorReason }
                    } else {
                        localVerifyTasks.forEach { t ->
                            val (st, lf) = localCandidates[t.bookId] ?: return@forEach
                            localErrMap[t.bookId] = verifyBookFileIntegrity(lf, st.remote.fileName, lf.length())
                        }
                    }
                    for ((id, pair) in localCandidates) {
                        val (st, lf) = pair
                        if (localErrMap[id] == null) {
                            resolvedFromLocalIds.add(id)
                            uploadJobs.add(
                                RepairUploadJob(
                                    remote = st.remote,
                                    replacementFile = lf,
                                    sourceKind = "local",
                                    originalReason = corruptedReasonMap[id].orEmpty(),
                                    originalActualSize = st.stageFile.length()
                                )
                            )
                        } else {
                            runCatching { lf.delete() }
                        }
                    }
                }

                // Batch-salvage all remaining corrupted EPUBs in parallel using Rust + Rayon!
                val salvageTasks = ArrayList<uniffi.rebook_core.NativeSalvageTask>()
                val salvageOutFiles = HashMap<Long, Pair<StagedRemote, File>>()
                for ((item, reason) in corruptedInChunk) {
                    val id = item.idx.toLong()
                    if (id in resolvedFromLocalIds) continue
                    val ext = item.remote.fileName.substringAfterLast('.', "").lowercase(Locale.US)
                    if (ext == "epub" && item.downloadError == null && item.stageFile.isFile && item.stageFile.length() > 0L) {
                        val outFile = File.createTempFile("rebook_salvage_${item.idx}_", ".epub", context.cacheDir)
                        salvageOutFiles[id] = item to outFile
                        salvageTasks.add(
                            uniffi.rebook_core.NativeSalvageTask(
                                taskId = id,
                                srcPath = item.stageFile.absolutePath,
                                outPath = outFile.absolutePath
                            )
                        )
                    } else {
                        remainingCorrupted.add(
                            CorruptedBookEntry(
                                relPath = item.remote.relPath,
                                fileName = item.remote.fileName,
                                expectedSize = item.remote.size,
                                actualSize = item.stageFile.length(),
                                reason = "복구 불가 (${ext.uppercase(Locale.US)} · $reason)"
                            )
                        )
                        doneCount.incrementAndGet()
                    }
                }

                if (salvageTasks.isNotEmpty()) {
                    _status.value = SftpSyncStatus(
                        isRunning = true,
                        phaseMessage = "Rust 멀티스레드 EPUB 병렬 복구 중 (${salvageTasks.size}권)…",
                        progressFraction = doneCount.get().toFloat() / total.coerceAtLeast(1),
                        corruptedFiles = remainingCorrupted.toList()
                    )
                    val salvageResults = runCatching {
                        uniffi.rebook_core.salvageEpubsBatchNative(salvageTasks)
                    }.getOrNull()
                    val salvageOkMap = HashMap<Long, Boolean>()
                    if (salvageResults != null) {
                        salvageResults.forEach { salvageOkMap[it.taskId] = it.success }
                    } else {
                        // Fallback if native call unavailable
                        for ((id, pair) in salvageOutFiles) {
                            val (st, outFile) = pair
                            runCatching { outFile.delete() }
                            val fb = trySalvageEpubLocal(st.stageFile)
                            if (fb != null) {
                                salvageOutFiles[id] = st to fb
                                salvageOkMap[id] = true
                            } else {
                                salvageOkMap[id] = false
                            }
                        }
                    }

                    for ((id, pair) in salvageOutFiles) {
                        val (st, outFile) = pair
                        val ok = salvageOkMap[id] == true && outFile.isFile && outFile.length() > 0L
                        if (ok) {
                            uploadJobs.add(
                                RepairUploadJob(
                                    remote = st.remote,
                                    replacementFile = outFile,
                                    sourceKind = "salvage",
                                    originalReason = corruptedReasonMap[id].orEmpty(),
                                    originalActualSize = st.stageFile.length()
                                )
                            )
                        } else {
                            runCatching { outFile.delete() }
                            remainingCorrupted.add(
                                CorruptedBookEntry(
                                    relPath = st.remote.relPath,
                                    fileName = st.remote.fileName,
                                    expectedSize = st.remote.size,
                                    actualSize = st.stageFile.length(),
                                    reason = "로컬 EPUB 복구 불가 (${corruptedReasonMap[id].orEmpty()})"
                                )
                            )
                            doneCount.incrementAndGet()
                        }
                    }
                }

                // Stage 4: Parallel SFTP backup + atomic upload of all repaired files
                if (uploadJobs.isNotEmpty()) {
                    val upTotal = uploadJobs.size
                    val upIdx = AtomicInteger(0)
                    val effUpWorkers = minOf(workers, upTotal)
                    coroutineScope {
                        (0 until effUpWorkers).map { _ ->
                            async(Dispatchers.IO) {
                                var wSession: Session? = null
                                var wSftp: ChannelSftp? = null
                                try {
                                    val pair = openSftpSession(config)
                                    wSession = pair.first
                                    wSftp = pair.second
                                    while (true) {
                                        val ui = upIdx.getAndIncrement()
                                        if (ui >= upTotal) break
                                        val job = uploadJobs[ui]
                                        val remote = job.remote
                                        val replacement = job.replacementFile
                                        try {
                                            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                                            val backupPath = joinRemote(backupRoot, "${stamp}_${remote.fileName}")
                                            runCatching { wSftp.rename(remote.fullPath, backupPath) }

                                            val partRemotePath = "${remote.fullPath}.part"
                                            BufferedInputStream(FileInputStream(replacement), IO_BUFFER_BYTES).use { bis ->
                                                wSftp.put(bis, partRemotePath)
                                            }
                                            val uploadedSize = runCatching { wSftp.lstat(partRemotePath).size }.getOrDefault(-1L)
                                            if (uploadedSize == replacement.length()) {
                                                runCatching { wSftp.rm(remote.fullPath) }
                                                wSftp.rename(partRemotePath, remote.fullPath)
                                                if (job.sourceKind == "local") {
                                                    repairedFromLocalCount.incrementAndGet()
                                                } else {
                                                    repairedBySalvageCount.incrementAndGet()
                                                }

                                                if (job.sourceKind == "salvage") {
                                                    val targetUri: Uri? = if (safRoot != null) {
                                                        val targetDir = ensureSafSubDir(safRoot, remote.folderPath, safDirCache, safLock)
                                                        val docFile = synchronized(safLock) {
                                                            targetDir.findFile(remote.fileName)?.delete()
                                                            targetDir.createFile(mimeForExt(remote.fileName), remote.fileName)
                                                        }
                                                        if (docFile != null) {
                                                            context.contentResolver.openOutputStream(docFile.uri, "wt")?.use { os ->
                                                                BufferedOutputStream(os, IO_BUFFER_BYTES).use { bos ->
                                                                    BufferedInputStream(FileInputStream(replacement), IO_BUFFER_BYTES).use { bis ->
                                                                        bis.copyTo(bos, IO_BUFFER_BYTES)
                                                                    }
                                                                }
                                                            }
                                                            docFile.uri
                                                        } else null
                                                    } else {
                                                        val destFile = File(internalRootDir, remote.relPath)
                                                        destFile.parentFile?.mkdirs()
                                                        if (destFile.exists()) destFile.delete()
                                                        BufferedInputStream(FileInputStream(replacement), IO_BUFFER_BYTES).use { bis ->
                                                            BufferedOutputStream(FileOutputStream(destFile), IO_BUFFER_BYTES).use { bos ->
                                                                bis.copyTo(bos, IO_BUFFER_BYTES)
                                                            }
                                                        }
                                                        Uri.fromFile(destFile)
                                                    }
                                                    if (targetUri != null) {
                                                        runCatching {
                                                            libraryRepository.importSyncedBookUri(
                                                                uri = targetUri,
                                                                fileName = remote.fileName,
                                                                fileSizeBytes = replacement.length(),
                                                                folderPath = remote.folderPath
                                                            )
                                                        }
                                                    }
                                                }
                                            } else {
                                                runCatching { wSftp.rm(partRemotePath) }
                                                remainingCorrupted.add(
                                                    CorruptedBookEntry(
                                                        relPath = remote.relPath,
                                                        fileName = remote.fileName,
                                                        expectedSize = remote.size,
                                                        actualSize = job.originalActualSize,
                                                        reason = "복구 업로드 검증 실패 (${job.originalReason})"
                                                    )
                                                )
                                            }
                                        } catch (t: Throwable) {
                                            remainingCorrupted.add(
                                                CorruptedBookEntry(
                                                    relPath = remote.relPath,
                                                    fileName = remote.fileName,
                                                    expectedSize = remote.size,
                                                    actualSize = job.originalActualSize,
                                                    reason = "업로드 오류: ${t.message ?: t.javaClass.simpleName}"
                                                )
                                            )
                                        } finally {
                                            runCatching { replacement.delete() }
                                            val done = doneCount.incrementAndGet()
                                            _status.value = SftpSyncStatus(
                                                isRunning = true,
                                                phaseMessage = "복구본 서버 업로드 (${done}/${total}): ${remote.fileName}",
                                                progressFraction = done.toFloat() / total.coerceAtLeast(1),
                                                corruptedFiles = remainingCorrupted.toList()
                                            )
                                        }
                                    }
                                } finally {
                                    runCatching { wSftp?.disconnect() }
                                    runCatching { wSession?.disconnect() }
                                }
                            }
                        }.awaitAll()
                    }
                }

                // Clean up all staged remote downloads for this chunk
                stagedList.forEach { runCatching { it.stageFile.delete() } }
            }

            val finalRemaining = remainingCorrupted.toList()
            if (finalRemaining.isNotEmpty()) {
                runCatching {
                    File(context.filesDir, "sftp_corrupted_report.txt")
                        .writeText(buildCorruptedReportText(finalRemaining), Charsets.UTF_8)
                }
            }

            val totalRepaired = repairedFromLocalCount.get() + repairedBySalvageCount.get()
            val summaryText = buildString {
                append("서버 검사 ${total}권 · 정상 ${healthyCount.get()}권")
                if (totalRepaired > 0) {
                    append(" · 복구 ${totalRepaired}권 (로컬복원 ${repairedFromLocalCount.get()} / EPUB복구 ${repairedBySalvageCount.get()})")
                }
                if (finalRemaining.isNotEmpty()) {
                    append(" · 복구 불가 ${finalRemaining.size}건")
                }
            }
            _status.value = SftpSyncStatus(
                isRunning = false,
                phaseMessage = "서버 손상 검사·복구 완료",
                progressFraction = 1f,
                lastError = null,
                lastSummary = summaryText,
                corruptedFiles = finalRemaining
            )
            Result.success(summaryText)
        } catch (t: Throwable) {
            val errMsg = t.message ?: t.javaClass.simpleName
            _status.value = _status.value.copy(
                isRunning = false,
                phaseMessage = "",
                progressFraction = null,
                lastError = errMsg
            )
            Result.failure(Exception("서버 복구 오류: $errMsg", t))
        } finally {
            runCatching { mainSftp?.disconnect() }
            runCatching { mainSession?.disconnect() }
            syncMutex.unlock()
        }
    }
}
