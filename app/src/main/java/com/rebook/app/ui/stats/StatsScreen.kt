package com.rebook.app.ui.stats

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material3.Icon
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.rebook.app.ui.components.CustomThemeCreatorDialog
import com.rebook.app.ui.components.ThemeImportDialog
import com.rebook.app.ui.components.exportCustomThemes
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rebook.app.domain.model.AppLanguage
import com.rebook.app.domain.model.AppThemeMode
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.ui.components.RebookBadge
import com.rebook.app.ui.components.RebookCard
import com.rebook.app.ui.components.RebookChip
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.components.RebookProgressBar
import com.rebook.app.ui.components.RebookSectionHeader
import com.rebook.app.ui.components.formatRelativeTime
import com.rebook.app.ui.i18n.localizedLabel
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.theme.RebookTokens

@Composable
fun StatsScreen(
    viewModel: StatsViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = RebookTokens.colors
    val context = LocalContext.current
    var showAppThemeCreator by remember { mutableStateOf(false) }
    var showAppThemeImport by remember { mutableStateOf(false) }
    val goalProgress = (state.todayMinutes.toFloat() / state.dailyGoalMinutes.coerceAtLeast(1)).coerceIn(0f, 1f)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(tr("활동 · 설정", "Activity"), color = colors.foreground, style = MaterialTheme.typography.titleLarge)
            RebookBadge(
                text = tr("${state.streakDays}일 연속", "${state.streakDays}d streak"),
                textColor = if (state.streakDays > 0) colors.statusSuccess else colors.foregroundMuted,
                backgroundColor = if (state.streakDays > 0) colors.statusSuccessBg else colors.surfaceMuted
            )
        }
        RebookDivider()

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // SFTP Reading Records & Goal Sync Card (auto + manual sync)
            item {
                val syncSt = state.activitySyncStatus
                RebookCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CloudSync,
                                    contentDescription = null,
                                    tint = if (state.isSftpConfigured) colors.accentPrimary else colors.foregroundSubtle,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = tr("독서 기록 · 목표 SFTP 동기화", "Reading Activity SFTP Sync"),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.foreground
                                )
                            }
                            RebookChip(
                                label = if (syncSt.isSyncing) tr("동기화 중…", "Syncing…") else tr("수동 동기화", "Sync Now"),
                                selected = state.isSftpConfigured && !syncSt.isSyncing,
                                onClick = {
                                    if (!syncSt.isSyncing) {
                                        if (!state.isSftpConfigured) {
                                            Toast.makeText(
                                                context,
                                                "먼저 서재 메뉴에서 SFTP 서버를 설정해 주세요",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } else {
                                            viewModel.syncActivityManually()
                                        }
                                    }
                                }
                            )
                        }
                        val statusText = when {
                            !state.isSftpConfigured -> tr(
                                "SFTP 서버 미설정 (서재 메뉴 → SFTP 서버 동기화에서 설정하면 독서 시간·목표·기록이 자동 동기화됩니다)",
                                "SFTP not configured. Configure SFTP in Library menu to auto-sync reading time, goal & records."
                            )
                            syncSt.isSyncing -> tr("서버와 독서 시간·목표·기록 병합 중…", "Merging reading time, goal & records with server…")
                            !syncSt.lastError.isNullOrBlank() -> syncSt.lastError
                            syncSt.lastSyncedAt > 0L -> {
                                val ago = formatRelativeTime(syncSt.lastSyncedAt)
                                val detail = syncSt.lastSummary?.let { " · $it" }.orEmpty()
                                tr("마지막 동기화: $ago$detail", "Last synced: $ago$detail")
                            }
                            else -> tr(
                                "자동 동기화 활성화됨 (독서 시간·목표·기록 변경 시 자동 반영)",
                                "Auto-sync active (updates sync automatically whenever SFTP is reachable)"
                            )
                        }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (!syncSt.lastError.isNullOrBlank() && state.isSftpConfigured) {
                                MaterialTheme.colorScheme.error
                            } else {
                                colors.foregroundMuted
                            }
                        )
                        RebookDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.setSyncReaderSettings(!state.syncReaderSettings) },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = tr("책 내부 설정 동기화 (자간·여백·글꼴·테마)", "Sync Reader Settings (Spacing·Font·Themes)"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.foreground
                                )
                                Text(
                                    text = tr(
                                        "자간, 줄 간격, 글자 크기, 여백, 커스텀 테마를 SFTP로 함께 동기화합니다",
                                        "Sync letter spacing, line height, font size, margins & custom themes over SFTP"
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.foregroundSubtle
                                )
                            }
                            Switch(
                                checked = state.syncReaderSettings,
                                onCheckedChange = { viewModel.setSyncReaderSettings(it) }
                            )
                        }
                    }
                }
            }

            // Daily Reading Goal Card
            item {
                RebookCard {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(tr("하루 독서 목표", "Daily Reading Goal"), style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = tr("${state.todayMinutes} / ${state.dailyGoalMinutes}분", "${state.todayMinutes} / ${state.dailyGoalMinutes} min"),
                                color = colors.foregroundMuted,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        RebookProgressBar(progress = goalProgress, height = 6.dp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(15, 30, 45, 60).forEach { target ->
                                RebookChip(
                                    label = tr("${target}분", "${target}m"),
                                    selected = state.dailyGoalMinutes == target,
                                    mono = true,
                                    onClick = { viewModel.setDailyGoal(target) }
                                )
                            }
                        }
                    }
                }
            }

            // 2x2 Telemetry Grid
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricTile(
                        label = tr("총 독서 시간", "TOTAL TIME"),
                        value = tr("${state.totalMinutes}분", "${state.totalMinutes}m"),
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = tr("완독한 책", "COMPLETED"),
                        value = "${state.completedBooks}",
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = tr("하이라이트 · 메모", "ANNOTATIONS"),
                        value = "${state.totalHighlights}",
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 7-Day Activity Bar Chart
            item {
                RebookCard {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        RebookSectionHeader(title = tr("최근 7일", "Last 7 Days"), trailing = tr("분", "minutes"))
                        val maxMins = (state.last7Days.maxOfOrNull { it.minutes } ?: 1).coerceAtLeast(10)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(100.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            state.last7Days.forEach { point ->
                                val ratio = (point.minutes.toFloat() / maxMins).coerceIn(0.06f, 1f)
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Bottom,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        text = if (point.minutes > 0) "${point.minutes}" else "",
                                        color = colors.foregroundSubtle,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Box(
                                        modifier = Modifier
                                            .width(18.dp)
                                            .height((64 * ratio).dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(
                                                if (point.minutes > 0) colors.accentPrimary else colors.surfaceMuted
                                            )
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = point.dayLabel,
                                        color = colors.foregroundSubtle,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Workspace Language, Theme & Page Turn Direction
            item {
                RebookCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(tr("언어 / Language", "Language / 언어"), style = MaterialTheme.typography.titleSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AppLanguage.entries.forEach { lang ->
                                    RebookChip(
                                        label = lang.label,
                                        selected = state.appLanguage == lang,
                                        onClick = { viewModel.setAppLanguage(lang) }
                                    )
                                }
                            }
                        }
                        RebookDivider()
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(tr("앱 테마", "Workspace Theme"), style = MaterialTheme.typography.titleSmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    RebookChip(
                                        label = tr("만들기", "Create"),
                                        leadingIcon = Icons.Outlined.Add,
                                        onClick = { showAppThemeCreator = true }
                                    )
                                    RebookChip(
                                        label = tr("가져오기", "Import"),
                                        leadingIcon = Icons.Outlined.Download,
                                        onClick = { showAppThemeImport = true }
                                    )
                                    RebookChip(
                                        label = tr("내보내기", "Export"),
                                        leadingIcon = Icons.Outlined.IosShare,
                                        onClick = {
                                            exportCustomThemes(context, state.customAppThemes, "Rebook App Themes")
                                        }
                                    )
                                }
                            }
                            // Built-in App Themes in clean 4-column grid (no cramped 1-line scroll)
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                AppThemeMode.entries.chunked(4).forEach { rowModes ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        rowModes.forEach { mode ->
                                            val isSel = state.activeCustomAppThemeId == null && state.appThemeMode == mode
                                            Box(modifier = Modifier.weight(1f)) {
                                                RebookChip(
                                                    label = mode.localizedLabel(),
                                                    selected = isSel,
                                                    onClick = { viewModel.setAppTheme(mode) },
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            if (state.customAppThemes.isNotEmpty()) {
                                Text(
                                    text = tr("내 커스텀 앱 테마", "My Custom App Themes"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.foregroundMuted
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    state.customAppThemes.chunked(2).forEach { rowPresets ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            rowPresets.forEach { preset ->
                                                val isSel = state.activeCustomAppThemeId == preset.id
                                                val typoSummary = preset.typography?.shortSummary(
                                                    isEnglish = state.appLanguage == AppLanguage.EN
                                                ).orEmpty()
                                                Row(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(Color(preset.backgroundHex))
                                                        .border(
                                                            if (isSel) 2.dp else 1.dp,
                                                            if (isSel) colors.accentPrimary else colors.borderStrong,
                                                            RoundedCornerShape(8.dp)
                                                        )
                                                        .clickable { viewModel.selectCustomAppTheme(preset.id) }
                                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Column(modifier = Modifier.weight(1f).padding(end = 4.dp)) {
                                                        Text(
                                                            text = preset.name,
                                                            color = Color(preset.textHex),
                                                            style = MaterialTheme.typography.labelMedium,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        if (typoSummary.isNotBlank()) {
                                                            Text(
                                                                text = typoSummary,
                                                                color = Color(preset.textHex).copy(alpha = 0.72f),
                                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                    }
                                                    Icon(
                                                        imageVector = Icons.Outlined.Close,
                                                        contentDescription = "Delete",
                                                        tint = Color(preset.textHex).copy(alpha = 0.7f),
                                                        modifier = Modifier
                                                            .size(14.dp)
                                                            .clickable { viewModel.deleteCustomAppTheme(preset.id) }
                                                    )
                                                }
                                            }
                                            if (rowPresets.size == 1) {
                                                Spacer(modifier = Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        RebookDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(tr("책 넘김 방향", "Page Turn Direction"), style = MaterialTheme.typography.titleSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PageTurnDirection.entries.forEach { dir ->
                                    RebookChip(
                                        label = dir.localizedLabel(),
                                        selected = state.pageTurnDirection == dir,
                                        onClick = { viewModel.setPageTurnDirection(dir) }
                                    )
                                }
                            }
                        }
                        RebookDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Text(
                                    text = tr("재스캔 시 없는 파일 자동 삭제", "Remove Missing Files on Rescan"),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.foreground
                                )
                                Text(
                                    text = tr(
                                        "폴더 다시 스캔 시 기기에서 삭제된 책은 서재 목록에서도 자동으로 제거합니다",
                                        "Automatically remove books whose source files no longer exist when rescanning"
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.foregroundSubtle
                                )
                            }
                            Switch(
                                checked = state.removeMissingOnRescan,
                                onCheckedChange = { viewModel.setRemoveMissingOnRescan(it) }
                            )
                        }
                    }
                }
            }

            // Visual Reading Timeline
            item {
                RebookSectionHeader(
                    title = tr("독서 기록", "Session Timeline"),
                    trailing = tr("${state.recentSessions.size}건", "${state.recentSessions.size} logged"),
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (state.recentSessions.isEmpty()) {
                item {
                    Text(
                        text = tr("아직 기록된 독서 세션이 없습니다", "No reading sessions logged yet"),
                        color = colors.foregroundSubtle,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            } else {
                items(state.recentSessions, key = { it.id }) { session ->
                    RebookCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(colors.statusSuccess)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = session.bookTitle,
                                        color = colors.foreground,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = tr(
                                            "${(session.durationSeconds / 60).coerceAtLeast(1)}분 · ${session.pagesTurned}쪽",
                                            "${(session.durationSeconds / 60).coerceAtLeast(1)}m · ${session.pagesTurned} turns"
                                        ),
                                        color = colors.foregroundSubtle,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                            Text(
                                text = formatRelativeTime(session.startedAt),
                                color = colors.foregroundSubtle,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAppThemeCreator) {
        CustomThemeCreatorDialog(
            isAppTheme = true,
            initialBgHex = colors.canvas.toArgb().toLong() and 0xFFFFFFFFL,
            initialTextHex = colors.foreground.toArgb().toLong() and 0xFFFFFFFFL,
            initialAccentHex = colors.accentPrimary.toArgb().toLong() and 0xFFFFFFFFL,
            currentSettings = state.readerSettings,
            onSave = { preset -> viewModel.saveCustomAppTheme(preset) },
            onDismiss = { showAppThemeCreator = false }
        )
    }

    if (showAppThemeImport) {
        ThemeImportDialog(
            title = tr("앱 테마 가져오기 (JSON)", "Import App Theme (JSON)"),
            onImportJson = { json ->
                viewModel.importCustomAppThemes(json) { count ->
                    Toast.makeText(
                        context,
                        if (count > 0) "${count}개 테마를 가져왔습니다" else "유효한 테마 JSON이 아닙니다",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            },
            onDismiss = { showAppThemeImport = false }
        )
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val colors = RebookTokens.colors
    RebookCard(modifier = modifier) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label,
                color = colors.foregroundSubtle,
                style = MaterialTheme.typography.labelSmall
            )
            Text(
                text = value,
                color = colors.foreground,
                style = MaterialTheme.typography.headlineSmall
            )
        }
    }
}
