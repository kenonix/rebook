package com.rebook.app.ui.library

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
import androidx.compose.material.icons.outlined.VerifiedUser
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.rebook.app.data.sync.SftpConfig
import com.rebook.app.data.sync.SftpSyncStatus
import com.rebook.app.ui.components.RebookChip
import com.rebook.app.ui.components.formatRelativeTime
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.theme.RebookTokens

@Composable
fun SftpSyncDialog(
    initialConfig: SftpConfig,
    syncStatus: SftpSyncStatus,
    testMessage: String?,
    isTesting: Boolean,
    onDismiss: () -> Unit,
    onSaveConfig: (SftpConfig) -> Unit,
    onTestConnection: (SftpConfig) -> Unit,
    onSyncNow: (SftpConfig) -> Unit
) {
    val colors = RebookTokens.colors

    var host by remember(initialConfig.host) { mutableStateOf(initialConfig.host) }
    var portText by remember(initialConfig.port) { mutableStateOf(initialConfig.port.toString()) }
    var username by remember(initialConfig.username) { mutableStateOf(initialConfig.username) }
    var usePrivateKey by remember(initialConfig.usePrivateKey) { mutableStateOf(initialConfig.usePrivateKey) }
    var password by remember(initialConfig.password) { mutableStateOf(initialConfig.password) }
    var privateKeyPem by remember(initialConfig.privateKeyPem) { mutableStateOf(initialConfig.privateKeyPem) }
    var passphrase by remember(initialConfig.privateKeyPassphrase) { mutableStateOf(initialConfig.privateKeyPassphrase) }
    var remotePath by remember(initialConfig.remotePath) { mutableStateOf(initialConfig.remotePath) }
    var syncDownload by remember(initialConfig.syncDownload) { mutableStateOf(initialConfig.syncDownload) }
    var syncUpload by remember(initialConfig.syncUpload) { mutableStateOf(initialConfig.syncUpload) }
    var syncProgressAndNotes by remember(initialConfig.syncProgressAndNotes) { mutableStateOf(initialConfig.syncProgressAndNotes) }
    var autoSyncOnStart by remember(initialConfig.autoSyncOnStart) { mutableStateOf(initialConfig.autoSyncOnStart) }

    fun currentConfig(): SftpConfig = initialConfig.copy(
        host = host.trim(),
        port = portText.toIntOrNull()?.coerceIn(1, 65535) ?: 22,
        username = username.trim(),
        usePrivateKey = usePrivateKey,
        password = password,
        privateKeyPem = privateKeyPem.trim(),
        privateKeyPassphrase = passphrase,
        remotePath = remotePath.trim().ifBlank { "/rebook" },
        syncDownload = syncDownload,
        syncUpload = syncUpload,
        syncProgressAndNotes = syncProgressAndNotes,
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
                    text = tr("SFTP 양방향 동기화", "SFTP Bidirectional Sync"),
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
                            "안전 모드: .part 원자적 전송 및 비파괴 병합으로 연결이 끊겨도 기존 책·하이라이트가 삭제되지 않습니다.",
                            "Safe mode: atomic .part transfers & non-destructive merge prevent book/note loss."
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
                    label = { Text(tr("원격 폴더 경로", "Remote Path")) },
                    placeholder = { Text("/rebook") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // Sync direction & options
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
                        label = if (syncStatus.isRunning) tr("동기화 중…", "Syncing…") else tr("지금 동기화", "Sync Now"),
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
