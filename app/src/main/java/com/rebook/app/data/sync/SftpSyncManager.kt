package com.rebook.app.data.sync

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.SftpProgressMonitor
import com.rebook.app.data.local.dao.SyncBaselineDao
import com.rebook.app.data.local.entity.AnnotationEntity
import com.rebook.app.data.local.entity.BookEntity
import com.rebook.app.data.local.entity.ReadingSessionEntity
import com.rebook.app.data.local.entity.SyncBaselineEntity
import com.rebook.app.data.preferences.ReaderPreferencesRepository
import com.rebook.app.data.repository.LibraryRepository
import com.rebook.app.domain.model.CustomThemeCodec
import com.rebook.app.domain.model.CustomThemePreset
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.domain.model.ReaderFontFamily
import com.rebook.app.domain.model.ReaderSettings
import com.rebook.app.domain.model.ReaderTheme
import com.rebook.app.domain.model.ReadingMode
import com.rebook.app.domain.model.TextAlignMode
import com.rebook.app.domain.model.VerticalAlignMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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

data class ActivitySyncStatus(
    val isSyncing: Boolean = false,
    val lastSyncedAt: Long = 0L,
    val lastSummary: String? = null,
    val lastError: String? = null
)

data class SftpSyncSummary(
    val downloadedBooks: Int = 0,
    val uploadedBooks: Int = 0,
    val movedLocalBooks: Int = 0,
    val movedRemoteBooks: Int = 0,
    val repairedRemoteBooks: Int = 0,
    val updatedProgressCount: Int = 0,
    val mergedAnnotationsCount: Int = 0,
    val mergedSessionsCount: Int = 0,
    val readerSettingsSynced: Boolean = false,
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
        if (movedLocalBooks > 0) {
            parts.add("로컬 이동 ${movedLocalBooks}권")
        }
        if (movedRemoteBooks > 0) {
            parts.add("서버 이동 ${movedRemoteBooks}권")
        }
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
        if (mergedSessionsCount > 0) {
            parts.add("독서기록 ${mergedSessionsCount}건")
        }
        if (readerSettingsSynced) {
            parts.add("책설정 동기화")
        }
        if (corruptedFiles.isNotEmpty()) {
            parts.add("손상 ${corruptedFiles.size}건 감지")
        }
        return parts.joinToString(" · ")
    }
}

/**
 * High-speed parallel, conflict-safe, strictly non-destructive bidirectional SFTP sync engine.
 *
 * Features:
 * - Content-hash + 3-way baseline sync: tracks folder moves & renames on both server and local
 *   without ever duplicating books or deleting any book file
 * - Multi-worker parallel SFTP transfers (up to 6 concurrent sessions/channels + 256KB buffers)
 * - Parallel Rust native metadata/cover/hash indexing
 * - External SD card / SAF folder target support (`localTreeUri`) with atomic OS moves & `.part` staging
 * - Format-aware file integrity verification (EPUB ZIP structure, PDF PdfRenderer, TXT/MD check)
 *   and exportable corrupted-file report list
 * - Strictly non-destructive & fail-closed design: never auto-deletes books on either side
 */
