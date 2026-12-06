package com.rebook.app.data.sync

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpException
import com.rebook.app.data.local.entity.AnnotationEntity
import com.rebook.app.data.local.entity.BookEntity
import com.rebook.app.data.repository.LibraryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.Properties

data class SftpSyncStatus(
    val isRunning: Boolean = false,
    val phaseMessage: String = "",
    val progressFraction: Float? = null,
    val lastError: String? = null,
    val lastSummary: String? = null
)

data class SftpSyncSummary(
    val downloadedBooks: Int = 0,
    val uploadedBooks: Int = 0,
    val updatedProgressCount: Int = 0,
    val mergedAnnotationsCount: Int = 0,
    val skippedExisting: Int = 0
) {
    fun toKoreanSummary(): String =
        "다운로드 ${downloadedBooks}권 · 업로드 ${uploadedBooks}권 · 진행도 ${updatedProgressCount}건 · 노트/하이라이트 ${mergedAnnotationsCount}건 병합"
}

/**
 * Conflict-safe, non-destructive bidirectional SFTP sync engine.
 *
 * Five-layer data-loss prevention:
 * 1) Non-destructive by default: NEVER auto-deletes local or remote books on missing entries.
 * 2) Fail-closed remote scan: any network error during directory scan aborts before touching disk/DB.
 * 3) Atomic `.part` transfers: downloads and uploads write to `<name>.part`, verify exact byte size,
 *    and only then atomically rename into place.
 * 4) Fingerprint-based Room DB upsert matching (filename + size) preserves existing book IDs/notes.
 * 5) Timestamp-ordered progress merge + set-union annotation merge so notes from multiple devices
 *    never overwrite or erase each other.
 */
