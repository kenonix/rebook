package com.rebook.app.ui.notes

import android.content.Intent
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rebook.app.domain.model.AnnotationType
import com.rebook.app.domain.model.BookAnnotation
import com.rebook.app.ui.components.RebookBadge
import com.rebook.app.ui.components.RebookCard
import com.rebook.app.ui.components.RebookChip
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.components.formatRelativeTime
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.reader.PdfNoteMemoEditorDialog
import com.rebook.app.ui.reader.PdfNoteMemoPayload
import com.rebook.app.ui.reader.drawNoteStroke
import com.rebook.app.ui.theme.RebookTokens
import kotlin.math.min

@Composable
fun NotesScreen(
    viewModel: NotesViewModel,
    onOpenBook: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = RebookTokens.colors
    val context = LocalContext.current
    var editingNoteMemo by remember { mutableStateOf<BookAnnotation?>(null) }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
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
                            NotesFilter.NOTE_MEMOS -> tr("노트 메모", "Note Memos")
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
                            onClick = {
                                if (ann.type == AnnotationType.NOTE_MEMO) {
                                    editingNoteMemo = ann
                                } else {
                                    onOpenBook(ann.bookId)
                                }
                            },
                            onOpenBook = { onOpenBook(ann.bookId) },
                            onDelete = { viewModel.deleteAnnotation(ann.id) }
                        )
                    }
                }
            }
        }

        // Open Note Memo directly inside Notes tab for full viewing/editing!
        val activeMemo = editingNoteMemo
        if (activeMemo != null) {
            PdfNoteMemoEditorDialog(
                bookTitle = activeMemo.bookTitle.ifBlank { tr("노트 메모", "Note Memo") },
                currentPage = activeMemo.chapterIndex.coerceAtLeast(0),
                existingAnnotation = activeMemo,
                initialBookScoped = activeMemo.chapterIndex < 0,
                isChapterScopedUnit = activeMemo.chapterTitle.startsWith("Ch", ignoreCase = true),
                onSave = { _, pageIndex, title, payloadJson ->
                    viewModel.updateNoteMemo(activeMemo, pageIndex, title, payloadJson)
                },
                onDelete = { id ->
                    viewModel.deleteAnnotation(id)
                    editingNoteMemo = null
                },
                onDismiss = { editingNoteMemo = null }
            )
        }
    }
}

@Composable
private fun annotationTypeBadgeLabel(type: AnnotationType): String = when (type) {
    AnnotationType.NOTE_MEMO -> tr("노트 메모", "Note Memo")
    AnnotationType.POST_IT -> tr("포스트잇", "Post-it")
    AnnotationType.NOTE -> tr("메모", "Note")
    AnnotationType.HIGHLIGHT -> tr("하이라이트", "Highlight")
    AnnotationType.UNDERLINE -> tr("밑줄", "Underline")
    AnnotationType.PDF_UNDERLINE -> tr("PDF 밑줄", "PDF Underline")
    AnnotationType.BOOKMARK -> tr("북마크", "Bookmark")
    AnnotationType.READING_LINE -> tr("읽기 위치", "Reading Line")
}

