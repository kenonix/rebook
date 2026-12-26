package com.rebook.app.ui.library

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.rebook.app.data.sync.SftpConfig
import com.rebook.app.data.sync.SftpSyncManager
import com.rebook.app.data.sync.SftpSyncStatus
import com.rebook.app.ui.components.RebookChip
import com.rebook.app.ui.components.formatRelativeTime
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.theme.RebookTokens
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SftpSyncDialog(
    initialConfig: SftpConfig,
    syncStatus: SftpSyncStatus,
    testMessage: String?,
    isTesting: Boolean,
    onDismiss: () -> Unit,
    onSaveConfig: (SftpConfig) -> Unit,
    onTestConnection: (SftpConfig) -> Unit,
    onSyncNow: (SftpConfig) -> Unit,
    onRepairRemoteBooks: (SftpConfig) -> Unit = {}
) {
    val colors = RebookTokens.colors
    val context = LocalContext.current

    var host by remember(initialConfig.host) { mutableStateOf(initialConfig.host) }
    var portText by remember(initialConfig.port) { mutableStateOf(initialConfig.port.toString()) }
    var username by remember(initialConfig.username) { mutableStateOf(initialConfig.username) }
    var usePrivateKey by remember(initialConfig.usePrivateKey) { mutableStateOf(initialConfig.usePrivateKey) }
    var password by remember(initialConfig.password) { mutableStateOf(initialConfig.password) }
    var privateKeyPem by remember(initialConfig.privateKeyPem) { mutableStateOf(initialConfig.privateKeyPem) }
    var passphrase by remember(initialConfig.privateKeyPassphrase) { mutableStateOf(initialConfig.privateKeyPassphrase) }
    var remotePath by remember(initialConfig.remotePath) { mutableStateOf(initialConfig.remotePath) }
    var localTreeUri by remember(initialConfig.localTreeUri) { mutableStateOf(initialConfig.localTreeUri) }
    var localFolderLabel by remember(initialConfig.localFolderLabel) { mutableStateOf(initialConfig.localFolderLabel) }
    var parallelWorkers by remember(initialConfig.parallelWorkers) { mutableIntStateOf(initialConfig.parallelWorkers) }
    var verifyIntegrity by remember(initialConfig.verifyIntegrity) { mutableStateOf(initialConfig.verifyIntegrity) }
    var syncDownload by remember(initialConfig.syncDownload) { mutableStateOf(initialConfig.syncDownload) }
    var syncUpload by remember(initialConfig.syncUpload) { mutableStateOf(initialConfig.syncUpload) }
    var syncProgressAndNotes by remember(initialConfig.syncProgressAndNotes) { mutableStateOf(initialConfig.syncProgressAndNotes) }
    var syncReaderSettings by remember(initialConfig.syncReaderSettings) { mutableStateOf(initialConfig.syncReaderSettings) }
    var autoSyncOnStart by remember(initialConfig.autoSyncOnStart) { mutableStateOf(initialConfig.autoSyncOnStart) }

    // Pick local SD card / external folder via SAF with persistent R/W permission
    val pickLocalFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            val doc = runCatching { DocumentFile.fromTreeUri(context, treeUri) }.getOrNull()
            localTreeUri = treeUri.toString()
            localFolderLabel = doc?.name?.ifBlank { treeUri.lastPathSegment ?: "외부 폴더" } ?: "외부 폴더"
            Toast.makeText(context, "동기화 저장 폴더 설정: $localFolderLabel", Toast.LENGTH_SHORT).show()
        }
    }

    // Export corrupted files list as .txt report to any folder (SD card / Downloads)
    val saveCorruptedReportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { outUri ->
        if (outUri != null) {
            runCatching {
                val reportText = SftpSyncManager.buildCorruptedReportText(syncStatus.corruptedFiles)
                context.contentResolver.openOutputStream(outUri, "wt")?.use { os ->
                    os.write(reportText.toByteArray(Charsets.UTF_8))
                }
                Toast.makeText(context, "손상 파일 목록을 저장했습니다 (${syncStatus.corruptedFiles.size}건)", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, "저장 실패: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun currentConfig(): SftpConfig = initialConfig.copy(
        host = host.trim(),
        port = portText.toIntOrNull()?.coerceIn(1, 65535) ?: 22,
        username = username.trim(),
        usePrivateKey = usePrivateKey,
        password = password,
        privateKeyPem = privateKeyPem.trim(),
        privateKeyPassphrase = passphrase,
        remotePath = remotePath.trim().ifBlank { "/rebook" },
        localTreeUri = localTreeUri,
        localFolderLabel = localFolderLabel,
        parallelWorkers = parallelWorkers.coerceIn(1, 6),
        verifyIntegrity = verifyIntegrity,
        syncDownload = syncDownload,
        syncUpload = syncUpload,
        syncProgressAndNotes = syncProgressAndNotes,
        syncReaderSettings = syncReaderSettings,
        autoSyncOnStart = autoSyncOnStart
    )

    AlertDialog(
        onDismissRequest = { if (!syncStatus.isRunning) onDismiss() },
        containerColor = colors.surface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.CloudSync,
                    contentDescription = null,
                    tint = colors.foreground,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = tr("SFTP 병렬 양방향 동기화", "SFTP Parallel Bidirectional Sync"),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.foreground
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Non-destructive safety badge
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.surfaceMuted)
                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.VerifiedUser,
                        contentDescription = null,
                        tint = colors.foregroundMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = tr(
                            "비파괴 해시 동기화: 책 해시 DB로 폴더 이동·이름 변경을 중복 복사 없이 자동 추적하며, 어떤 경우에도 책 파일을 삭제하지 않습니다.",
                            "Non-destructive hash sync: tracks folder moves & renames via hash DB without duplicating or ever deleting any book file."
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.foregroundMuted
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text(tr("호스트 (IP/도메인)", "Host")) },
                        singleLine = true,
                        modifier = Modifier.weight(2.2f)
                    )
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter(Char::isDigit).take(5) },
                        label = { Text(tr("포트", "Port")) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text(tr("사용자명", "Username")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // Auth mode switch
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RebookChip(
                        label = tr("비밀번호 인증", "Password"),
                        selected = !usePrivateKey,
                        onClick = { usePrivateKey = false }
                    )
                    RebookChip(
                        label = tr("SSH 개인키", "SSH Private Key"),
                        selected = usePrivateKey,
                        onClick = { usePrivateKey = true }
                    )
                }

                if (!usePrivateKey) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(tr("비밀번호", "Password")) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    OutlinedTextField(
                        value = privateKeyPem,
                        onValueChange = { privateKeyPem = it },
                        label = { Text(tr("SSH 개인키 (PEM / OpenSSH)", "SSH Private Key")) },
                        placeholder = { Text("-----BEGIN OPENSSH PRIVATE KEY-----") },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text(tr("개인키 암호 (선택)", "Passphrase (optional)")) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                OutlinedTextField(
                    value = remotePath,
                    onValueChange = { remotePath = it },
                    label = { Text(tr("SFTP 서버 원격 폴더 경로", "Remote Folder Path")) },
                    placeholder = { Text("/rebook") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // Local storage folder picker (SD card / external folder via SAF)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.surfaceMuted)
                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FolderOpen,
                            contentDescription = null,
                            tint = colors.foregroundMuted,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = tr("메인 서재 폴더 (로컬 · 앱 · SFTP 1:1 통합)", "Main Library Folder (1:1 Local · App · SFTP)"),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.foreground
                        )
                    }
                    Text(
                        text = if (localTreeUri.isNotBlank()) {
                            "지정된 메인 폴더: ${localFolderLabel.ifBlank { "외부 폴더" }}"
                        } else {
                            tr("미지정 (앱 내부 저장소 사용 · SD카드/로컬 폴더를 지정하면 서재와 1:1 일치)", "Default: App internal storage")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.foregroundMuted
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RebookChip(
                            label = tr("메인 폴더 선택", "Choose Main Folder"),
                            selected = localTreeUri.isNotBlank(),
                            onClick = { pickLocalFolderLauncher.launch(null) }
                        )
                        if (localTreeUri.isNotBlank()) {
                            RebookChip(
                                label = tr("내부 저장소로 초기화", "Reset to Internal"),
                                onClick = {
                                    localTreeUri = ""
                                    localFolderLabel = ""
                                }
                            )
                        }
                    }
                }

                // Parallel worker count selector
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = tr("병렬 전송 워커 수", "Parallel Workers"),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.foreground
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(2, 4, 6).forEach { cnt ->
                            RebookChip(
                                label = "${cnt}x",
                                selected = parallelWorkers == cnt,
                                onClick = { parallelWorkers = cnt }
                            )
                        }
                    }
                }

                // Sync direction & integrity options
                SyncOptionRow(
                    label = tr("파일 손상(무결성) 검사 (EPUB/PDF/TXT)", "Verify file integrity (EPUB/PDF/TXT)"),
                    checked = verifyIntegrity,
                    onCheckedChange = { verifyIntegrity = it }
                )
                SyncOptionRow(
                    label = tr("서버 → 기기 책 다운로드", "Download books from server"),
                    checked = syncDownload,
                    onCheckedChange = { syncDownload = it }
                )
                SyncOptionRow(
                    label = tr("기기 → 서버 새 책 업로드", "Upload local books to server"),
                    checked = syncUpload,
                    onCheckedChange = { syncUpload = it }
                )
                SyncOptionRow(
                    label = tr("읽기 위치·하이라이트·포스트잇 병합", "Merge progress, highlights & notes"),
                    checked = syncProgressAndNotes,
                    onCheckedChange = { syncProgressAndNotes = it }
                )
                SyncOptionRow(
                    label = tr("책 내부 설정(자간·줄간격·여백·글꼴·커스텀 테마) 동기화", "Sync reader settings (spacing, margins, font, custom themes)"),
                    checked = syncReaderSettings,
                    onCheckedChange = { syncReaderSettings = it }
                )
                SyncOptionRow(
                    label = tr("앱 시작 시 자동 동기화", "Auto-sync on app launch"),
                    checked = autoSyncOnStart,
                    onCheckedChange = { autoSyncOnStart = it }
                )

                if (syncStatus.isRunning) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = syncStatus.phaseMessage.ifBlank { tr("동기화 중…", "Syncing…") },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.foreground
                        )
                        val frac = syncStatus.progressFraction
                        if (frac != null) {
                            LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                } else {
                    if (!testMessage.isNullOrBlank()) {
                        Text(
                            text = testMessage,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.foreground
                        )
                    }
                    if (!syncStatus.lastError.isNullOrBlank()) {
                        Text(
                            text = "오류: ${syncStatus.lastError}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else if (initialConfig.lastSyncedAt > 0L) {
                        Text(
                            text = "최근 동기화: ${formatRelativeTime(initialConfig.lastSyncedAt)}\n${initialConfig.lastSyncSummary}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.foregroundMuted
                        )
                    }
                }

                // Corrupted files section + export button
                if (syncStatus.corruptedFiles.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f))
                            .border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = tr(
                                    "손상 파일 ${syncStatus.corruptedFiles.size}건 감지 (저장 제외됨)",
                                    "${syncStatus.corruptedFiles.size} corrupted file(s) detected"
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        syncStatus.corruptedFiles.take(8).forEach { item ->
                            Text(
                                text = "• ${item.relPath}\n   (${item.reason})",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.foreground
                            )
                        }
                        if (syncStatus.corruptedFiles.size > 8) {
                            Text(
                                text = "… 외 ${syncStatus.corruptedFiles.size - 8}건 (목록 파일로 전체 저장 가능)",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.foregroundMuted
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            RebookChip(
                                label = if (syncStatus.isRunning) tr("복구 중…", "Repairing…") else tr("로컬에서 서버 복구", "Repair on Local"),
                                selected = true,
                                onClick = {
                                    if (!syncStatus.isRunning) {
                                        val cfg = currentConfig()
                                        onSaveConfig(cfg)
                                        onRepairRemoteBooks(cfg)
                                    }
                                }
                            )
                            RebookChip(
                                label = tr("목록 저장 (.txt)", "Save List (.txt)"),
                                onClick = {
                                    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                                    saveCorruptedReportLauncher.launch("rebook_corrupted_$stamp.txt")
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RebookChip(
                        label = if (isTesting) tr("테스트 중…", "Testing…") else tr("연결 테스트", "Test"),
                        onClick = {
                            if (!isTesting && !syncStatus.isRunning) {
                                val cfg = currentConfig()
                                onSaveConfig(cfg)
                                onTestConnection(cfg)
                            }
                        }
                    )
                    RebookChip(
                        label = if (syncStatus.isRunning) tr("작업 중…", "Working…") else tr("지금 동기화", "Sync Now"),
                        selected = true,
                        onClick = {
                            if (!syncStatus.isRunning) {
                                val cfg = currentConfig()
                                onSaveConfig(cfg)
                                onSyncNow(cfg)
                            }
                        }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RebookChip(
                        label = if (syncStatus.isRunning) tr("서버 검사·복구 중…", "Scanning & Repairing…") else tr("서버 손상 책 검사·로컬 복구", "Scan & Repair Server Books Locally"),
                        onClick = {
                            if (!syncStatus.isRunning) {
                                val cfg = currentConfig()
                                onSaveConfig(cfg)
                                onRepairRemoteBooks(cfg)
                            }
                        }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !syncStatus.isRunning,
                onClick = {
                    onSaveConfig(currentConfig())
                    onDismiss()
                }
            ) {
                Text(tr("저장 후 닫기", "Save & Close"), fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                enabled = !syncStatus.isRunning,
                onClick = onDismiss
            ) {
                Text(tr("닫기", "Close"))
            }
        }
    )
}

@Composable
private fun SyncOptionRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = RebookTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.foreground,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
