package com.rebook.app.ui.library

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rebook.app.data.sync.BookIntegrityChecker
import com.rebook.app.data.sync.IntegrityScanState
import com.rebook.app.ui.components.RebookChip
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.theme.RebookTokens
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BookIntegrityDialog(
    state: IntegrityScanState,
    onDismiss: () -> Unit,
    onStartScan: () -> Unit,
    onRepairIssues: () -> Unit
) {
    val colors = RebookTokens.colors
    val context = LocalContext.current
    val busy = state.isScanning || state.isRepairing

    val exportReportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { outUri ->
        if (outUri != null) {
            runCatching {
                val report = BookIntegrityChecker.buildReportText(state)
                context.contentResolver.openOutputStream(outUri, "wt")?.use { os ->
                    os.write(report.toByteArray(Charsets.UTF_8))
                }
                Toast.makeText(context, "무결성 리포트를 저장했습니다", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, "저장 실패: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = colors.surface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.FactCheck,
                    contentDescription = null,
                    tint = colors.foreground,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = tr("책 무결성 검사 · 복원", "Book Integrity Check & Repair"),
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
                Text(
                    text = tr(
                        "서재의 모든 책(EPUB/PDF/TXT/MD)을 정밀 검사하고 해시 DB로 이동된 파일을 자동 재연결합니다. 손상 파일은 SFTP 서버 정상본 또는 ZIP 구조 복구로 복원할 수 있습니다.",
                        "Deep-verifies all books (EPUB/PDF/TXT/MD) and auto-relinks moved files via hash DB. Corrupted files can be restored from SFTP or ZIP salvage."
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.foregroundMuted
                )

                if (busy) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = state.currentMessage.ifBlank { tr("처리 중…", "Working…") },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.foreground
                        )
                        if (state.isScanning && state.totalBooks > 0) {
                            LinearProgressIndicator(
                                progress = { state.checkedBooks.toFloat() / state.totalBooks.coerceAtLeast(1) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }

                if (state.hasCompletedScan && !busy) {
                    val allHealthy = state.issues.isEmpty()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (allHealthy) colors.surfaceMuted
                                else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f)
                            )
                            .border(
                                1.dp,
                                if (allHealthy) colors.borderSubtle
                                else MaterialTheme.colorScheme.error.copy(alpha = 0.45f),
                                RoundedCornerShape(8.dp)
                            )
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (allHealthy) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = if (allHealthy) colors.foreground else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = state.currentMessage,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (allHealthy) colors.foreground else MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.SemiBold
                            )
                            val relinkLabel = if (state.relinkedBooks > 0) " · 위치 재연결 ${state.relinkedBooks}권" else ""
                            Text(
                                text = "전체 ${state.totalBooks}권 · 정상 ${state.healthyBooks}권$relinkLabel · 복원 ${state.repairedBooks}권 · 손상 ${state.issues.size}권",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.foregroundMuted
                            )
                        }
                    }
                }

                if (state.issues.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surfaceMuted)
                            .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = tr("손상된 파일 목록 (${state.issues.size}건)", "Corrupted Files (${state.issues.size})"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.foreground
                        )
                        state.issues.take(15).forEach { item ->
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    text = "• [${item.format}] ${item.title}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.foreground
                                )
                                Text(
                                    text = "   ${item.fileName} — ${item.reason}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.foregroundMuted
                                )
                            }
                        }
                        if (state.issues.size > 15) {
                            Text(
                                text = "… 외 ${state.issues.size - 15}건 (리포트 저장/복사로 전체 확인)",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.foregroundMuted
                            )
                        }
                    }
                }

                if (state.repairLogs.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surfaceMuted)
                            .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = tr("복원 처리 내역", "Repair Log"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.foreground
                        )
                        state.repairLogs.takeLast(10).forEach { line ->
                            Text(
                                text = "• $line",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.foregroundMuted
                            )
                        }
                    }
                }

                // Action buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RebookChip(
                        label = if (state.isScanning) tr("검사 중…", "Scanning…") else tr("전체 검사", "Scan All"),
                        selected = !state.hasCompletedScan || state.issues.isEmpty(),
                        onClick = { if (!busy) onStartScan() }
                    )
                    if (state.issues.isNotEmpty()) {
                        RebookChip(
                            label = if (state.isRepairing) tr("복원 중…", "Repairing…") else tr("손상 파일 복원", "Restore Corrupted"),
                            selected = true,
                            onClick = { if (!busy) onRepairIssues() }
                        )
                    }
                }

                if (state.hasCompletedScan && (state.issues.isNotEmpty() || state.repairLogs.isNotEmpty())) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RebookChip(
                            label = tr("리스트 저장 (.txt)", "Export List (.txt)"),
                            onClick = {
                                if (!busy) {
                                    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                                    exportReportLauncher.launch("rebook_integrity_$stamp.txt")
                                }
                            }
                        )
                        RebookChip(
                            label = tr("리스트 복사", "Copy List"),
                            onClick = {
                                val report = BookIntegrityChecker.buildReportText(state)
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Rebook integrity report", report))
                                Toast.makeText(context, "손상 파일 리스트를 복사했습니다", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = onDismiss) {
                Text(tr("닫기", "Close"), fontWeight = FontWeight.SemiBold)
            }
        }
    )
}
