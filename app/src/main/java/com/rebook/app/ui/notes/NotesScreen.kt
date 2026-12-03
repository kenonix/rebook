package com.rebook.app.ui.notes

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rebook.app.domain.model.BookAnnotation
import com.rebook.app.ui.components.RebookBadge
import com.rebook.app.ui.components.RebookCard
import com.rebook.app.ui.components.RebookChip
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.components.formatRelativeTime
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.theme.RebookTokens

@Composable
fun NotesScreen(
    viewModel: NotesViewModel,
    onOpenBook: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = RebookTokens.colors
    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(tr("노트", "Notes"), color = colors.foreground, style = MaterialTheme.typography.titleLarge)
                RebookBadge(text = tr("${state.annotations.size}개", "${state.annotations.size} entries"))
            }

            RebookChip(
                label = tr("MD 내보내기", "Export MD"),
                leadingIcon = Icons.Outlined.IosShare,
                onClick = {
                    val markdown = viewModel.exportAsMarkdown()
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Rebook Reading Notes")
                        putExtra(Intent.EXTRA_TEXT, markdown)
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Export Notes"))
                }
            )
        }
        RebookDivider()

        // Search input + filter row
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = colors.foregroundSubtle,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (state.query.isEmpty()) {
                        Text(
                            text = tr("하이라이트 및 메모 검색…", "Filter highlights & notes…"),
                            color = colors.foregroundSubtle,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    BasicTextField(
                        value = state.query,
                        onValueChange = viewModel::setQuery,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.foreground),
                        cursorBrush = SolidColor(colors.foreground),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                NotesFilter.entries.forEach { filter ->
                    val filterLabel = when (filter) {
                        NotesFilter.ALL -> tr("전체", "All")
                        NotesFilter.HIGHLIGHTS -> tr("하이라이트", "Highlights")
                        NotesFilter.NOTES -> tr("메모", "Notes")
                        NotesFilter.BOOKMARKS -> tr("북마크", "Bookmarks")
                    }
                    RebookChip(
                        label = filterLabel,
                        selected = state.filter == filter,
                        onClick = { viewModel.setFilter(filter) }
                    )
                }
            }
        }

        if (state.annotations.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = tr("아직 기록된 하이라이트나 메모가 없습니다", "No annotations recorded yet"),
                    color = colors.foregroundSubtle,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(state.annotations, key = { it.id }) { ann ->
                    NoteCard(
                        annotation = ann,
                        onClick = { onOpenBook(ann.bookId) },
                        onDelete = { viewModel.deleteAnnotation(ann.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun NoteCard(
    annotation: BookAnnotation,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = RebookTokens.colors
    RebookCard(onClick = onClick) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    RebookBadge(text = annotation.type.name)
                    Text(
                        text = annotation.bookTitle,
                        color = colors.foregroundMuted,
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                        maxLines = 1
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = formatRelativeTime(annotation.createdAt),
                        color = colors.foregroundSubtle,
                        style = MaterialTheme.typography.labelSmall
                    )
                    IconButton(onClick = onDelete, modifier = Modifier.size(26.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Delete",
                            tint = colors.foregroundSubtle,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(36.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(annotation.tone.hexLight).copy(alpha = 0.9f))
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = annotation.excerpt,
                    color = colors.foreground,
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            if (annotation.note.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                RebookDivider()
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = annotation.note,
                    color = colors.foregroundMuted,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "${annotation.chapterTitle} · ¶${annotation.paragraphIndex + 1}",
                color = colors.foregroundSubtle,
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}