@Composable
private fun NoteCard(
    annotation: BookAnnotation,
    onClick: () -> Unit,
    onOpenBook: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = RebookTokens.colors
    val isNoteMemo = annotation.type == AnnotationType.NOTE_MEMO
    val noteMemoPayload = remember(annotation.id, annotation.note, annotation.excerpt) {
        if (isNoteMemo) PdfNoteMemoPayload.fromJson(annotation.note, fallbackTitle = annotation.excerpt) else null
    }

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
                    RebookBadge(text = annotationTypeBadgeLabel(annotation.type))
                    Text(
                        text = annotation.bookTitle,
                        color = colors.foregroundMuted,
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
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

            if (isNoteMemo && noteMemoPayload != null) {
                val displayTitle = noteMemoPayload.title.ifBlank {
                    annotation.excerpt.ifBlank { tr("노트 메모", "Note Memo") }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Draw,
                        contentDescription = null,
                        tint = Color(0xFF2563EB),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = displayTitle,
                        color = colors.foreground,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                NoteMemoCanvasPreview(
                    payload = noteMemoPayload,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp)
                )

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val scopeLabel = if (annotation.chapterIndex < 0) {
                        tr("책 전체", "Book-wide")
                    } else {
                        annotation.chapterTitle.ifBlank { "Page ${annotation.chapterIndex + 1}" }
                    }
                    val canvasMeta = if (noteMemoPayload.strokes.isEmpty()) {
                        tr("빈 노트", "Empty note")
                    } else {
                        tr("필기 ${noteMemoPayload.strokes.size}획", "${noteMemoPayload.strokes.size} strokes")
                    }
                    Text(
                        text = "$scopeLabel · $canvasMeta",
                        color = colors.foregroundSubtle,
                        style = MaterialTheme.typography.labelSmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RebookChip(
                            label = tr("노트 열기", "Open Note"),
                            leadingIcon = Icons.Outlined.Draw,
                            selected = true,
                            onClick = onClick
                        )
                        RebookChip(
                            label = tr("책 열기", "Book"),
                            leadingIcon = Icons.Outlined.AutoStories,
                            onClick = onOpenBook
                        )
                    }
                }
            } else {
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

                // Never render raw encoded metadata (PDF_UNDERLINE rects / READING_LINE offsets) or duplicate Post-it text
                val showTextNote = annotation.note.isNotBlank() &&
                    annotation.type != AnnotationType.PDF_UNDERLINE &&
                    annotation.type != AnnotationType.READING_LINE &&
                    !(annotation.type == AnnotationType.POST_IT && annotation.note.trim() == annotation.excerpt.trim())

                if (showTextNote) {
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
                val footerLocation = if (annotation.type == AnnotationType.PDF_UNDERLINE ||
                    annotation.chapterTitle.startsWith("Page ", ignoreCase = true)
                ) {
                    annotation.chapterTitle
                } else {
                    "${annotation.chapterTitle} · ¶${annotation.paragraphIndex + 1}"
                }
                Text(
                    text = footerLocation,
                    color = colors.foregroundSubtle,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

@Composable
private fun NoteMemoCanvasPreview(
    payload: PdfNoteMemoPayload,
    modifier: Modifier = Modifier
) {
    val colors = RebookTokens.colors
    val bgColor = Color(payload.bgColorHex)
    val isBgDark = (0.299f * bgColor.red + 0.587f * bgColor.green + 0.114f * bgColor.blue) < 0.45f
    val lineColor = if (isBgDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)
    val shape = RoundedCornerShape(10.dp)

    Box(
        modifier = modifier
            .clip(shape)
            .background(bgColor)
            .border(1.dp, colors.borderStrong, shape)
            .clipToBounds()
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Subtle notebook ruled lines
            val ruleStep = 26.dp.toPx()
            var y = ruleStep
            while (y < size.height) {
                drawLine(
                    color = lineColor,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1f
                )
                y += ruleStep
            }

            if (payload.strokes.isNotEmpty()) {
                var minX = Float.POSITIVE_INFINITY
                var minY = Float.POSITIVE_INFINITY
                var maxX = Float.NEGATIVE_INFINITY
                var maxY = Float.NEGATIVE_INFINITY
                for (stroke in payload.strokes) {
                    for (pt in stroke.points) {
                        if (pt.x < minX) minX = pt.x
                        if (pt.y < minY) minY = pt.y
                        if (pt.x > maxX) maxX = pt.x
                        if (pt.y > maxY) maxY = pt.y
                    }
                }
                if (minX.isFinite() && minY.isFinite() && maxX.isFinite() && maxY.isFinite()) {
                    val contentW = (maxX - minX).coerceAtLeast(80f)
                    val contentH = (maxY - minY).coerceAtLeast(60f)
                    val pad = 12.dp.toPx()
                    val availW = (size.width - pad * 2f).coerceAtLeast(1f)
                    val availH = (size.height - pad * 2f).coerceAtLeast(1f)
                    val scale = min(availW / contentW, availH / contentH).coerceIn(0.05f, 1.25f)
                    val drawW = contentW * scale
                    val drawH = contentH * scale
                    val offsetX = (size.width - drawW) / 2f - minX * scale
                    val offsetY = (size.height - drawH) / 2f - minY * scale

                    withTransform({
                        translate(left = offsetX, top = offsetY)
                        scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
                    }) {
                        for (stroke in payload.strokes) {
                            drawNoteStroke(stroke)
                        }
                    }
                }
            }
        }

        if (payload.strokes.isEmpty()) {
            Text(
                text = tr("탭하여 필기 노트 열기", "Tap to open note canvas"),
                color = if (isBgDark) Color.White.copy(alpha = 0.55f) else Color.Black.copy(alpha = 0.45f),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.Center)
            )
        }
    }
}