class SftpSyncManager(
    private val context: Context,
    private val libraryRepository: LibraryRepository,
    private val configRepository: SftpConfigRepository,
    private val syncBaselineDao: SyncBaselineDao,
    private val preferencesRepository: ReaderPreferencesRepository
) {
    companion object {
        private val SUPPORTED_EXTS = setOf("epub", "pdf", "txt", "md")
        private const val META_DIR = ".rebook_sync"
        private const val CORRUPTED_BACKUP_DIR = ".rebook_corrupted_backup"
        private const val STATE_FILE = "state_v1.json"
        private const val ACTIVITY_FILE = "activity_v1.json"
        private const val SETTINGS_FILE = "reader_settings_v1.json"
        private const val MANIFEST_FILE = "manifest_v2.json"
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
    private val activitySyncMutex = Mutex()
    private val autoSyncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var autoActivitySyncJob: Job? = null
    private val _status = MutableStateFlow(SftpSyncStatus())
    val status: StateFlow<SftpSyncStatus> = _status.asStateFlow()
    private val _activityStatus = MutableStateFlow(ActivitySyncStatus())
    val activityStatus: StateFlow<ActivitySyncStatus> = _activityStatus.asStateFlow()

    /**
     * Schedules a lightweight, strictly non-destructive background SFTP sync for
     * reading time/sessions (독서 시간·기록), daily reading goal (하루 독서 목표),
     * reading progress, and annotations whenever updated.
     * Runs ONLY if SFTP is configured and reachable; silently yields when offline or full sync is running.
     */
    fun scheduleAutoActivitySync(immediate: Boolean = false) {
        autoActivitySyncJob?.cancel()
        autoActivitySyncJob = autoSyncScope.launch {
            if (!immediate) {
                delay(2_000L)
            }
            syncActivityAndRecordsNow(manual = false)
        }
    }

    /**
     * Fast standalone SFTP sync of reading activity (`.rebook_sync/activity_v1.json`) and
     * reading progress/annotations (`.rebook_sync/state_v1.json`).
     * Never transfers or deletes any book files; completes in <1s.
     *
     * @param manual true when user taps the manual sync button (surfaces errors clearly).
     */
    suspend fun syncActivityAndRecordsNow(manual: Boolean = true): Result<String> = withContext(Dispatchers.IO) {
        val config = runCatching { configRepository.getConfig() }.getOrNull()
        if (config == null || !config.isConfigured) {
            val msg = "SFTP 서버가 설정되지 않았습니다."
            if (manual) {
                _activityStatus.value = _activityStatus.value.copy(isSyncing = false, lastError = msg)
            }
            return@withContext Result.failure(IllegalStateException(msg))
        }
        if (!manual && !config.syncProgressAndNotes && !config.syncReaderSettings) {
            return@withContext Result.success("진행도·기록·책설정 동기화 꺼짐")
        }
        if (syncMutex.isLocked) {
            return@withContext Result.failure(IllegalStateException("전체 SFTP 동기화가 진행 중입니다."))
        }
        if (!activitySyncMutex.tryLock()) {
            return@withContext Result.failure(IllegalStateException("이미 독서 기록 동기화가 진행 중입니다."))
        }

        _activityStatus.value = _activityStatus.value.copy(isSyncing = true, lastError = null)
        var session: Session? = null
        var sftp: ChannelSftp? = null
        try {
            val opened = openSftpSession(config)
            session = opened.first
            sftp = opened.second
            val remoteRoot = normalizeRemoteRoot(config.remotePath)
            ensureRemoteDir(sftp, remoteRoot)

            val parts = mutableListOf<String>()
            if (manual || config.syncProgressAndNotes) {
                val (mergedSessions, goalUpdated, totalSyncedSessions, effGoal) =
                    mergeActivityAndGoalOnChannel(sftp, remoteRoot)
                val (updatedProgress, mergedAnnotations) =
                    mergeProgressAndAnnotationsOnChannel(sftp, remoteRoot)
                if (mergedSessions > 0) parts.add("독서기록 +${mergedSessions}건")
                parts.add("총 ${totalSyncedSessions}건")
                parts.add("목표 ${effGoal}분" + if (goalUpdated) "(갱신)" else "")
                if (updatedProgress > 0) parts.add("진행도 ${updatedProgress}건")
                if (mergedAnnotations > 0) parts.add("노트 +${mergedAnnotations}건")
            }
            if (config.syncReaderSettings) {
                val settingsRes = mergeReaderSettingsOnChannel(sftp, remoteRoot)
                parts.add(
                    when {
                        settingsRes.settingsUpdatedLocally && settingsRes.mergedThemesCount > 0 ->
                            "책설정(갱신)·테마+${settingsRes.mergedThemesCount}"
                        settingsRes.settingsUpdatedLocally -> "책설정(갱신)"
                        settingsRes.mergedThemesCount > 0 -> "책설정·테마+${settingsRes.mergedThemesCount}"
                        else -> "책설정 동기화"
                    }
                )
            }
            val summary = parts.joinToString(" · ")

            _activityStatus.value = ActivitySyncStatus(
                isSyncing = false,
                lastSyncedAt = System.currentTimeMillis(),
                lastSummary = summary,
                lastError = null
            )
            Result.success(summary)
        } catch (t: Throwable) {
            val errMsg = t.message ?: t.javaClass.simpleName
            _activityStatus.value = _activityStatus.value.copy(
                isSyncing = false,
                lastError = if (manual) "동기화 실패: $errMsg" else "자동 동기화 대기 (연결 불가: $errMsg)"
            )
            Result.failure(Exception(errMsg, t))
        } finally {
            runCatching { sftp?.disconnect() }
            runCatching { session?.disconnect() }
            activitySyncMutex.unlock()
        }
    }

    private fun writeJsonAtomicallyWithFallback(
        sftp: ChannelSftp,
        finalRemotePath: String,
        bytes: ByteArray
    ) {
        val partPath = "$finalRemotePath.part"
        val committed = runCatching {
            sftp.put(ByteArrayInputStream(bytes), partPath, ChannelSftp.OVERWRITE)
            val verifiedSize = runCatching { sftp.stat(partPath).size }.getOrDefault(-1L)
            if (verifiedSize == bytes.size.toLong()) {
                runCatching { sftp.rm(finalRemotePath) }
                sftp.rename(partPath, finalRemotePath)
                true
            } else {
                runCatching { sftp.rm(partPath) }
                false
            }
        }.getOrDefault(false)
        if (!committed) {
            runCatching { sftp.rm(partPath) }
            sftp.put(ByteArrayInputStream(bytes), finalRemotePath, ChannelSftp.OVERWRITE)
        }
    }

    private data class ActivityMergeResult(
        val mergedSessionsCount: Int,
        val goalUpdatedLocally: Boolean,
        val totalSessionsCount: Int,
        val effectiveGoalMinutes: Int
    )

    private data class ReaderSettingsMergeResult(
        val settingsUpdatedLocally: Boolean,
        val mergedThemesCount: Int
    )

    /**
     * Strictly non-destructive bidirectional sync of in-book typography/spacing/appearance settings
     * and custom themes (`.rebook_sync/reader_settings_v1.json`).
     * - Scalar reader settings (letter spacing, font size, line height, margins, text style, etc.):
     *   Last-Write-Wins by `settingsUpdatedAt`.
     * - Custom reader/app themes: non-destructive union merge by id/name (newer `updatedAt` wins on same theme).
     */
    private suspend fun mergeReaderSettingsOnChannel(
        sftp: ChannelSftp,
        remoteRoot: String
    ): ReaderSettingsMergeResult {
        val metaDirPath = joinRemote(remoteRoot, META_DIR)
        ensureRemoteDir(sftp, metaDirPath)
        val settingsRemotePath = joinRemote(metaDirPath, SETTINGS_FILE)

        val remoteJson = runCatching {
            val baos = ByteArrayOutputStream()
            sftp.get(settingsRemotePath, baos)
            JSONObject(baos.toString("UTF-8"))
        }.getOrElse { JSONObject() }

        val (localSettings, localUpdatedAt) = preferencesRepository.getReaderSettingsWithTimestamp()
        val remoteSettingsObj = remoteJson.optJSONObject("settings")
        val remoteUpdatedAt = remoteJson.optLong("settingsUpdatedAt", 0L)

        var effSettings = localSettings
        var effUpdatedAt = localUpdatedAt
        var settingsUpdatedLocally = false

        val remoteWins = remoteSettingsObj != null && (
            remoteUpdatedAt > localUpdatedAt ||
                (localUpdatedAt == 0L && remoteUpdatedAt > 0L)
            )

        if (remoteWins && remoteSettingsObj != null) {
            effSettings = applyRemoteSettingsJson(localSettings, remoteSettingsObj)
            effUpdatedAt = if (remoteUpdatedAt > 0L) remoteUpdatedAt else System.currentTimeMillis()
            preferencesRepository.applySyncedReaderSettings(effSettings, effUpdatedAt)
            settingsUpdatedLocally = true
        } else if (effUpdatedAt == 0L) {
            effUpdatedAt = System.currentTimeMillis()
            preferencesRepository.applySyncedReaderSettings(effSettings, effUpdatedAt)
        }

        // Union-merge custom reader themes & custom app themes (never deletes any theme)
        fun mergeThemes(
            localList: List<CustomThemePreset>,
            remoteArr: JSONArray?,
            isAppTheme: Boolean
        ): Pair<List<CustomThemePreset>, Int> {
            val merged = localList.toMutableList()
            var addedOrUpdated = 0
            if (remoteArr != null) {
                for (i in 0 until remoteArr.length()) {
                    val obj = remoteArr.optJSONObject(i) ?: continue
                    val incoming = CustomThemeCodec.parseOne(obj, defaultIsAppTheme = isAppTheme) ?: continue
                    val idx = merged.indexOfFirst {
                        it.id == incoming.id || it.name.equals(incoming.name, ignoreCase = true)
                    }
                    if (idx < 0) {
                        merged.add(incoming.copy(isAppTheme = isAppTheme))
                        addedOrUpdated++
                    } else if (incoming.updatedAt > merged[idx].updatedAt) {
                        merged[idx] = incoming.copy(isAppTheme = isAppTheme)
                        addedOrUpdated++
                    }
                }
            }
            return merged to addedOrUpdated
        }

        val localReaderThemes = preferencesRepository.getCustomThemesSnapshot(isAppTheme = false)
        val localAppThemes = preferencesRepository.getCustomThemesSnapshot(isAppTheme = true)
        val (mergedReaderThemes, readerThemesChanged) = mergeThemes(
            localReaderThemes,
            remoteJson.optJSONArray("customReaderThemes"),
            isAppTheme = false
        )
        val (mergedAppThemes, appThemesChanged) = mergeThemes(
            localAppThemes,
            remoteJson.optJSONArray("customAppThemes"),
            isAppTheme = true
        )
        if (readerThemesChanged > 0) {
            preferencesRepository.replaceCustomThemesFromSync(mergedReaderThemes, isAppTheme = false)
        }
        if (appThemesChanged > 0) {
            preferencesRepository.replaceCustomThemesFromSync(mergedAppThemes, isAppTheme = true)
        }

        val outJson = JSONObject().apply {
            put("version", 1)
            put("updatedAt", System.currentTimeMillis())
            put("settingsUpdatedAt", effUpdatedAt)
            put("settings", encodeReaderSettingsJson(effSettings))
            put("customReaderThemes", JSONArray().apply {
                mergedReaderThemes.forEach { put(CustomThemeCodec.encodeOne(it)) }
            })
            put("customAppThemes", JSONArray().apply {
                mergedAppThemes.forEach { put(CustomThemeCodec.encodeOne(it)) }
            })
        }
        writeJsonAtomicallyWithFallback(sftp, settingsRemotePath, outJson.toString(2).toByteArray(Charsets.UTF_8))

        return ReaderSettingsMergeResult(
            settingsUpdatedLocally = settingsUpdatedLocally,
            mergedThemesCount = readerThemesChanged + appThemesChanged
        )
    }

    private fun encodeReaderSettingsJson(s: ReaderSettings): JSONObject = JSONObject().apply {
        put("readerTheme", s.readerTheme.name)
        put("fontFamily", s.fontFamily.name)
        val customFontName = s.customFontPath?.substringAfterLast('/')?.ifBlank { null }
        if (customFontName != null) put("customFontName", customFontName) else put("customFontName", JSONObject.NULL)
        put("fontSizeSp", s.fontSizeSp.toDouble())
        put("letterSpacingSp", s.letterSpacingSp.toDouble())
        put("lineHeightMultiplier", s.lineHeightMultiplier.toDouble())
        put("paragraphSpacingDp", s.paragraphSpacingDp.toDouble())
        put("horizontalMarginDp", s.horizontalMarginDp.toDouble())
        put("verticalMarginDp", s.verticalMarginDp.toDouble())
        put("marginLeftDp", s.marginLeftDp.toDouble())
        put("marginRightDp", s.marginRightDp.toDouble())
        put("marginTopDp", s.marginTopDp.toDouble())
        put("marginBottomDp", s.marginBottomDp.toDouble())
        if (s.customBackgroundHex != null) put("customBackgroundHex", s.customBackgroundHex) else put("customBackgroundHex", JSONObject.NULL)
        if (s.customTextColorHex != null) put("customTextColorHex", s.customTextColorHex) else put("customTextColorHex", JSONObject.NULL)
        put("readingMode", s.readingMode.name)
        put("pageTurnDirection", s.pageTurnDirection.name)
        put("splitLongParagraphsInPaged", s.splitLongParagraphsInPaged)
        put("epubColumnsPerScreen", s.epubColumnsPerScreen)
        put("epubCenterEachColumn", s.epubCenterEachColumn)
        put("epubOriginalCssMode", s.epubOriginalCssMode)
        put("textAlignMode", s.textAlignMode.name)
        put("textBold", s.textBold)
        put("textItalic", s.textItalic)
        put("textUnderline", s.textUnderline)
        put("textShadow", s.textShadow)
        put("textAntiAlias", s.textAntiAlias)
        put("breakByCharacter", s.breakByCharacter)
        put("tightSpacing", s.tightSpacing)
        put("verticalAlignMode", s.verticalAlignMode.name)
        put("verticalTextMode", s.verticalTextMode)
        put("readingLineMode", s.readingLineMode)
        put("warmthAlpha", s.warmthAlpha.toDouble())
        put("bionicReading", s.bionicReading)
        put("focusMode", s.focusMode)
    }

    private fun applyRemoteSettingsJson(base: ReaderSettings, obj: JSONObject): ReaderSettings {
        fun optFloat(key: String, fallback: Float): Float =
            if (obj.has(key) && !obj.isNull(key)) obj.optDouble(key, fallback.toDouble()).toFloat().takeIf { it.isFinite() } ?: fallback else fallback
        fun optLongNullable(key: String, fallback: Long?): Long? = when {
            !obj.has(key) -> fallback
            obj.isNull(key) -> null
            else -> obj.optLong(key)
        }
        val remoteFontName = if (obj.has("customFontName") && !obj.isNull("customFontName")) {
            obj.optString("customFontName").ifBlank { null }
        } else null
        val resolvedCustomFontPath = when {
            !obj.has("customFontName") -> base.customFontPath
            remoteFontName == null -> null
            else -> preferencesRepository.resolveCustomFontByFileName(remoteFontName) ?: base.customFontPath
        }
        val mLeft = optFloat("marginLeftDp", base.marginLeftDp).coerceIn(0f, 200f)
        val mRight = optFloat("marginRightDp", base.marginRightDp).coerceIn(0f, 200f)
        val mTop = optFloat("marginTopDp", base.marginTopDp).coerceIn(0f, 200f)
        val mBottom = optFloat("marginBottomDp", base.marginBottomDp).coerceIn(0f, 200f)

        return base.copy(
            readerTheme = obj.optString("readerTheme").let { runCatching { ReaderTheme.valueOf(it) }.getOrNull() } ?: base.readerTheme,
            fontFamily = obj.optString("fontFamily").let { runCatching { ReaderFontFamily.valueOf(it) }.getOrNull() } ?: base.fontFamily,
            customFontPath = resolvedCustomFontPath,
            fontSizeSp = optFloat("fontSizeSp", base.fontSizeSp).coerceIn(12f, 34f),
            letterSpacingSp = optFloat("letterSpacingSp", base.letterSpacingSp).coerceIn(-0.5f, 4.0f),
            lineHeightMultiplier = optFloat("lineHeightMultiplier", base.lineHeightMultiplier).coerceIn(1.1f, 2.4f),
            paragraphSpacingDp = optFloat("paragraphSpacingDp", base.paragraphSpacingDp).coerceIn(0f, 200f),
            marginLeftDp = mLeft,
            marginRightDp = mRight,
            marginTopDp = mTop,
            marginBottomDp = mBottom,
            horizontalMarginDp = optFloat("horizontalMarginDp", (mLeft + mRight) / 2f).coerceIn(0f, 200f),
            verticalMarginDp = optFloat("verticalMarginDp", (mTop + mBottom) / 2f).coerceIn(0f, 200f),
            customBackgroundHex = optLongNullable("customBackgroundHex", base.customBackgroundHex),
            customTextColorHex = optLongNullable("customTextColorHex", base.customTextColorHex),
            readingMode = obj.optString("readingMode").let { runCatching { ReadingMode.valueOf(it) }.getOrNull() } ?: base.readingMode,
            pageTurnDirection = obj.optString("pageTurnDirection").let { runCatching { PageTurnDirection.valueOf(it) }.getOrNull() } ?: base.pageTurnDirection,
            splitLongParagraphsInPaged = if (obj.has("splitLongParagraphsInPaged")) obj.optBoolean("splitLongParagraphsInPaged", base.splitLongParagraphsInPaged) else base.splitLongParagraphsInPaged,
            epubColumnsPerScreen = if (obj.has("epubColumnsPerScreen")) obj.optInt("epubColumnsPerScreen", base.epubColumnsPerScreen).coerceIn(0, 3) else base.epubColumnsPerScreen,
            epubCenterEachColumn = if (obj.has("epubCenterEachColumn")) obj.optBoolean("epubCenterEachColumn", base.epubCenterEachColumn) else base.epubCenterEachColumn,
            epubOriginalCssMode = if (obj.has("epubOriginalCssMode")) obj.optBoolean("epubOriginalCssMode", base.epubOriginalCssMode) else base.epubOriginalCssMode,
            textAlignMode = obj.optString("textAlignMode").let { runCatching { TextAlignMode.valueOf(it) }.getOrNull() } ?: base.textAlignMode,
            textBold = if (obj.has("textBold")) obj.optBoolean("textBold", base.textBold) else base.textBold,
            textItalic = if (obj.has("textItalic")) obj.optBoolean("textItalic", base.textItalic) else base.textItalic,
            textUnderline = if (obj.has("textUnderline")) obj.optBoolean("textUnderline", base.textUnderline) else base.textUnderline,
            textShadow = if (obj.has("textShadow")) obj.optBoolean("textShadow", base.textShadow) else base.textShadow,
            textAntiAlias = if (obj.has("textAntiAlias")) obj.optBoolean("textAntiAlias", base.textAntiAlias) else base.textAntiAlias,
            breakByCharacter = if (obj.has("breakByCharacter")) obj.optBoolean("breakByCharacter", base.breakByCharacter) else base.breakByCharacter,
            tightSpacing = if (obj.has("tightSpacing")) obj.optBoolean("tightSpacing", base.tightSpacing) else base.tightSpacing,
            verticalAlignMode = obj.optString("verticalAlignMode").let { runCatching { VerticalAlignMode.valueOf(it) }.getOrNull() } ?: base.verticalAlignMode,
            verticalTextMode = if (obj.has("verticalTextMode")) obj.optBoolean("verticalTextMode", base.verticalTextMode) else base.verticalTextMode,
            readingLineMode = if (obj.has("readingLineMode")) obj.optInt("readingLineMode", base.readingLineMode).coerceIn(0, 1) else base.readingLineMode,
            warmthAlpha = optFloat("warmthAlpha", base.warmthAlpha).coerceIn(0f, 0.35f),
            bionicReading = if (obj.has("bionicReading")) obj.optBoolean("bionicReading", base.bionicReading) else base.bionicReading,
            focusMode = if (obj.has("focusMode")) obj.optBoolean("focusMode", base.focusMode) else base.focusMode
        )
    }

    /**
     * Strictly non-destructive bidirectional merge of reading sessions & daily reading goal
     * over an already-open SFTP channel (`.rebook_sync/activity_v1.json`).
     */
    private suspend fun mergeActivityAndGoalOnChannel(
        sftp: ChannelSftp,
        remoteRoot: String
    ): ActivityMergeResult {
        val metaDirPath = joinRemote(remoteRoot, META_DIR)
        ensureRemoteDir(sftp, metaDirPath)
        val activityRemotePath = joinRemote(metaDirPath, ACTIVITY_FILE)

        val remoteJson = runCatching {
            val baos = ByteArrayOutputStream()
            sftp.get(activityRemotePath, baos)
            JSONObject(baos.toString("UTF-8"))
        }.getOrElse { JSONObject() }

        // 1) Daily Reading Goal — Last-Write-Wins by updatedAt timestamp (handles pre-v1.27.46 0L timestamps cleanly)
        val (localGoal, localGoalUpdatedAt) = preferencesRepository.getDailyGoalWithTimestamp()
        val remoteGoal = remoteJson.optInt("dailyGoalMinutes", 0)
        val remoteGoalUpdatedAt = remoteJson.optLong("dailyGoalUpdatedAt", 0L)

        var effGoal = localGoal
        var effGoalUpdatedAt = localGoalUpdatedAt
        var goalUpdatedLocally = false
        val remoteGoalWins = remoteGoal in 5..600 && (
            remoteGoalUpdatedAt > localGoalUpdatedAt ||
                (localGoalUpdatedAt == 0L && remoteGoalUpdatedAt > 0L) ||
                (localGoalUpdatedAt == 0L && remoteGoalUpdatedAt == 0L && remoteGoal != localGoal && localGoal == 30)
            )
        if (remoteGoalWins) {
            effGoal = remoteGoal
            effGoalUpdatedAt = if (remoteGoalUpdatedAt > 0L) remoteGoalUpdatedAt else System.currentTimeMillis()
            preferencesRepository.setDailyGoalMinutes(effGoal, effGoalUpdatedAt, fromSync = true)
            goalUpdatedLocally = true
        } else if (effGoalUpdatedAt == 0L && (remoteGoal == 0 || localGoal != 30)) {
            effGoalUpdatedAt = System.currentTimeMillis()
            preferencesRepository.setDailyGoalMinutes(effGoal, effGoalUpdatedAt, fromSync = true)
        }

        // 2) Reading Sessions — strictly non-destructive union merge (never deletes any real session; skips sample seed books)
        val allBooks = libraryRepository.getAllBooksSnapshot()
        val seedBookIds = allBooks.filter { it.sourceUri.isNullOrBlank() }.map { it.id }.toHashSet()
        val localBooksByTitle = allBooks
            .filter { !it.sourceUri.isNullOrBlank() }
            .associateBy { normalizeKey(it.title) }

        val localSessions = libraryRepository.getAllSessionsSnapshot()
            .filter { s -> s.bookId == 0L || s.bookId !in seedBookIds }

        fun sessionKey(startedAt: Long, durationSec: Int, title: String): String =
            "$startedAt|$durationSec|${normalizeKey(title)}"

        val localSessionKeys = localSessions.map {
            sessionKey(it.startedAt, it.durationSeconds, it.bookTitle)
        }.toHashSet()

        val mergedSessionsArray = JSONArray()
        val emittedKeys = HashSet<String>()

        for (s in localSessions) {
            val sk = sessionKey(s.startedAt, s.durationSeconds, s.bookTitle)
            if (emittedKeys.add(sk)) {
                mergedSessionsArray.put(
                    JSONObject().apply {
                        put("bookTitle", s.bookTitle)
                        put("startedAt", s.startedAt)
                        put("durationSeconds", s.durationSeconds)
                        put("pagesTurned", s.pagesTurned)
                    }
                )
            }
        }

        var mergedSessionsCount = 0
        val remoteSessions = remoteJson.optJSONArray("sessions")
        if (remoteSessions != null) {
            for (i in 0 until remoteSessions.length()) {
                val rs = remoteSessions.optJSONObject(i) ?: continue
                val rTitle = rs.optString("bookTitle", "").trim()
                val rStartedAt = rs.optLong("startedAt", 0L)
                val rDuration = rs.optInt("durationSeconds", 0)
                val rPages = rs.optInt("pagesTurned", 0)
                if (rStartedAt <= 0L || rDuration < 5) continue

                val sk = sessionKey(rStartedAt, rDuration, rTitle)
                if (sk !in localSessionKeys) {
                    val matchedBookId = localBooksByTitle[normalizeKey(rTitle)]?.id ?: 0L
                    libraryRepository.insertSyncedSession(
                        ReadingSessionEntity(
                            bookId = matchedBookId,
                            bookTitle = rTitle.ifBlank { "Synced Book" },
                            startedAt = rStartedAt,
                            durationSeconds = rDuration,
                            pagesTurned = rPages
                        )
                    )
                    localSessionKeys.add(sk)
                    mergedSessionsCount++
                }
                if (emittedKeys.add(sk)) {
                    mergedSessionsArray.put(rs)
                }
            }
        }

        val outActivity = JSONObject().apply {
            put("version", 1)
            put("updatedAt", System.currentTimeMillis())
            put("dailyGoalMinutes", effGoal)
            put("dailyGoalUpdatedAt", effGoalUpdatedAt)
            put("sessions", mergedSessionsArray)
        }
        val actBytes = outActivity.toString(2).toByteArray(Charsets.UTF_8)
        writeJsonAtomicallyWithFallback(sftp, activityRemotePath, actBytes)

        return ActivityMergeResult(
            mergedSessionsCount = mergedSessionsCount,
            goalUpdatedLocally = goalUpdatedLocally,
            totalSessionsCount = emittedKeys.size,
            effectiveGoalMinutes = effGoal
        )
    }

    /**
     * Strictly non-destructive bidirectional merge of reading progress, completion, favorites,
     * highlights, bookmarks, notes, and post-its over an already-open SFTP channel (`.rebook_sync/state_v1.json`).
     */
    private suspend fun mergeProgressAndAnnotationsOnChannel(
        sftp: ChannelSftp,
        remoteRoot: String
    ): Pair<Int, Int> {
        var updatedProgress = 0
        var mergedAnnotations = 0

        val metaDirPath = joinRemote(remoteRoot, META_DIR)
        ensureRemoteDir(sftp, metaDirPath)
        val stateRemotePath = joinRemote(metaDirPath, STATE_FILE)

        val remoteStateJson = runCatching {
            val baos = ByteArrayOutputStream()
            sftp.get(stateRemotePath, baos)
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
            val legacyKey = bookFingerprintKey(book)
            val hashKey = if (book.contentHash.isNotBlank()) "hash::${book.contentHash}" else null
            val primaryKey = hashKey ?: legacyKey
            val remoteEntry = (hashKey?.let { remoteBooksObj.optJSONObject(it) })
                ?: remoteBooksObj.optJSONObject(legacyKey)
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
                    libraryRepository.toggleFavorite(book.id, current = false, triggerSync = false)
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

            val statePayload = JSONObject().apply {
                put("title", book.title)
                put("currentChapterIndex", effChapter)
                put("currentParagraphIndex", effPara)
                put("progress", effProgress.toDouble())
                put("isCompleted", effCompleted)
                put("isFavorite", effFavorite)
                put("lastReadAt", effLastRead)
                put("annotations", mergedAnnArray)
            }
            mergedBooksObj.put(primaryKey, statePayload)
            if (primaryKey != legacyKey) {
                mergedBooksObj.put(legacyKey, statePayload)
            }
        }

        val outRoot = JSONObject().apply {
            put("version", 1)
            put("updatedAt", System.currentTimeMillis())
            put("books", mergedBooksObj)
        }
        val bytes = outRoot.toString(2).toByteArray(Charsets.UTF_8)
        writeJsonAtomicallyWithFallback(sftp, stateRemotePath, bytes)

        return updatedProgress to mergedAnnotations
    }

    /**
     * Dedicated staging directory inside `filesDir` (NEVER `cacheDir`) so Android OS
     * StorageManager / cache-quota eviction cannot unlink in-flight SFTP `.part`/`.tmp` files.
     */
    private fun sftpStagingDir(): File = File(context.filesDir, "sftp_staging").apply { mkdirs() }

    private fun clearStagingDir() {
        runCatching {
            val dir = File(context.filesDir, "sftp_staging")
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { runCatching { it.delete() } }
            }
        }
    }

    private data class RemoteFileEntry(
        val relPath: String,
        val fullPath: String,
        val fileName: String,
        val folderPath: String,
        val size: Long,
        val mtimeSec: Long
    )

    private data class RemoteManifestEntry(
        val relPath: String,
        val size: Long,
        val mtimeSec: Long,
        val contentHash: String,
        val quickHash: String
    )

    private fun readExactBytes(ins: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArray(maxBytes)
        var offset = 0
        while (offset < maxBytes) {
            val n = ins.read(out, offset, maxBytes - offset)
            if (n <= 0) break
            offset += n
        }
        return if (offset == maxBytes) out else out.copyOf(offset)
    }

    /**
     * Fast SFTP range probe: reads ONLY head 64 KiB + tail 64 KiB over SFTP (128 KiB total even for
     * huge PDFs) to compute the exact canonical `quickHash` matching local files.
     * For files <= 128 KiB, computes BOTH `quickHash` and full SHA-256 `contentHash` in a single read.
     */
    private fun probeRemoteQuickHash(sftp: ChannelSftp, remote: RemoteFileEntry): BookFileHashes? {
        if (remote.size <= 0L) return null
        val chunkLen = BookHashEngine.QUICK_HASH_CHUNK_LEN
        return runCatching {
            if (remote.size <= chunkLen * 2L) {
                val all = sftp.get(remote.fullPath).use { ins ->
                    readExactBytes(ins, remote.size.toInt())
                }
                if (all.size.toLong() != remote.size) return@runCatching null
                val qh = BookHashEngine.computeQuickHashFromHeadAndTail(remote.size, all)
                val full = BookHashEngine.computeFullSha256(all)
                BookFileHashes(fileSize = remote.size, quickHash = qh, contentHash = full)
            } else {
                val head = sftp.get(remote.fullPath).use { ins ->
                    readExactBytes(ins, chunkLen)
                }
                if (head.size != chunkLen) return@runCatching null
                val tailOffset = remote.size - chunkLen.toLong()
                val tail = sftp.get(remote.fullPath, null as SftpProgressMonitor?, tailOffset).use { ins ->
                    readExactBytes(ins, chunkLen)
                }
                if (tail.size != chunkLen) return@runCatching null
                val qh = BookHashEngine.computeQuickHashFromHeadAndTail(remote.size, head, tail)
                BookFileHashes(fileSize = remote.size, quickHash = qh, contentHash = "")
            }
        }.getOrNull()
    }

    private fun loadRemoteManifest(sftp: ChannelSftp, remoteRoot: String): MutableMap<String, RemoteManifestEntry> {
        val out = HashMap<String, RemoteManifestEntry>()
        val manifestPath = joinRemote(joinRemote(remoteRoot, META_DIR), MANIFEST_FILE)
        runCatching {
            val baos = ByteArrayOutputStream()
            sftp.get(manifestPath, baos)
            val root = JSONObject(baos.toString("UTF-8"))
            val filesObj = root.optJSONObject("files") ?: return@runCatching
            val keys = filesObj.keys()
            while (keys.hasNext()) {
                val rel = keys.next()
                val item = filesObj.optJSONObject(rel) ?: continue
                val size = item.optLong("size", 0L)
                val mtime = item.optLong("mtimeSec", 0L)
                val cHash = item.optString("contentHash", "")
                val qHash = item.optString("quickHash", "")
                if (size > 0L && (cHash.isNotBlank() || qHash.isNotBlank())) {
                    out[normalizeKey(rel)] = RemoteManifestEntry(
                        relPath = rel,
                        size = size,
                        mtimeSec = mtime,
                        contentHash = cHash,
                        quickHash = qHash
                    )
                }
            }
        }
        return out
    }

    private fun saveRemoteManifest(
        sftp: ChannelSftp,
        remoteRoot: String,
        entries: Collection<RemoteManifestEntry>
    ) {
        runCatching {
            val metaDir = joinRemote(remoteRoot, META_DIR)
            ensureRemoteDir(sftp, metaDir)
            val finalPath = joinRemote(metaDir, MANIFEST_FILE)
            val partPath = "$finalPath.part"
            val filesObj = JSONObject()
            for (e in entries) {
                if (e.contentHash.isBlank() && e.quickHash.isBlank()) continue
                filesObj.put(
                    e.relPath,
                    JSONObject().apply {
                        put("size", e.size)
                        put("mtimeSec", e.mtimeSec)
                        put("contentHash", e.contentHash)
                        put("quickHash", e.quickHash)
                    }
                )
            }
            val root = JSONObject().apply {
                put("version", 2)
                put("updatedAt", System.currentTimeMillis())
                put("files", filesObj)
            }
            val bytes = root.toString(2).toByteArray(Charsets.UTF_8)
            sftp.put(ByteArrayInputStream(bytes), partPath, ChannelSftp.OVERWRITE)
            val verifiedSize = runCatching { sftp.stat(partPath).size }.getOrDefault(-1L)
            if (verifiedSize == bytes.size.toLong()) {
                runCatching { sftp.rm(finalPath) }
                sftp.rename(partPath, finalPath)
            } else {
                runCatching { sftp.rm(partPath) }
            }
        }
    }

    /**
     * Strictly non-destructive OS-level atomic move for a local book following a confirmed server-side move.
     * NEVER calls `delete()` on any book file:
     * - Internal storage: atomic `File.renameTo` (only if destination does not already exist)
     * - External SD card / SAF: atomic `DocumentsContract.moveDocument` / `renameDocument`
     *   (only for files inside the configured sync `safRoot`, and only if destination does not exist)
     * Returns the new Uri if atomically moved, or null if not movable (book stays safely untouched).
     */
    private fun tryAtomicMoveLocalBook(
        book: BookEntity,
        targetRelPath: String,
        targetFolder: String,
        targetFileName: String,
        safRoot: DocumentFile?,
        internalRootDir: File,
        safDirCache: MutableMap<String, DocumentFile>,
        safLock: Any,
        configTreeUri: String
    ): Uri? {
        val src = book.sourceUri.orEmpty()
        if (src.isBlank()) return null

        // Case 1: Internal app sftp_library storage (atomic POSIX File.renameTo)
        if (src.startsWith("file://") || !src.startsWith("content://")) {
            val srcPath = if (src.startsWith("file://")) Uri.parse(src).path.orEmpty() else src
            if (srcPath.isBlank()) return null
            val srcFile = File(srcPath)
            if (!srcFile.isFile) return null
            val rootCanon = runCatching { internalRootDir.canonicalPath }.getOrNull() ?: return null
            val srcCanon = runCatching { srcFile.canonicalPath }.getOrNull() ?: return null
            if (!srcCanon.startsWith("$rootCanon/")) return null

            val destFile = File(internalRootDir, targetRelPath)
            if (destFile.exists()) return null
            destFile.parentFile?.mkdirs()
            return if (srcFile.renameTo(destFile) && destFile.isFile) {
                Uri.fromFile(destFile)
            } else null
        }

        // Case 2: External SD card / SAF managed sync root (atomic DocumentsContract move/rename)
        if (safRoot != null && configTreeUri.isNotBlank() && src.startsWith("content://")) {
            return runCatching {
                val treeUri = Uri.parse(configTreeUri)
                val srcUri = Uri.parse(src)
                val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val srcDocId = DocumentsContract.getDocumentId(srcUri)

                // Guard: only move documents inside the configured sync tree root
                val treePrefix = treeDocId.trimEnd('/')
                val belongsToTree = srcDocId == treePrefix ||
                    srcDocId.startsWith("$treePrefix/") ||
                    (treePrefix.endsWith(":") && srcDocId.startsWith(treePrefix))
                if (!belongsToTree) return@runCatching null

                val targetDir = ensureSafSubDir(safRoot, targetFolder, safDirCache, safLock)
                val targetDirDocId = DocumentsContract.getDocumentId(targetDir.uri)
                val alreadyAtTarget = synchronized(safLock) { targetDir.findFile(targetFileName) != null }
                if (alreadyAtTarget) return@runCatching null

                val srcParentDocId = if ('/' in srcDocId) {
                    srcDocId.substringBeforeLast('/')
                } else {
                    srcDocId.substringBefore(':') + ":"
                }
                val srcParentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, srcParentDocId)

                var currentUri = srcUri
                if (srcParentDocId != targetDirDocId) {
                    val moved = DocumentsContract.moveDocument(
                        context.contentResolver,
                        currentUri,
                        srcParentUri,
                        targetDir.uri
                    ) ?: return@runCatching null
                    currentUri = moved
                }

                val currentName = resolveBookDisplayFileName(book.copy(sourceUri = currentUri.toString()))
                if (currentName != targetFileName) {
                    val renamed = runCatching {
                        DocumentsContract.renameDocument(context.contentResolver, currentUri, targetFileName)
                    }.getOrNull()
                    if (renamed != null) {
                        currentUri = renamed
                    }
                }
                currentUri
            }.getOrNull()
        }

        return null
    }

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
        normalizeFolder: (String) -> String = { it.trim().trim('/') },
        workers: Int = 4,
        safTreeUri: String = ""
    ): Int {
        val effWorkers = workers.coerceIn(1, 6)
        val existingUris = existingBooks.mapNotNull { it.sourceUri }.toHashSet()
        val existingRelKeys = existingBooks.mapNotNull { b ->
            if (b.sourceUri.isNullOrBlank()) null
            else {
                val f = normalizeFolder(b.folderPath)
                val n = resolveBookDisplayFileName(b)
                normalizeKey(if (f.isEmpty()) n else "$f/$n")
            }
        }.toHashSet()

        data class LocalPendingImport(
            val uri: Uri,
            val name: String,
            val size: Long,
            val relFolder: String
        )

        val pending = mutableListOf<LocalPendingImport>()
        if (safRoot != null && safTreeUri.isNotBlank()) {
            // Fast single-cursor SAF scan (avoids slow per-file DocumentFile IPC)
            val scanned = runCatching {
                com.rebook.app.data.parser.SafFolderScanner.scanTree(context, Uri.parse(safTreeUri))
            }.getOrDefault(emptyList())
            for (sf in scanned) {
                val name = sf.displayName.trim()
                val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                if (ext !in SUPPORTED_EXTS || sf.sizeBytes <= 0L) continue
                val relFolder = normalizeFolder(sf.relativeFolderPath)
                val uriStr = sf.uri.toString()
                val relKey = normalizeKey(if (relFolder.isEmpty()) name else "$relFolder/$name")
                if (uriStr in existingUris || relKey in existingRelKeys) continue
                existingUris.add(uriStr)
                existingRelKeys.add(relKey)
                pending.add(LocalPendingImport(sf.uri, name, sf.sizeBytes, relFolder))
            }
        } else if (safRoot != null) {
            fun walkSaf(dir: DocumentFile, relFolder: String) {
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
                        existingUris.add(uriStr)
                        existingRelKeys.add(relKey)
                        pending.add(LocalPendingImport(child.uri, name, size, relFolder))
                    }
                }
            }
            walkSaf(safRoot, "")
        } else if (internalRootDir.exists()) {
            fun walkLocal(dir: File, relFolder: String) {
                val children = dir.listFiles() ?: return
                for (child in children) {
                    val name = child.name
                    if (name.startsWith(".") || name.endsWith(".part") || name.endsWith(".tmp")) continue
                    if (child.isDirectory) {
                        val nextFolder = if (relFolder.isEmpty()) name else "$relFolder/$name"
                        walkLocal(child, nextFolder)
                    } else if (child.isFile) {
                        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                        val size = child.length()
                        if (ext !in SUPPORTED_EXTS || size <= 0L) continue
                        val uri = Uri.fromFile(child)
                        val uriStr = uri.toString()
                        val relKey = normalizeKey(if (relFolder.isEmpty()) name else "$relFolder/$name")
                        if (uriStr in existingUris || relKey in existingRelKeys) continue
                        existingUris.add(uriStr)
                        existingRelKeys.add(relKey)
                        pending.add(LocalPendingImport(uri, name, size, relFolder))
                    }
                }
            }
            walkLocal(internalRootDir, "")
        }

        if (pending.isEmpty()) return 0

        // Batch-hash all newly discovered local files in parallel using Rust (matched to [effWorkers])
        val hashesByIdx = BookHashEngine.computeBatch(
            context = context,
            items = pending.mapIndexed { idx, p -> idx.toLong() to p.uri.toString() },
            computeFullHash = true,
            workers = effWorkers
        )

        val imported = AtomicInteger(0)
        val sem = Semaphore(effWorkers)
        coroutineScope {
            pending.mapIndexed { idx, item ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        val h = hashesByIdx[idx.toLong()]
                        val addedId = runCatching {
                            libraryRepository.importSyncedBookUri(
                                uri = item.uri,
                                fileName = item.name,
                                fileSizeBytes = h?.fileSize?.takeIf { it > 0L } ?: item.size,
                                folderPath = item.relFolder,
                                precomputedContentHash = h?.contentHash.orEmpty(),
                                precomputedQuickHash = h?.quickHash.orEmpty()
                            )
                        }.getOrNull()
                        if (addedId != null) {
                            imported.incrementAndGet()
                        }
                    }
                }
            }.awaitAll()
        }
        return imported.get()
    }

    suspend fun syncNow(configOverride: SftpConfig? = null): Result<SftpSyncSummary> = withContext(Dispatchers.IO) {
        if (!syncMutex.tryLock()) {
            return@withContext Result.failure(IllegalStateException("이미 동기화가 진행 중입니다."))
        }
        var mainSession: Session? = null
        var mainSftp: ChannelSftp? = null
        try {
            clearStagingDir()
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

            // Resolve local storage target: unified Main Library Folder (or SFTP localTreeUri), else internal filesDir
            val (prefMainUri, prefMainLabel) = runCatching { preferencesRepository.getMainLibraryFolder() }.getOrDefault("" to "")
            val effectiveLocalTreeUri = config.localTreeUri.ifBlank { prefMainUri }
            val effectiveLocalLabel = config.localFolderLabel.ifBlank { prefMainLabel }
            if (config.localTreeUri.isNotBlank() && prefMainUri.isBlank()) {
                runCatching { preferencesRepository.setMainLibraryFolder(config.localTreeUri, effectiveLocalLabel) }
            }

            val safRoot: DocumentFile? = if (effectiveLocalTreeUri.isNotBlank()) {
                runCatching {
                    DocumentFile.fromTreeUri(context, Uri.parse(effectiveLocalTreeUri))
                        ?.takeIf { it.exists() && it.canWrite() }
                }.getOrNull()
            } else null

            if (effectiveLocalTreeUri.isNotBlank() && safRoot == null) {
                error("선택한 메인 폴더에 쓰기 권한이 없습니다. 메인 폴더를 다시 지정해 주세요.")
            }

            // Ensure all existing library book paths match the Main Folder 1:1 (no split root-prefixed folders!)
            val effectiveMainUriObj = effectiveLocalTreeUri.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
            runCatching {
                libraryRepository.normalizeAllBookFolderPathsToMainRoot(effectiveMainUriObj, effectiveLocalLabel)
            }

            val internalRootDir = File(context.filesDir, "sftp_library").apply { mkdirs() }
            val safDirCache = HashMap<String, DocumentFile>()
            val safLock = Any()

            // Build root-folder prefix stripper shared by Phase 2 (download) and Phase 3 (upload)
            val knownRootLabels = linkedSetOf<String>()
            effectiveLocalLabel.trim().trim('/').takeIf { it.isNotBlank() }?.let { knownRootLabels.add(it) }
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

            val workers = config.parallelWorkers.coerceIn(1, 6)

            // Auto-deduplicate any previously double-registered entries and register newly dropped local files (parallel Rust)
            _status.value = SftpSyncStatus(isRunning = true, phaseMessage = "메인 폴더 병렬 확인 중 (${workers}워커)…")
            val dedupedCount = runCatching { libraryRepository.deduplicateLibraryBooks() }.getOrDefault(0)
            var localBooks = libraryRepository.getAllBooksSnapshot()
            importUnregisteredLocalSyncFolder(
                safRoot = safRoot,
                internalRootDir = internalRootDir,
                existingBooks = localBooks,
                normalizeFolder = ::normalizeSyncFolder,
                workers = workers,
                safTreeUri = effectiveLocalTreeUri
            )
            // Always refresh snapshot in case importUnregisteredLocalSyncFolder relinked a moved book
            localBooks = libraryRepository.getAllBooksSnapshot()

            // Single-cursor SAF scan of the canonical Main Library Folder (or persisted trees if unset)
            val allLibraryTrees = linkedSetOf<Uri>()
            if (effectiveMainUriObj != null) {
                allLibraryTrees.add(effectiveMainUriObj)
            } else {
                allLibraryTrees.addAll(persistedTreeUris)
            }
            val scannedAll = mutableListOf<com.rebook.app.data.parser.ScannedBookFile>()
            val scannedUriSet = hashSetOf<String>()
            for (tUri in allLibraryTrees) {
                runCatching { com.rebook.app.data.parser.SafFolderScanner.scanTree(context, tUri, includeRootNameInPath = false) }
                    .getOrDefault(emptyList())
                    .forEach { sf ->
                        if (scannedUriSet.add(sf.uri.toString())) scannedAll.add(sf)
                    }
            }

            // Check broken-URI local books IN PARALLEL across [workers] (skipping URIs already confirmed present by SAF scan!)
            val existSem = Semaphore(workers)
            val brokenLocalBooks = coroutineScope {
                localBooks.map { b ->
                    async(Dispatchers.IO) {
                        val src = b.sourceUri.orEmpty()
                        if (src.isBlank() || src in scannedUriSet) return@async null
                        existSem.withPermit {
                            val exists = when {
                                src.startsWith("file://") -> Uri.parse(src).path?.let { File(it).isFile } == true
                                !src.startsWith("content://") -> File(src).isFile
                                else -> runCatching {
                                    context.contentResolver.openFileDescriptor(Uri.parse(src), "r")?.use { true } ?: false
                                }.getOrDefault(false)
                            }
                            if (exists) null else b
                        }
                    }
                }.awaitAll().filterNotNull()
            }
            if (brokenLocalBooks.isNotEmpty() && scannedAll.isNotEmpty()) {
                val boundUris = localBooks.filter { b -> brokenLocalBooks.none { it.id == b.id } }
                    .mapNotNull { it.sourceUri }.toHashSet()
                val freeScanned = scannedAll.filter { it.uri.toString() !in boundUris }
                if (freeScanned.isNotEmpty()) {
                    val (relinkedLocalIds, _) = libraryRepository.relinkMissingBooksAgainstScanned(
                        missingBooks = brokenLocalBooks,
                        candidates = freeScanned,
                        workers = workers
                    )
                    if (relinkedLocalIds.isNotEmpty()) {
                        localBooks = libraryRepository.getAllBooksSnapshot()
                    }
                }
            }

            // Ensure all accessible local books have SHA-256 contentHash & quickHash in Room DB via parallel Rust workers
            val needHashCount = localBooks.count { b ->
                !b.sourceUri.isNullOrBlank() && (b.contentHash.isBlank() || b.quickHash.isBlank())
            }
            if (needHashCount > 0) {
                _status.value = SftpSyncStatus(
                    isRunning = true,
                    phaseMessage = "Rust 병렬 해시 DB 확인 중 (0/$needHashCount · ${workers}워커)…",
                    progressFraction = 0f
                )
            }
            localBooks = libraryRepository.ensureBooksHashed(
                books = localBooks,
                computeFullHash = true,
                workers = workers
            ) { done, tot ->
                _status.value = SftpSyncStatus(
                    isRunning = true,
                    phaseMessage = "Rust 병렬 해시 DB 확인 중 ($done/$tot · ${workers}워커)…",
                    progressFraction = done.toFloat() / tot.coerceAtLeast(1)
                )
            }

            // Load server manifest + local 3-way sync baselines
            _status.value = SftpSyncStatus(isRunning = true, phaseMessage = "동기화 해시 매니페스트 및 이동 내역 분석 중…")
            val remoteManifest = loadRemoteManifest(mainSftp, remoteRoot)
            val localBaselines = runCatching { syncBaselineDao.getAllBaselines() }.getOrDefault(emptyList())
            val baselineByContentHash = localBaselines.associateBy { it.contentHash }
            val baselineByQuickHash = localBaselines.filter { it.quickHash.isNotBlank() }.associateBy { it.quickHash }
            val baselineByRel = localBaselines.associateBy { normalizeKey(it.relPath) }

            // Build local indexes by relPath, contentHash, and quickHash
            fun localRelFor(book: BookEntity): String {
                val fname = resolveBookDisplayFileName(book)
                val folder = normalizeSyncFolder(book.folderPath)
                return if (folder.isEmpty()) fname else "$folder/$fname"
            }

            val localRelSet = ConcurrentHashMap.newKeySet<String>()
            val localNameSet = ConcurrentHashMap.newKeySet<String>()
            val localByRel = HashMap<String, BookEntity>()
            val localByContentHash = HashMap<String, MutableList<BookEntity>>()
            val localByQuickHash = HashMap<String, MutableList<BookEntity>>()
            val localContentHashes = ConcurrentHashMap.newKeySet<String>()
            val localQuickHashes = ConcurrentHashMap.newKeySet<String>()
            val localSizes = HashSet<Long>()

            fun rebuildLocalIndexes(booksList: List<BookEntity>) {
                localRelSet.clear()
                localNameSet.clear()
                localByRel.clear()
                localByContentHash.clear()
                localByQuickHash.clear()
                localContentHashes.clear()
                localQuickHashes.clear()
                localSizes.clear()
                for (b in booksList) {
                    if (b.sourceUri.isNullOrBlank()) continue
                    val fname = resolveBookDisplayFileName(b)
                    val folder = normalizeSyncFolder(b.folderPath)
                    val rel = if (folder.isEmpty()) fname else "$folder/$fname"
                    val normRel = normalizeKey(rel)
                    localRelSet.add(normRel)
                    localByRel[normRel] = b
                    if (folder.isEmpty()) {
                        localNameSet.add(normalizeKey(fname))
                    }
                    if (b.fileSizeBytes > 0L) localSizes.add(b.fileSizeBytes)
                    if (b.contentHash.isNotBlank()) {
                        localContentHashes.add(b.contentHash)
                        localByContentHash.getOrPut(b.contentHash) { mutableListOf() }.add(b)
                    }
                    if (b.quickHash.isNotBlank()) {
                        localQuickHashes.add(b.quickHash)
                        localByQuickHash.getOrPut(b.quickHash) { mutableListOf() }.add(b)
                    }
                }
            }
            rebuildLocalIndexes(localBooks)

            // Resolve hashes for remote files from: 1) server manifest, 2) local baselines, 3) exact same-path local book
            val remoteFileMap = ConcurrentHashMap<String, RemoteFileEntry>()
            val remoteHashCache = ConcurrentHashMap<String, BookFileHashes>()
            val remoteContentHashes = ConcurrentHashMap.newKeySet<String>()
            val remoteQuickHashes = ConcurrentHashMap.newKeySet<String>()

            for (r in remoteBooks) {
                val normRel = normalizeKey(r.relPath)
                remoteFileMap[normRel] = r

                val mEntry = remoteManifest[normRel]?.takeIf { it.size == r.size && it.mtimeSec == r.mtimeSec }
                val bEntry = baselineByRel[normRel]?.takeIf { it.fileSizeBytes == r.size && it.remoteMtimeSec == r.mtimeSec }
                val sameLocal = localByRel[normRel]?.takeIf { it.fileSizeBytes == r.size && (it.contentHash.isNotBlank() || it.quickHash.isNotBlank()) }

                val resolvedContent = mEntry?.contentHash?.takeIf { it.isNotBlank() }
                    ?: bEntry?.contentHash?.takeIf { it.isNotBlank() }
                    ?: sameLocal?.contentHash.orEmpty()
                val resolvedQuick = mEntry?.quickHash?.takeIf { it.isNotBlank() }
                    ?: bEntry?.quickHash?.takeIf { it.isNotBlank() }
                    ?: sameLocal?.quickHash.orEmpty()

                if (resolvedContent.isNotBlank() || resolvedQuick.isNotBlank()) {
                    remoteHashCache[normRel] = BookFileHashes(r.size, resolvedQuick, resolvedContent)
                    if (resolvedContent.isNotBlank()) remoteContentHashes.add(resolvedContent)
                    if (resolvedQuick.isNotBlank()) remoteQuickHashes.add(resolvedQuick)
                }
            }

            // Parallel SFTP quick-hash probe ONLY for unmatched remote files whose exact byte size matches a local book
            val probeCandidates = remoteBooks.filter { r ->
                val normRel = normalizeKey(r.relPath)
                normRel !in localRelSet &&
                    !remoteHashCache.containsKey(normRel) &&
                    r.size in localSizes
            }
            if (probeCandidates.isNotEmpty()) {
                val totalProbe = probeCandidates.size
                val effProbeWorkers = minOf(workers, totalProbe)
                val nextProbe = AtomicInteger(0)
                val doneProbe = AtomicInteger(0)
                _status.value = SftpSyncStatus(
                    isRunning = true,
                    phaseMessage = "서버 이동 파일 병렬 해시 검증 중 (0/$totalProbe · ${effProbeWorkers}워커)…",
                    progressFraction = 0f
                )
                coroutineScope {
                    (0 until effProbeWorkers).map { workerId ->
                        async(Dispatchers.IO) {
                            var wSession: Session? = null
                            var wSftp: ChannelSftp? = null
                            try {
                                val pair = if (workerId == 0 && effProbeWorkers == 1) null else runCatching { openSftpSession(config) }.getOrNull()
                                if (pair != null) {
                                    wSession = pair.first
                                    wSftp = pair.second
                                } else if (workerId > 0) {
                                    return@async
                                }
                                val activeSftp = wSftp ?: mainSftp
                                while (true) {
                                    val idx = nextProbe.getAndIncrement()
                                    if (idx >= totalProbe) break
                                    val r = probeCandidates[idx]
                                    val normRel = normalizeKey(r.relPath)
                                    val probed = probeRemoteQuickHash(activeSftp, r)
                                    if (probed != null) {
                                        var fullHash = probed.contentHash
                                        if (fullHash.isBlank() && probed.quickHash.isNotBlank()) {
                                            val localMatch = localByQuickHash[probed.quickHash]?.firstOrNull()
                                            if (localMatch != null && localMatch.contentHash.isNotBlank()) {
                                                fullHash = localMatch.contentHash
                                            }
                                        }
                                        val enriched = probed.copy(contentHash = fullHash)
                                        remoteHashCache[normRel] = enriched
                                        if (enriched.contentHash.isNotBlank()) remoteContentHashes.add(enriched.contentHash)
                                        if (enriched.quickHash.isNotBlank()) remoteQuickHashes.add(enriched.quickHash)
                                    }
                                    val done = doneProbe.incrementAndGet()
                                    _status.value = SftpSyncStatus(
                                        isRunning = true,
                                        phaseMessage = "서버 이동 파일 병렬 해시 검증 중 ($done/$totalProbe · ${effProbeWorkers}워커)…",
                                        progressFraction = done.toFloat() / totalProbe.coerceAtLeast(1)
                                    )
                                }
                            } finally {
                                runCatching { wSftp?.disconnect() }
                                runCatching { wSession?.disconnect() }
                            }
                        }
                    }.awaitAll()
                }
            }

            // =========================================================================
            // Phase 1.5: Strictly Non-Destructive 3-Way Move Reconciliation
            // - Never deletes any book on either side!
            // - Detects server-side moves (A -> B) and atomically moves local file + updates Room DB
            // - Detects local-side moves (A -> B) and atomically renames server file via SFTP rename
            // =========================================================================
            var movedLocalCount = 0
            var movedRemoteCount = 0

            // 1.5A: Local moved A -> B while server still has A (confirmed by baseline) -> atomic SFTP rename(A, B)
            if (config.syncUpload) {
                for (book in localBooks) {
                    if (book.sourceUri.isNullOrBlank()) continue
                    val curRel = localRelFor(book)
                    val curNorm = normalizeKey(curRel)
                    if (remoteFileMap.containsKey(curNorm)) continue // Already at B on server

                    val baseline = (book.contentHash.takeIf { it.isNotBlank() }?.let { baselineByContentHash[it] }
                        ?: book.quickHash.takeIf { it.isNotBlank() }?.let { baselineByQuickHash[it] })
                        ?: continue
                    val oldNorm = normalizeKey(baseline.relPath)
                    if (oldNorm == curNorm) continue // Not moved locally
                    if (oldNorm in localRelSet) continue // Old path A still exists locally -> not a move

                    val oldRemote = remoteFileMap[oldNorm] ?: continue // Server doesn't have A anymore
                    // Verify oldRemote matches the same book size (and hash if known)
                    if (book.fileSizeBytes > 0L && oldRemote.size != book.fileSizeBytes) continue
                    val oldRemoteHashes = remoteHashCache[oldNorm]
                    if (oldRemoteHashes != null) {
                        val hashOk = (book.contentHash.isNotBlank() && oldRemoteHashes.contentHash == book.contentHash) ||
                            (book.quickHash.isNotBlank() && oldRemoteHashes.quickHash == book.quickHash)
                        if (!hashOk) continue
                    }

                    // Atomic server-side SFTP rename(A -> B), only if B does not exist on server
                    val newFolder = normalizeSyncFolder(book.folderPath)
                    val newFileName = resolveBookDisplayFileName(book)
                    val targetRemoteDir = if (newFolder.isEmpty()) remoteRoot else joinRemote(remoteRoot, newFolder)
                    val targetRemoteFull = joinRemote(targetRemoteDir, newFileName)
                    val targetAlreadyExists = runCatching { mainSftp.lstat(targetRemoteFull) }.getOrNull() != null
                    if (!targetAlreadyExists) {
                        val renamed = runCatching {
                            ensureRemoteDir(mainSftp, targetRemoteDir)
                            mainSftp.rename(oldRemote.fullPath, targetRemoteFull)
                            true
                        }.getOrDefault(false)
                        if (renamed) {
                            val newStatMtime = runCatching { mainSftp.lstat(targetRemoteFull).mTime.toLong() }
                                .getOrDefault(oldRemote.mtimeSec)
                            val updatedRemote = RemoteFileEntry(
                                relPath = curRel,
                                fullPath = targetRemoteFull,
                                fileName = newFileName,
                                folderPath = newFolder,
                                size = oldRemote.size,
                                mtimeSec = newStatMtime
                            )
                            remoteFileMap.remove(oldNorm)
                            remoteFileMap[curNorm] = updatedRemote
                            val idxInList = remoteBooks.indexOfFirst { normalizeKey(it.relPath) == oldNorm }
                            if (idxInList >= 0) remoteBooks[idxInList] = updatedRemote
                            remoteHashCache.remove(oldNorm)
                            remoteHashCache[curNorm] = BookFileHashes(
                                fileSize = updatedRemote.size,
                                quickHash = book.quickHash,
                                contentHash = book.contentHash
                            )
                            if (book.contentHash.isNotBlank()) remoteContentHashes.add(book.contentHash)
                            if (book.quickHash.isNotBlank()) remoteQuickHashes.add(book.quickHash)
                            movedRemoteCount++
                        }
                    }
                }
            }

            // 1.5B: Server moved A -> B while local still has A -> strictly non-destructive atomic local move + DB relink
            if (config.syncDownload) {
                val movedLocalBookIds = hashSetOf<Long>()
                for (r in remoteBooks) {
                    val rNorm = normalizeKey(r.relPath)
                    if (rNorm in localRelSet) continue // Already at B locally

                    val rHashes = remoteHashCache[rNorm] ?: continue
                    val localCandidates = (rHashes.contentHash.takeIf { it.isNotBlank() }?.let { localByContentHash[it] }
                        ?: rHashes.quickHash.takeIf { it.isNotBlank() }?.let { localByQuickHash[it] })
                        .orEmpty()
                        .filter { it.id !in movedLocalBookIds }
                    if (localCandidates.isEmpty()) continue

                    // Pick a local candidate whose current path A no longer exists on the server
                    val localToMove = localCandidates.firstOrNull { cand ->
                        val candNorm = normalizeKey(localRelFor(cand))
                        candNorm != rNorm && !remoteFileMap.containsKey(candNorm)
                    } ?: continue

                    // If baseline exists, make sure local wasn't the one that moved it elsewhere
                    val baseline = localToMove.contentHash.takeIf { it.isNotBlank() }?.let { baselineByContentHash[it] }
                        ?: localToMove.quickHash.takeIf { it.isNotBlank() }?.let { baselineByQuickHash[it] }
                    val localCurNorm = normalizeKey(localRelFor(localToMove))
                    if (baseline != null && normalizeKey(baseline.relPath) != localCurNorm) {
                        // Conflict (both sides moved to different folders): never delete, hash-dedupe skips duplicating!
                        continue
                    }

                    val movedUri = tryAtomicMoveLocalBook(
                        book = localToMove,
                        targetRelPath = r.relPath,
                        targetFolder = r.folderPath,
                        targetFileName = r.fileName,
                        safRoot = safRoot,
                        internalRootDir = internalRootDir,
                        safDirCache = safDirCache,
                        safLock = safLock,
                        configTreeUri = effectiveLocalTreeUri
                    )
                    if (movedUri != null) {
                        val newCollection = if (r.folderPath.isBlank()) "Library" else r.folderPath.substringBefore('/')
                        libraryRepository.relinkMovedBook(
                            bookId = localToMove.id,
                            newSourceUri = movedUri.toString(),
                            newFolderPath = r.folderPath,
                            newCollection = newCollection,
                            fileSizeBytes = localToMove.fileSizeBytes,
                            contentHash = localToMove.contentHash.ifBlank { rHashes.contentHash },
                            quickHash = localToMove.quickHash.ifBlank { rHashes.quickHash }
                        )
                        movedLocalBookIds.add(localToMove.id)
                        movedLocalCount++
                    }
                }
                if (movedLocalCount > 0) {
                    localBooks = libraryRepository.getAllBooksSnapshot()
                    rebuildLocalIndexes(localBooks)
                }
            }

            val downloadedCount = AtomicInteger(0)
            val uploadedCount = AtomicInteger(0)
            val repairedRemoteCount = AtomicInteger(0)
            var skippedCount = 0
            val corruptedList = Collections.synchronizedList(mutableListOf<CorruptedBookEntry>())
            val corruptedRemoteByRel = ConcurrentHashMap<String, RemoteFileEntry>()
            val corruptedRemoteByName = ConcurrentHashMap<String, RemoteFileEntry>()

            // Phase 2: Download ONLY books that do NOT exist locally (path-aware + hash-aware: never duplicate moved books!)
            if (config.syncDownload && remoteBooks.isNotEmpty()) {
                val toDownload = remoteBooks.filter { r ->
                    val normRel = normalizeKey(r.relPath)
                    val normName = normalizeKey(r.fileName)
                    val rHashes = remoteHashCache[normRel]
                    val alreadyHasByHash = rHashes != null && (
                        (rHashes.contentHash.isNotBlank() && rHashes.contentHash in localContentHashes) ||
                            (rHashes.quickHash.isNotBlank() && rHashes.quickHash in localQuickHashes)
                        )
                    val alreadyHasLocally = normRel in localRelSet ||
                        (r.folderPath.isBlank() && normName in localNameSet)
                    val alreadyOnInternal = safRoot == null &&
                        File(internalRootDir, r.relPath).let { it.isFile && it.length() > 0L }

                    if (alreadyHasByHash || (alreadyHasLocally && (safRoot != null || alreadyOnInternal))) {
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

                                        val stageFile = File.createTempFile("rebook_dl_${workerId}_", ".part", sftpStagingDir())
                                        try {
                                            BufferedOutputStream(FileOutputStream(stageFile), IO_BUFFER_BYTES).use { bos ->
                                                wSftp.get(remote.fullPath, bos)
                                            }

                                            // Guard against local staging I/O/space issue before attributing corruption to server
                                            if (!stageFile.isFile) {
                                                corruptedList.add(
                                                    CorruptedBookEntry(
                                                        relPath = remote.relPath,
                                                        fileName = remote.fileName,
                                                        expectedSize = remote.size,
                                                        actualSize = 0L,
                                                        reason = "[로컬 임시 저장 실패] 스테이징 파일이 생성되지 않았습니다 (기기 저장 공간 확인 필요)"
                                                    )
                                                )
                                                continue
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
                                                // Compute full SHA-256 + quickHash from staged verified file before committing
                                                val stageHashes = BookHashEngine.computeForFile(stageFile, computeFullHash = true)
                                                val stageContentHash = stageHashes?.contentHash.orEmpty()
                                                val stageQuickHash = stageHashes?.quickHash.orEmpty()
                                                val normRemoteRel = normalizeKey(remote.relPath)
                                                if (stageHashes != null) {
                                                    remoteHashCache[normRemoteRel] = stageHashes
                                                    if (stageContentHash.isNotBlank()) remoteContentHashes.add(stageContentHash)
                                                    if (stageQuickHash.isNotBlank()) remoteQuickHashes.add(stageQuickHash)
                                                }

                                                // Double-check hash dedupe guard before writing to local storage (never duplicate!)
                                                val dupByHash = (stageContentHash.isNotBlank() && stageContentHash in localContentHashes) ||
                                                    (stageQuickHash.isNotBlank() && stageQuickHash in localQuickHashes)
                                                if (!dupByHash) {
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
                                                            folderPath = remote.folderPath,
                                                            precomputedContentHash = stageContentHash,
                                                            precomputedQuickHash = stageQuickHash
                                                        )
                                                        if (importedId != null) {
                                                            downloadedCount.incrementAndGet()
                                                            localRelSet.add(normRemoteRel)
                                                            if (stageContentHash.isNotBlank()) localContentHashes.add(stageContentHash)
                                                            if (stageQuickHash.isNotBlank()) localQuickHashes.add(stageQuickHash)
                                                        }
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
            val remoteSizesSet = remoteBooks.map { it.size }.toHashSet()

            // Phase 3: Parallel Multi-Worker Safe Atomic Upload (path-aware + hash-aware: never duplicate moved server books!)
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
                        val existsHealthyOnServerByPath = remoteMatch != null &&
                            remoteMatch.size > 0L &&
                            (book.fileSizeBytes <= 0L || remoteMatch.size == book.fileSizeBytes)
                        val existsHealthyOnServerByHash =
                            (book.contentHash.isNotBlank() && book.contentHash in remoteContentHashes) ||
                                (book.quickHash.isNotBlank() && book.quickHash in remoteQuickHashes)
                        if (!existsHealthyOnServerByPath && !existsHealthyOnServerByHash && seenUploadRel.add(relNorm)) {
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

                // Also check already-scanned local SAF sync/library folders directly
                // so newly added local files upload even before a manual rescan (with parallel Rust hash dedupe guard!)
                val unregisteredUploadCandidates = mutableListOf<Triple<com.rebook.app.data.parser.ScannedBookFile, String, String>>()
                for (sf in scannedAll) {
                    val fname = sf.displayName.trim()
                    val ext = fname.substringAfterLast('.', "").lowercase(Locale.US)
                    if (ext !in SUPPORTED_EXTS) continue
                    val folder = normalizeSyncFolder(sf.relativeFolderPath)
                    val relPath = if (folder.isEmpty()) fname else "$folder/$fname"
                    val relNorm = normalizeKey(relPath)
                    val nameNorm = normalizeKey(fname)
                    val remoteMatch = remoteByRel[relNorm]
                        ?: if (folder.isEmpty()) remoteRootByName[nameNorm] else null
                    val existsHealthyOnServerByPath = remoteMatch != null &&
                        remoteMatch.size > 0L &&
                        (sf.sizeBytes <= 0L || remoteMatch.size == sf.sizeBytes)
                    if (existsHealthyOnServerByPath || relNorm in seenUploadRel) continue
                    unregisteredUploadCandidates.add(Triple(sf, folder, relNorm))
                }

                val hashProbeItems = unregisteredUploadCandidates.mapIndexedNotNull { idx, (sf, _, _) ->
                    if (sf.sizeBytes in remoteSizesSet) idx.toLong() to sf.uri.toString() else null
                }
                val candQuickHashes = if (hashProbeItems.isNotEmpty()) {
                    BookHashEngine.computeBatch(
                        context = context,
                        items = hashProbeItems,
                        computeFullHash = false,
                        workers = workers
                    )
                } else emptyMap()

                unregisteredUploadCandidates.forEachIndexed { idx, (sf, folder, relNorm) ->
                    val fname = sf.displayName.trim()
                    val quick = candQuickHashes[idx.toLong()]
                    val existsByHash = quick != null && (
                        (quick.contentHash.isNotBlank() && quick.contentHash in remoteContentHashes) ||
                            (quick.quickHash.isNotBlank() && quick.quickHash in remoteQuickHashes)
                        )
                    if (!existsByHash && seenUploadRel.add(relNorm)) {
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

                                        val tmpUpload = File.createTempFile("rebook_up_${workerId}_", ".tmp", sftpStagingDir())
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
                                                            val uploadHashes = BookHashEngine.computeForFile(tmpUpload, computeFullHash = true)
                                                            val relNormUp = normalizeKey(rel)
                                                            var committedOnServer = false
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
                                                                committedOnServer = true
                                                                synchronized(corruptedList) {
                                                                    corruptedList.removeAll { it.relPath.equals(repair.relPath, ignoreCase = true) }
                                                                }
                                                            } else {
                                                                val existingStat = runCatching { activeSftp.lstat(finalRemotePath) }.getOrNull()
                                                                when {
                                                                    existingStat == null -> {
                                                                        activeSftp.rename(partRemotePath, finalRemotePath)
                                                                        uploadedCount.incrementAndGet()
                                                                        committedOnServer = true
                                                                    }
                                                                    existingStat.size == 0L -> {
                                                                        // Replace stale 0-byte placeholder file on server
                                                                        runCatching { activeSftp.rm(finalRemotePath) }
                                                                        activeSftp.rename(partRemotePath, finalRemotePath)
                                                                        uploadedCount.incrementAndGet()
                                                                        committedOnServer = true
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
                                                                        committedOnServer = true
                                                                    }
                                                                    else -> {
                                                                        // Identical size already exists on server
                                                                        runCatching { activeSftp.rm(partRemotePath) }
                                                                        committedOnServer = true
                                                                    }
                                                                }
                                                            }
                                                            if (committedOnServer) {
                                                                val newMtime = runCatching { activeSftp.lstat(finalRemotePath).mTime.toLong() }
                                                                    .getOrDefault(System.currentTimeMillis() / 1000L)
                                                                remoteFileMap[relNormUp] = RemoteFileEntry(
                                                                    relPath = rel,
                                                                    fullPath = finalRemotePath,
                                                                    fileName = fname,
                                                                    folderPath = task.targetFolder,
                                                                    size = expectedSize,
                                                                    mtimeSec = newMtime
                                                                )
                                                                if (uploadHashes != null) {
                                                                    remoteHashCache[relNormUp] = uploadHashes
                                                                    if (uploadHashes.contentHash.isNotBlank()) remoteContentHashes.add(uploadHashes.contentHash)
                                                                    if (uploadHashes.quickHash.isNotBlank()) remoteQuickHashes.add(uploadHashes.quickHash)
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

            // Phase 4: Conflict-Safe Bidirectional Progress, Annotations, Reading Sessions, Daily Goal & Reader Settings Merge
            var updatedProgress = 0
            var mergedAnnotations = 0
            var mergedSessions = 0
            var readerSettingsSynced = false
            val phase4Parts = mutableListOf<String>()
            if (config.syncProgressAndNotes) {
                _status.value = SftpSyncStatus(
                    isRunning = true,
                    phaseMessage = "읽기 위치 · 노트 · 독서 기록 병합 중…",
                    corruptedFiles = corruptedList.toList()
                )
                val (progCount, annCount) = mergeProgressAndAnnotationsOnChannel(mainSftp, remoteRoot)
                updatedProgress = progCount
                mergedAnnotations = annCount

                runCatching {
                    val actRes = mergeActivityAndGoalOnChannel(mainSftp, remoteRoot)
                    mergedSessions = actRes.mergedSessionsCount
                    if (mergedSessions > 0) phase4Parts.add("독서기록 +${mergedSessions}건")
                    phase4Parts.add("총 ${actRes.totalSessionsCount}건")
                    phase4Parts.add("목표 ${actRes.effectiveGoalMinutes}분" + if (actRes.goalUpdatedLocally) "(갱신)" else "")
                    if (updatedProgress > 0) phase4Parts.add("진행도 ${updatedProgress}건")
                    if (mergedAnnotations > 0) phase4Parts.add("노트 +${mergedAnnotations}건")
                }
            }
            if (config.syncReaderSettings) {
                _status.value = SftpSyncStatus(
                    isRunning = true,
                    phaseMessage = "책 내부 설정(자간·여백·테마) 병합 중…",
                    corruptedFiles = corruptedList.toList()
                )
                runCatching {
                    val settingsRes = mergeReaderSettingsOnChannel(mainSftp, remoteRoot)
                    readerSettingsSynced = true
                    phase4Parts.add(
                        when {
                            settingsRes.settingsUpdatedLocally && settingsRes.mergedThemesCount > 0 ->
                                "책설정(갱신)·테마+${settingsRes.mergedThemesCount}"
                            settingsRes.settingsUpdatedLocally -> "책설정(갱신)"
                            settingsRes.mergedThemesCount > 0 -> "책설정·테마+${settingsRes.mergedThemesCount}"
                            else -> "책설정 동기화"
                        }
                    )
                }
            }
            if (phase4Parts.isNotEmpty()) {
                _activityStatus.value = ActivitySyncStatus(
                    isSyncing = false,
                    lastSyncedAt = System.currentTimeMillis(),
                    lastSummary = phase4Parts.joinToString(" · "),
                    lastError = null
                )
            }

            // Phase 5: Persist updated 3-way sync baselines (Room DB) & server hash manifest (.rebook_sync/manifest_v2.json)
            val nowTs = System.currentTimeMillis()
            val refreshedLocalBooks = libraryRepository.getAllBooksSnapshot()
            val localByRelFinal = refreshedLocalBooks
                .filter { !it.sourceUri.isNullOrBlank() }
                .associateBy { normalizeKey(localRelFor(it)) }
            val localByContentFinal = refreshedLocalBooks.filter { it.contentHash.isNotBlank() }.associateBy { it.contentHash }
            val localByQuickFinal = refreshedLocalBooks.filter { it.quickHash.isNotBlank() }.associateBy { it.quickHash }

            val manifestToSave = mutableListOf<RemoteManifestEntry>()
            val baselinesToSave = mutableListOf<SyncBaselineEntity>()
            for ((normRel, rEntry) in remoteFileMap) {
                var h = remoteHashCache[normRel]
                if (h == null || h.contentHash.isBlank()) {
                    val matchedLocal = localByRelFinal[normRel]
                        ?: h?.quickHash?.takeIf { it.isNotBlank() }?.let { localByQuickFinal[it] }
                    if (matchedLocal != null && matchedLocal.fileSizeBytes == rEntry.size &&
                        (matchedLocal.contentHash.isNotBlank() || matchedLocal.quickHash.isNotBlank())
                    ) {
                        h = BookFileHashes(
                            fileSize = rEntry.size,
                            quickHash = matchedLocal.quickHash.ifBlank { h?.quickHash.orEmpty() },
                            contentHash = matchedLocal.contentHash.ifBlank { h?.contentHash.orEmpty() }
                        )
                    }
                }
                if (h != null && (h.contentHash.isNotBlank() || h.quickHash.isNotBlank())) {
                    manifestToSave.add(
                        RemoteManifestEntry(
                            relPath = rEntry.relPath,
                            size = rEntry.size,
                            mtimeSec = rEntry.mtimeSec,
                            contentHash = h.contentHash,
                            quickHash = h.quickHash
                        )
                    )
                    val baselineKey = h.contentHash.ifBlank { "q::${h.quickHash}" }
                    if (baselineKey.isNotBlank() &&
                        (localByContentFinal.containsKey(h.contentHash) || localByQuickFinal.containsKey(h.quickHash))
                    ) {
                        baselinesToSave.add(
                            SyncBaselineEntity(
                                contentHash = baselineKey,
                                quickHash = h.quickHash,
                                relPath = rEntry.relPath,
                                fileName = rEntry.fileName,
                                fileSizeBytes = rEntry.size,
                                remoteMtimeSec = rEntry.mtimeSec,
                                lastSyncedAt = nowTs
                            )
                        )
                    }
                }
            }
            if (baselinesToSave.isNotEmpty()) {
                runCatching { syncBaselineDao.upsertBaselines(baselinesToSave) }
            }
            if (manifestToSave.isNotEmpty()) {
                saveRemoteManifest(mainSftp, remoteRoot, manifestToSave)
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
                movedLocalBooks = movedLocalCount,
                movedRemoteBooks = movedRemoteCount,
                repairedRemoteBooks = repairedRemoteCount.get(),
                updatedProgressCount = updatedProgress,
                mergedAnnotationsCount = mergedAnnotations,
                mergedSessionsCount = mergedSessions,
                readerSettingsSynced = readerSettingsSynced,
                skippedExisting = skippedCount,
                localTotalBooks = refreshedLocalBooks.size,
                remoteTotalBooks = remoteFileMap.size,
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
            clearStagingDir()
            runCatching { mainSftp?.disconnect() }
            runCatching { mainSession?.disconnect() }
            syncMutex.unlock()
        }
    }

    private fun trySalvageEpubLocal(srcFile: File): File? {
        val outFile = File.createTempFile("rebook_remote_salvage_", ".epub", sftpStagingDir())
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

            val (prefMainUri, _) = runCatching { preferencesRepository.getMainLibraryFolder() }.getOrDefault("" to "")
            val effLocalTreeUri = config.localTreeUri.ifBlank { prefMainUri }
            val safRoot = effLocalTreeUri.takeIf { it.isNotBlank() }?.let { uriStr ->
                runCatching { DocumentFile.fromTreeUri(context, Uri.parse(uriStr)) }.getOrNull()
                    ?.takeIf { it.exists() && it.canWrite() }
            }
            val internalRootDir = File(context.filesDir, "sftp_library").apply { mkdirs() }
            val safDirCache = HashMap<String, DocumentFile>()
            val safLock = Any()
            val workers = config.parallelWorkers.coerceIn(1, 6)

            // Also auto-detect any unregistered books in the local/SD sync folder so healthy local copies are found
            var localBooks = libraryRepository.getAllBooksSnapshot()
            if (importUnregisteredLocalSyncFolder(
                    safRoot = safRoot,
                    internalRootDir = internalRootDir,
                    existingBooks = localBooks,
                    workers = workers,
                    safTreeUri = effLocalTreeUri
                ) > 0
            ) {
                localBooks = libraryRepository.getAllBooksSnapshot()
            }
            val localByName = HashMap<String, BookEntity>()
            localBooks.forEach { b ->
                if (!b.sourceUri.isNullOrBlank()) {
                    localByName.putIfAbsent(resolveBookDisplayFileName(b).lowercase(Locale.US), b)
                }
            }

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
                                    val stageFile = File.createTempFile("rebook_chk_${workerId}_", ".tmp", sftpStagingDir())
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
                        val localTmp = File.createTempFile("rebook_loc_${item.idx}_", ".tmp", sftpStagingDir())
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
                        val outFile = File.createTempFile("rebook_salvage_${item.idx}_", ".epub", sftpStagingDir())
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
            clearStagingDir()
            runCatching { mainSftp?.disconnect() }
            runCatching { mainSession?.disconnect() }
            syncMutex.unlock()
        }
    }
}
