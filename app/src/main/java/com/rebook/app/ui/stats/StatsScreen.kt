package com.rebook.app.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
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
                            Text(tr("앱 테마", "Workspace Theme"), style = MaterialTheme.typography.titleSmall)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AppThemeMode.entries.forEach { mode ->
                                    RebookChip(
                                        label = mode.localizedLabel(),
                                        selected = state.appThemeMode == mode,
                                        onClick = { viewModel.setAppTheme(mode) }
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