class SftpSyncManager(
    private val context: Context,
    private val libraryRepository: LibraryRepository,
    private val configRepository: SftpConfigRepository
) {
    companion object {
        private val SUPPORTED_EXTS = setOf("epub", "pdf", "txt", "md")
        private const val META_DIR = ".rebook_sync"
        private const val STATE_FILE = "state_v1.json"
        private const val CONNECT_TIMEOUT_MS = 12_000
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
                    // May already exist due to race or permission boundary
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

    private fun resolveBookDisplayFileName(book: BookEntity): String {
        val uriStr = book.sourceUri.orEmpty()
        if (uriStr.startsWith("file://")) {
            val name = File(Uri.parse(uriStr).path.orEmpty()).name
            if (name.isNotBlank()) return name
        } else if (uriStr.startsWith("content://")) {
            runCatching {
                context.contentResolver.query(Uri.parse(uriStr), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val n = cursor.getString(0)
                            if (!n.isNullOrBlank()) return n
                        }
                    }
            }
        } else if (uriStr.isNotBlank()) {
            val name = File(uriStr).name
            if (name.isNotBlank()) return name
        }
        val safeTitle = book.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "book_${book.id}" }
        val ext = book.format.lowercase(Locale.US)
        return if (safeTitle.lowercase(Locale.US).endsWith(".$ext")) safeTitle else "$safeTitle.$ext"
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
            Result.success("연결 성공! 원격 폴더($root) 확인 완료 (${entries.size}개 항목)")
        } catch (t: Throwable) {
            Result.failure(Exception("SFTP 연결 실패: ${t.message ?: t.javaClass.simpleName}", t))
        } finally {
            runCatching { sftp?.disconnect() }
            runCatching { session?.disconnect() }
        }
    }

    suspend fun syncNow(configOverride: SftpConfig? = null): Result<SftpSyncSummary> = withContext(Dispatchers.IO) {
        if (!syncMutex.tryLock()) {
            return@withContext Result.failure(IllegalStateException("이미 동기화가 진행 중입니다."))
        }
        var session: Session? = null
        var sftp: ChannelSftp? = null
        try {
            val config = configOverride ?: configRepository.getConfig()
            if (!config.isConfigured) {
                return@withContext Result.failure(IllegalArgumentException("SFTP 서버 설정이 완료되지 않았습니다."))
            }

            _status.value = SftpSyncStatus(isRunning = true, phaseMessage = "SFTP 서버 연결 중…")
            val opened = openSftpSession(config)
            session = opened.first
            sftp = opened.second

            val remoteRoot = normalizeRemoteRoot(config.remotePath)
            ensureRemoteDir(sftp, remoteRoot)

            // Phase 1: Fail-Closed full remote scan (if anything fails here, abort before touching local disk/DB)
            _status.value = SftpSyncStatus(isRunning = true, phaseMessage = "원격 서재 스캔 중…")
            val remoteBooks = mutableListOf<RemoteFileEntry>()
            scanRemoteBooksStrict(sftp, remoteRoot, "", remoteBooks)

            val localRootDir = File(context.filesDir, "sftp_library").apply { mkdirs() }
            var localBooks = libraryRepository.getAllBooksSnapshot()

            val localNameSizeSet = localBooks.mapNotNull { b ->
                if (b.sourceUri.isNullOrBlank()) null
                else resolveBookDisplayFileName(b).lowercase(Locale.US) to b.fileSizeBytes
            }.toHashSet()

            var downloaded = 0
            var uploaded = 0
            var skipped = 0

            // Phase 2: Safe Atomic Download (Server -> Local, non-destructive)
            if (config.syncDownload && remoteBooks.isNotEmpty()) {
                val toDownload = remoteBooks.filter { r ->
                    val localFile = File(localRootDir, r.relPath)
                    val alreadyOnDisk = localFile.isFile && localFile.length() == r.size
                    val alreadyInDb = (r.fileName.lowercase(Locale.US) to r.size) in localNameSizeSet
                    if (alreadyOnDisk && alreadyInDb) {
                        skipped++
                        false
                    } else {
                        true
                    }
                }

                toDownload.forEachIndexed { idx, remote ->
                    _status.value = SftpSyncStatus(
                        isRunning = true,
                        phaseMessage = "책 다운로드 중 (${idx + 1}/${toDownload.size}): ${remote.fileName}",
                        progressFraction = (idx.toFloat() / toDownload.size.coerceAtLeast(1))
                    )
                    val destFile = File(localRootDir, remote.relPath)
                    destFile.parentFile?.mkdirs()

                    // Download atomically via .part file and verify exact byte size
                    val needTransfer = !(destFile.isFile && destFile.length() == remote.size)
                    var fileReady = !needTransfer
                    if (needTransfer) {
                        val partFile = File(destFile.parentFile, "${destFile.name}.part")
                        runCatching { partFile.delete() }
                        try {
                            FileOutputStream(partFile).use { fos ->
                                sftp.get(remote.fullPath, fos)
                            }
                            if (partFile.isFile && partFile.length() == remote.size && partFile.length() > 0L) {
                                if (destFile.exists()) destFile.delete()
                                if (partFile.renameTo(destFile)) {
                                    fileReady = true
                                } else {
                                    partFile.delete()
                                }
                            } else {
                                partFile.delete()
                            }
                        } catch (_: Throwable) {
                            runCatching { partFile.delete() }
                        }
                    }

                    if (fileReady && destFile.isFile) {
                        val importedId = libraryRepository.importSyncedLocalFile(
                            file = destFile,
                            folderPath = remote.folderPath
                        )
                        if (importedId != null) {
                            downloaded++
                            localNameSizeSet.add(remote.fileName.lowercase(Locale.US) to remote.size)
                        }
                    }
                }
            }

            // Refresh local books snapshot after downloads
            localBooks = libraryRepository.getAllBooksSnapshot()

            // Phase 3: Safe Atomic Upload (Local -> Server, non-destructive)
            if (config.syncUpload) {
                val remoteByRel = remoteBooks.associateBy { it.relPath.lowercase(Locale.US) }
                val remoteByNameSize = remoteBooks.map { it.fileName.lowercase(Locale.US) to it.size }.toHashSet()

                val uploadCandidates = localBooks.filter { book ->
                    val src = book.sourceUri
                    if (src.isNullOrBlank()) return@filter false
                    val fname = resolveBookDisplayFileName(book)
                    val ext = fname.substringAfterLast('.', "").lowercase(Locale.US)
                    if (ext !in SUPPORTED_EXTS) return@filter false

                    val folder = book.folderPath.trim('/').let {
                        if (it.equals("Inbox", ignoreCase = true) || it.equals("Library", ignoreCase = true)) "" else it
                    }
                    val relPath = if (folder.isEmpty()) fname else "$folder/$fname"
                    val existsExact = relPath.lowercase(Locale.US) in remoteByRel
                    val existsSame = book.fileSizeBytes > 0L && (fname.lowercase(Locale.US) to book.fileSizeBytes) in remoteByNameSize
                    !existsExact && !existsSame
                }

                uploadCandidates.forEachIndexed { idx, book ->
                    val fname = resolveBookDisplayFileName(book)
                    _status.value = SftpSyncStatus(
                        isRunning = true,
                        phaseMessage = "책 업로드 중 (${idx + 1}/${uploadCandidates.size}): $fname",
                        progressFraction = (idx.toFloat() / uploadCandidates.size.coerceAtLeast(1))
                    )
                    val folder = book.folderPath.trim('/').let {
                        if (it.equals("Inbox", ignoreCase = true) || it.equals("Library", ignoreCase = true)) "" else it
                    }
                    val remoteDir = if (folder.isEmpty()) remoteRoot else joinRemote(remoteRoot, folder)
                    ensureRemoteDir(sftp, remoteDir)

                    val finalRemotePath = joinRemote(remoteDir, fname)
                    val partRemotePath = "$finalRemotePath.part"

                    // Copy to local temp first to know exact byte count even for SAF content:// URIs
                    val tmpUpload = File.createTempFile("rebook_up_", ".tmp", context.cacheDir)
                    try {
                        val ins = openLocalBookInputStream(book.sourceUri.orEmpty())
                        if (ins != null) {
                            ins.use { input ->
                                FileOutputStream(tmpUpload).use { fos ->
                                    input.copyTo(fos, bufferSize = 64 * 1024)
                                }
                            }
                            val expectedSize = tmpUpload.length()
                            if (expectedSize > 0L) {
                                FileInputStream(tmpUpload).use { fis ->
                                    sftp.put(fis, partRemotePath, ChannelSftp.OVERWRITE)
                                }
                                val remoteStatSize = runCatching { sftp.stat(partRemotePath).size }.getOrDefault(-1L)
                                if (remoteStatSize == expectedSize) {
                                    // Avoid overwriting if another device just uploaded the same file
                                    val alreadyExists = runCatching { sftp.stat(finalRemotePath) }.isSuccess
                                    if (!alreadyExists) {
                                        sftp.rename(partRemotePath, finalRemotePath)
                                        uploaded++
                                    } else {
                                        runCatching { sftp.rm(partRemotePath) }
                                    }
                                } else {
                                    runCatching { sftp.rm(partRemotePath) }
                                }
                            }
                        }
                    } catch (_: Throwable) {
                        runCatching { sftp.rm(partRemotePath) }
                    } finally {
                        runCatching { tmpUpload.delete() }
                    }
                }
            }

            // Phase 4: Conflict-Safe Bidirectional Progress & Annotations Merge
            var updatedProgress = 0
            var mergedAnnotations = 0
            if (config.syncProgressAndNotes) {
                _status.value = SftpSyncStatus(isRunning = true, phaseMessage = "읽기 위치 및 하이라이트/포스트잇 병합 중…")
                val metaDirPath = joinRemote(remoteRoot, META_DIR)
                ensureRemoteDir(sftp, metaDirPath)
                val stateRemotePath = joinRemote(metaDirPath, STATE_FILE)
                val statePartPath = "$stateRemotePath.part"

                // Read existing remote state JSON if present
                val remoteStateJson = runCatching {
                    val baos = ByteArrayOutputStream()
                    sftp.get(stateRemotePath, baos)
                    JSONObject(baos.toString("UTF-8"))
                }.getOrElse { JSONObject() }

                val remoteBooksObj = remoteStateJson.optJSONObject("books") ?: JSONObject()
                val mergedBooksObj = JSONObject()

                // Preserve any remote entries for books not currently on this device (never drop!)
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

                    // 1) Progress merge (latest lastReadAt wins)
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

                    // 2) Annotation set-union merge (never overwrites or deletes notes from either side)
                    fun annKey(type: String, ch: Int, para: Int, excerpt: String, note: String): String =
                        "$type|$ch|$para|${excerpt.trim()}|${note.trim()}"

                    val localAnnKeys = localAnns.map {
                        annKey(it.type, it.chapterIndex, it.paragraphIndex, it.excerpt, it.note)
                    }.toHashSet()

                    val mergedAnnArray = JSONArray()
                    val emittedKeys = HashSet<String>()

                    // Add all local annotations first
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

                    // Pull remote annotations missing locally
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
                sftp.put(ByteArrayInputStream(bytes), statePartPath, ChannelSftp.OVERWRITE)
                val verifiedSize = runCatching { sftp.stat(statePartPath).size }.getOrDefault(-1L)
                if (verifiedSize == bytes.size.toLong()) {
                    runCatching { sftp.rm(stateRemotePath) }
                    sftp.rename(statePartPath, stateRemotePath)
                } else {
                    runCatching { sftp.rm(statePartPath) }
                }
            }

            val summary = SftpSyncSummary(
                downloadedBooks = downloaded,
                uploadedBooks = uploaded,
                updatedProgressCount = updatedProgress,
                mergedAnnotationsCount = mergedAnnotations,
                skippedExisting = skipped
            )
            val summaryText = summary.toKoreanSummary()
            configRepository.recordSyncResult(System.currentTimeMillis(), summaryText)
            _status.value = SftpSyncStatus(
                isRunning = false,
                phaseMessage = "동기화 완료",
                progressFraction = 1f,
                lastError = null,
                lastSummary = summaryText
            )
            Result.success(summary)
        } catch (t: Throwable) {
            val errMsg = t.message ?: t.javaClass.simpleName
            _status.value = SftpSyncStatus(
                isRunning = false,
                phaseMessage = "",
                progressFraction = null,
                lastError = errMsg
            )
            Result.failure(Exception("동기화 오류: $errMsg", t))
        } finally {
            runCatching { sftp?.disconnect() }
            runCatching { session?.disconnect() }
            syncMutex.unlock()
        }
    }
}
