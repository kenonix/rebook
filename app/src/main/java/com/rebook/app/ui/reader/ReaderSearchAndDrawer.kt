package com.rebook.app.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rebook.app.domain.model.AnnotationType
import com.rebook.app.domain.model.BookAnnotation
import com.rebook.app.domain.model.Chapter
import com.rebook.app.domain.model.SearchHit
import com.rebook.app.ui.components.RebookBadge
import com.rebook.app.ui.components.RebookChip
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.theme.RebookTokens

@Composable
fun ContentsAndAnnotationsSheet(
    chapters: List<Chapter>,
    currentChapterIndex: Int,
    annotations: List<BookAnnotation>,
    onSelectChapter: (Int) -> Unit,
    onJumpToAnnotation: (BookAnnotation) -> Unit,
    onDeleteAnnotation: (Long) -> Unit,
    onReparseBook: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors
    var selectedTab by remember { mutableIntStateOf(0) }
    var isExpanded by remember { mutableStateOf(false) }
    val heightFraction by animateFloatAsState(
        targetValue = if (isExpanded) 0.94f else 0.72f,
        label = "contents_sheet_height"
    )
    val tocChapters = remember(chapters) {
        val real = chapters.filter { it.title.isNotBlank() && !it.title.startsWith("섹션 ") }
        if (real.isNotEmpty()) real else chapters
    }
    val bookmarks = remember(annotations) { annotations.filter { it.type == AnnotationType.BOOKMARK } }
    val highlights = remember(annotations) {
        annotations.filter { it.type != AnnotationType.BOOKMARK && it.type != AnnotationType.READING_LINE }
    }

    val initialTocScrollIdx = remember(tocChapters, currentChapterIndex) {
        val pos = tocChapters.indexOfFirst { it.index == currentChapterIndex }
        if (pos > 2) pos - 2 else 0
    }
    val tocListState = rememberLazyListState(initialFirstVisibleItemIndex = initialTocScrollIdx)
    val bookmarksListState = rememberLazyListState()
    val highlightsListState = rememberLazyListState()

    BackHandler(onBack = onDismiss)

    Box(modifier = Modifier.fillMaxSize()) {
        // Dimmed backdrop scrim; tap outside sheet to close
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        )

        val sheetShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(heightFraction)
                .clip(sheetShape)
                .background(colors.surface)
                .border(1.dp, colors.borderStrong, sheetShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .navigationBarsPadding()
        ) {
            // Fixed draggable header bar ONLY — scrolling the list below NEVER moves or dismisses the sheet!
            var headerDragAccum = 0f
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(isExpanded) {
                        detectVerticalDragGestures(
                            onDragStart = { headerDragAccum = 0f },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                headerDragAccum += dragAmount
                            },
                            onDragEnd = {
                                when {
                                    headerDragAccum < -45f -> isExpanded = true
                                    headerDragAccum > 70f && isExpanded -> isExpanded = false
                                    headerDragAccum > 90f && !isExpanded -> onDismiss()
                                }
                                headerDragAccum = 0f
                            }
                        )
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(colors.borderStrong)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = tr("목차 · 북마크 · 메모", "Contents & Notes"),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.foreground
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RebookChip(
                            label = tr("새로고침", "Refresh"),
                            onClick = {
                                onReparseBook()
                                onDismiss()
                            }
                        )
                        RebookChip(
                            label = if (isExpanded) tr("기본", "Normal") else tr("전체", "Expand"),
                            selected = isExpanded,
                            onClick = { isExpanded = !isExpanded }
                        )
                        IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = tr("닫기", "Close"),
                                tint = colors.foregroundMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RebookChip(
                        label = tr("목차 (${tocChapters.size})", "Contents (${tocChapters.size})"),
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 }
                    )
                    RebookChip(
                        label = tr("북마크 (${bookmarks.size})", "Bookmarks (${bookmarks.size})"),
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 }
                    )
                    RebookChip(
                        label = tr("메모 (${highlights.size})", "Notes (${highlights.size})"),
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 }
                    )
                }
            }

            RebookDivider()

            // Completely isolated scrollable list — no ModalBottomSheet nested-scroll interference!
            when (selectedTab) {
                0 -> {
                    LazyColumn(
                        state = tocListState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        items(tocChapters, key = { it.index }) { chapter ->
                            val isCurrent = chapter.index == currentChapterIndex
                            val clampedDepth = chapter.depth.coerceIn(0, 3)
                            val dotSize = when (clampedDepth) {
                                0 -> 8.dp
                                1 -> 6.dp
                                else -> 4.dp
                            }
                            val dotColor = when (clampedDepth) {
                                0 -> if (isCurrent) colors.accentPrimary else colors.foreground
                                1 -> Color(0xFFD97706)
                                else -> Color(0xFF64748B)
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isCurrent) colors.surfaceMuted else Color.Transparent)
                                    .clickable {
                                        onSelectChapter(chapter.index)
                                        onDismiss()
                                    }
                                    .padding(
                                        start = (clampedDepth * 18 + if (isCurrent) 8 else 0).dp,
                                        end = if (isCurrent) 8.dp else 0.dp,
                                        top = if (clampedDepth == 0) 12.dp else 9.dp,
                                        bottom = if (clampedDepth == 0) 12.dp else 9.dp
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    if (clampedDepth > 0) {
                                        Text(
                                            text = "└",
                                            color = colors.foregroundSubtle,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(end = 6.dp)
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(dotSize)
                                            .clip(CircleShape)
                                            .background(dotColor)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = chapter.title,
                                        color = when {
                                            isCurrent -> colors.foreground
                                            clampedDepth == 0 -> colors.foreground
                                            else -> colors.foregroundMuted
                                        },
                                        fontWeight = when {
                                            isCurrent -> FontWeight.SemiBold
                                            clampedDepth == 0 -> FontWeight.Medium
                                            else -> FontWeight.Normal
                                        },
                                        style = when (clampedDepth) {
                                            0 -> MaterialTheme.typography.bodyLarge
                                            1 -> MaterialTheme.typography.bodyMedium
                                            else -> MaterialTheme.typography.bodySmall
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                RebookBadge(text = "${chapter.wordCount}w")
                            }
                            RebookDivider()
                        }
                        item { Spacer(modifier = Modifier.height(20.dp)) }
                    }
                }

                1 -> {
                    LazyColumn(
                        state = bookmarksListState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        if (bookmarks.isEmpty()) {
                            item {
                                Text(
                                    text = tr("아직 저장된 북마크가 없습니다", "No bookmarks yet"),
                                    color = colors.foregroundSubtle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(vertical = 20.dp)
                                )
                            }
                        } else {
                            items(bookmarks, key = { it.id }) { bm ->
                                AnnotationDrawerRow(
                                    annotation = bm,
                                    onClick = {
                                        onJumpToAnnotation(bm)
                                        onDismiss()
                                    },
                                    onDelete = { onDeleteAnnotation(bm.id) }
                                )
                                RebookDivider()
                            }
                        }
                        item { Spacer(modifier = Modifier.height(20.dp)) }
                    }
                }

                2 -> {
                    LazyColumn(
                        state = highlightsListState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        if (highlights.isEmpty()) {
                            item {
                                Text(
                                    text = tr("문단을 길게 눌러 하이라이트나 메모를 추가하세요", "Long-press any paragraph to highlight or add a note"),
                                    color = colors.foregroundSubtle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(vertical = 20.dp)
                                )
                            }
                        } else {
                            items(highlights, key = { it.id }) { hl ->
                                AnnotationDrawerRow(
                                    annotation = hl,
                                    onClick = {
                                        onJumpToAnnotation(hl)
                                        onDismiss()
                                    },
                                    onDelete = { onDeleteAnnotation(hl.id) }
                                )
                                RebookDivider()
                            }
                        }
                        item { Spacer(modifier = Modifier.height(20.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnnotationDrawerRow(
    annotation: BookAnnotation,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = RebookTokens.colors
    val displayNoteText = remember(annotation.id, annotation.type, annotation.note, annotation.excerpt) {
        when (annotation.type) {
            AnnotationType.NOTE_MEMO -> {
                val payload = PdfNoteMemoPayload.fromJson(annotation.note, annotation.excerpt)
                if (payload.strokes.isEmpty()) "노트 메모 (빈 노트)" else "노트 메모 · 필기 ${payload.strokes.size}획"
            }
            AnnotationType.PDF_UNDERLINE, AnnotationType.READING_LINE -> ""
            AnnotationType.POST_IT -> if (annotation.note.trim() == annotation.excerpt.trim()) "" else annotation.note
            else -> annotation.note
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .padding(top = 4.dp)
                .width(3.dp)
                .height(32.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(annotation.tone.hexLight).copy(alpha = 0.9f))
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (annotation.chapterIndex < 0) {
                    tr("책 전체", "Book-wide")
                } else {
                    "${annotation.chapterTitle} · ¶${annotation.paragraphIndex + 1}"
                },
                color = colors.foregroundSubtle,
                style = MaterialTheme.typography.labelSmall
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = annotation.excerpt,
                color = colors.foreground,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (displayNoteText.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = displayNoteText,
                    color = colors.foregroundMuted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
            Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = "Delete",
                tint = colors.foregroundSubtle,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
fun InBookSearchDialog(
    query: String,
    hits: List<SearchHit>,
    onQueryChange: (String) -> Unit,
    onSelectHit: (SearchHit) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val shape = RoundedCornerShape(12.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(shape)
                .background(colors.surfaceElevated)
                .border(1.dp, colors.borderStrong, shape)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = colors.foregroundMuted,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search inside book…",
                            color = colors.foregroundSubtle,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.foreground),
                        cursorBrush = SolidColor(colors.foreground),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close",
                        tint = colors.foregroundMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            RebookDivider()

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
            ) {
                if (query.trim().length < 2) {
                    item {
                        Text(
                            text = "Type at least 2 characters",
                            color = colors.foregroundSubtle,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                } else if (hits.isEmpty()) {
                    item {
                        Text(
                            text = "No matches found",
                            color = colors.foregroundSubtle,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                } else {
                    items(hits) { hit ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectHit(hit)
                                    onDismiss()
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = "${hit.chapterTitle} · ¶${hit.paragraphIndex + 1}",
                                color = colors.foregroundSubtle,
                                style = MaterialTheme.typography.labelSmall
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = hit.snippet,
                                color = colors.foreground,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        RebookDivider()
                    }
                }
            }
        }
    }
}
