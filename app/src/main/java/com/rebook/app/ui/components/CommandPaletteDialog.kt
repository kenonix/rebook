package com.rebook.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Language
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rebook.app.domain.model.Book
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.theme.RebookTokens

/**
 * Minimal modern floating Command Palette (⌘K).
 * Instant jump to any book or workspace action.
 */
@Composable
fun CommandPaletteDialog(
    books: List<Book>,
    onDismiss: () -> Unit,
    onOpenBook: (Long) -> Unit,
    onImportFile: () -> Unit,
    onImportFolder: () -> Unit,
    onToggleTheme: () -> Unit,
    onToggleLanguage: () -> Unit = {}
) {
    var query by remember { mutableStateOf("") }
    val colors = RebookTokens.colors

    val matchedBooks = remember(books, query) {
        val q = query.trim()
        if (q.isEmpty()) books.take(6)
        else books.filter {
            it.title.contains(q, ignoreCase = true) ||
                it.author.contains(q, ignoreCase = true) ||
                it.collection.contains(q, ignoreCase = true)
        }
    }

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
            // Search bar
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
                            text = tr("책 검색 또는 명령 실행…", "Jump to book or run command…"),
                            color = colors.foregroundSubtle,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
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
                    .padding(vertical = 8.dp)
            ) {
                item {
                    RebookSectionHeader(
                        title = tr("빠른 작업", "Actions"),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
                item {
                    CommandRow(
                        icon = Icons.Outlined.FileOpen,
                        title = tr("EPUB / PDF / TXT / Markdown 파일 가져오기", "Import EPUB / PDF / TXT / Markdown"),
                        trailing = tr("파일", "FILE"),
                        onClick = {
                            onDismiss()
                            onImportFile()
                        }
                    )
                }
                item {
                    CommandRow(
                        icon = Icons.Outlined.FolderOpen,
                        title = tr("폴더 일괄 가져오기 (빠른 스캔)", "Bulk Index Folder (Fast Lazy Scan)"),
                        trailing = tr("폴더", "DIR"),
                        onClick = {
                            onDismiss()
                            onImportFolder()
                        }
                    )
                }
                item {
                    CommandRow(
                        icon = Icons.Outlined.Contrast,
                        title = tr("앱 테마 전환 (시스템 / 라이트 / 다크)", "Cycle App Theme (System / Light / Dark)"),
                        trailing = tr("테마", "Theme"),
                        onClick = {
                            onDismiss()
                            onToggleTheme()
                        }
                    )
                }
                item {
                    CommandRow(
                        icon = Icons.Outlined.Language,
                        title = tr("언어 전환 (한국어 / English)", "Switch Language (한국어 / English)"),
                        trailing = tr("KO/EN", "EN/KO"),
                        onClick = {
                            onDismiss()
                            onToggleLanguage()
                        }
                    )
                }

                item {
                    RebookSectionHeader(
                        title = tr("서재", "Library"),
                        trailing = tr("${matchedBooks.size}권 일치", "${matchedBooks.size} matches"),
                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 6.dp)
                    )
                }

                if (matchedBooks.isEmpty()) {
                    item {
                        Text(
                            text = tr("일치하는 책이 없습니다", "No matching books"),
                            color = colors.foregroundSubtle,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                } else {
                    items(matchedBooks, key = { it.id }) { book ->
                        CommandRow(
                            icon = Icons.Outlined.AutoStories,
                            title = book.title,
                            trailing = "${(book.progress * 100).toInt()}%",
                            onClick = {
                                onDismiss()
                                onOpenBook(book.id)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CommandRow(
    icon: ImageVector,
    title: String,
    trailing: String,
    onClick: () -> Unit
) {
    val colors = RebookTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.foregroundMuted,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = title,
                color = colors.foreground,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        RebookBadge(text = trailing)
    }
}
