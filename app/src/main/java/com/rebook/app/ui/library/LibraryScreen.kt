package com.rebook.app.ui.library

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rebook.app.domain.model.Book
import com.rebook.app.domain.model.FolderNode
import com.rebook.app.domain.model.LibraryFilter
import com.rebook.app.domain.model.LibraryLayout
import com.rebook.app.domain.model.LibrarySort
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.domain.model.ViewDensity
import com.rebook.app.ui.components.RebookBadge
import com.rebook.app.ui.components.RebookBookCover
import com.rebook.app.ui.components.RebookCard
import com.rebook.app.ui.components.RebookChip
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.components.RebookKbdHint
import com.rebook.app.ui.components.RebookProgressBar
import com.rebook.app.ui.components.RebookSectionHeader
import com.rebook.app.ui.components.formatFileSize
import com.rebook.app.ui.components.formatRelativeTime
import com.rebook.app.ui.i18n.LocalAppLanguage
import com.rebook.app.ui.i18n.localizedLabel
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.theme.RebookTokens

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onOpenBook: (Long) -> Unit,
    onImportClick: () -> Unit,
    onImportFolderClick: () -> Unit,
    onOpenCommandPalette: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val removeMissingOnRescan by viewModel.removeMissingOnRescan.collectAsStateWithLifecycle()
    val removedMissingBooks by viewModel.removedMissingBooks.collectAsStateWithLifecycle()
    val removedMissingHistory by viewModel.removedMissingHistory.collectAsStateWithLifecycle()
    val showRemovedMissingDialog by viewModel.showRemovedMissingDialog.collectAsStateWithLifecycle()
    val exportContext = LocalContext.current
    val saveRemovedMissingReportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { outUri ->
        val listToExport = removedMissingBooks.ifEmpty { removedMissingHistory }
        if (outUri != null && listToExport.isNotEmpty()) {
            runCatching {
                val report = com.rebook.app.data.repository.buildRemovedMissingReportText(listToExport)
                exportContext.contentResolver.openOutputStream(outUri, "wt")?.use { os ->
                    os.write(report.toByteArray(Charsets.UTF_8))
                }
                Toast.makeText(
                    exportContext,
                    "삭제된 책 목록을 저장했습니다 (${listToExport.size}권)",
                    Toast.LENGTH_SHORT
                ).show()
            }.onFailure { err ->
                Toast.makeText(exportContext, "목록 저장 실패: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val sftpConfig by viewModel.sftpConfigFlow.collectAsStateWithLifecycle()
    val sftpSyncStatus by viewModel.sftpSyncStatus.collectAsStateWithLifecycle()
    val sftpTestMessage by viewModel.sftpTestMessage.collectAsStateWithLifecycle()
    val isTestingSftp by viewModel.isTestingSftp.collectAsStateWithLifecycle()
    val integrityScanState by viewModel.integrityScanState.collectAsStateWithLifecycle()
    val colors = RebookTokens.colors
    val context = LocalContext.current
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var densityMenuExpanded by remember { mutableStateOf(false) }
    var scanMenuExpanded by remember { mutableStateOf(false) }
    var showSftpDialog by remember { mutableStateOf(false) }
    var showIntegrityDialog by remember { mutableStateOf(false) }
    var editingCollectionBook by remember { mutableStateOf<Book?>(null) }
    var selectedBookIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val isSelectionMode = selectedBookIds.isNotEmpty()
    var showMoveToLibraryDialog by remember { mutableStateOf(false) }
    var showDeleteSelectedDialog by remember { mutableStateOf(false) }
    var lastBackPressedAt by remember { mutableLongStateOf(0L) }
    var lastTapAt by remember { mutableLongStateOf(0L) }

    fun toggleBookSelection(bookId: Long) {
        selectedBookIds = if (bookId in selectedBookIds) {
            selectedBookIds - bookId
        } else {
            selectedBookIds + bookId
        }
    }

    fun debounced(action: () -> Unit) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTapAt >= 260L) {
            lastTapAt = now
            action()
        }
    }

    // Cancel selection mode first, then traverse up folders to Root; at Root require double-back to exit
    BackHandler(enabled = true) {
        if (isSelectionMode) {
            selectedBookIds = emptySet()
        } else if (state.isFolderTreeMode && state.currentFolderPath.isNotBlank()) {
            viewModel.navigateUpFolder()
        } else {
            val now = SystemClock.elapsedRealtime()
            if (now - lastBackPressedAt < 2_000L) {
                (context as? Activity)?.finish()
            } else {
                lastBackPressedAt = now
                Toast.makeText(context, "한 번 더 누르면 앱이 종료됩니다", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
    ) {
    Column(
        modifier = Modifier.fillMaxSize()
    ) {
        // Dense workspace header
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
                Text(
                    text = "Rebook",
                    color = colors.foreground,
                    style = MaterialTheme.typography.titleLarge
                )
                RebookBadge(text = "${state.allBooks.size}")
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(colors.surfaceMuted)
                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(7.dp))
                        .clickable(onClick = onOpenCommandPalette)
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = "Command palette",
                        tint = colors.foregroundMuted,
                        modifier = Modifier.size(14.dp)
                    )
                    RebookKbdHint(text = "⌘K")
                }

                // Size density dropdown (작게 / 중간 / 크게)
                Box {
                    RebookChip(
                        label = state.density.label,
                        onClick = { densityMenuExpanded = true }
                    )
                    DropdownMenu(
                        expanded = densityMenuExpanded,
                        onDismissRequest = { densityMenuExpanded = false }
                    ) {
                        ViewDensity.entries.forEach { d ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "${d.label} (${if (state.layout == LibraryLayout.GRID) "${d.gridColumns}열" else "밀도"})",
                                        fontWeight = if (d == state.density) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                },
                                onClick = {
                                    viewModel.setDensity(d)
                                    densityMenuExpanded = false
                                }
                            )
                        }
                    }
                }

                // List / Grid toggle
                IconButton(
                    onClick = viewModel::toggleLayout,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = if (state.layout == LibraryLayout.LIST) Icons.Outlined.GridView else Icons.Outlined.ViewAgenda,
                        contentDescription = "목록형/격자형 전환",
                        tint = colors.foregroundMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }

                // Designate / Change Main Library Folder (1:1 local & app folder mirror)
                IconButton(
                    onClick = onImportFolderClick,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = "메인 폴더 지정",
                        tint = if (state.mainLibraryTreeUri.isNotBlank()) colors.accentPrimary else colors.foregroundMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }

                // Library scan & maintenance overflow menu (기존 폴더 다시 스캔 / 표지 다시 스캔)
                Box {
                    IconButton(
                        onClick = { scanMenuExpanded = true },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "서재 스캔 메뉴",
                            tint = colors.foregroundMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = scanMenuExpanded,
                        onDismissRequest = { scanMenuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = {
                                val lbl = state.mainLibraryFolderLabel.ifBlank { null }
                                Text(
                                    text = if (lbl != null) {
                                        tr("메인 폴더 변경 ($lbl)", "Change Main Folder ($lbl)")
                                    } else {
                                        tr("메인 서재 폴더 지정", "Set Main Library Folder")
                                    },
                                    fontWeight = FontWeight.Medium
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                scanMenuExpanded = false
                                onImportFolderClick()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(tr("SFTP 서버 동기화", "SFTP Server Sync")) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.CloudSync,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                scanMenuExpanded = false
                                showSftpDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(tr("책 무결성 검사 / 복원", "Book Integrity Check / Repair")) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.FactCheck,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                scanMenuExpanded = false
                                showIntegrityDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(tr("기존 폴더 다시 스캔", "Rescan Loaded Folders")) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            enabled = !state.isImporting,
                            onClick = {
                                scanMenuExpanded = false
                                viewModel.rescanLoadedFolders()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = tr("재스캔 시 없는 파일 삭제", "Remove Missing on Rescan"),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            },
                            trailingIcon = {
                                Switch(
                                    checked = removeMissingOnRescan,
                                    onCheckedChange = { viewModel.toggleRemoveMissingOnRescan() }
                                )
                            },
                            onClick = { viewModel.toggleRemoveMissingOnRescan() }
                        )
                        DropdownMenuItem(
                            text = {
                                val countSuffix = if (removedMissingHistory.isNotEmpty()) " (${removedMissingHistory.size})" else ""
                                Text(
                                    text = tr("없는 파일 삭제 내역$countSuffix", "Removed Missing List$countSuffix"),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                scanMenuExpanded = false
                                viewModel.openRemovedMissingHistoryDialog()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(tr("책 표지 다시 스캔", "Rescan All Book Covers")) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.ImageSearch,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            enabled = !state.isImporting,
                            onClick = {
                                scanMenuExpanded = false
                                viewModel.rescanAllBookCovers()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                val nextLabel = if (LocalAppLanguage.current == com.rebook.app.domain.model.AppLanguage.KO) {
                                    "언어: 한국어 → English"
                                } else {
                                    "Language: English → 한국어"
                                }
                                Text(nextLabel)
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Language,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                scanMenuExpanded = false
                                viewModel.toggleAppLanguage()
                            }
                        )
                    }
                }

                // Single file import (compact '+' only on narrow mobile screens to prevent wrapping)
                val showImportLabel = LocalConfiguration.current.screenWidthDp >= 460
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(colors.accentPrimary)
                        .clickable(onClick = onImportClick)
                        .padding(horizontal = if (showImportLabel) 9.dp else 7.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = tr("책 추가", "Import book"),
                        tint = colors.onAccentPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    if (showImportLabel) {
                        Text(
                            text = tr("추가", "Import"),
                            color = colors.onAccentPrimary,
                            maxLines = 1,
                            softWrap = false,
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 11.sp)
                        )
                    }
                }
            }
        }

        RebookDivider()

        if (state.isImporting) {
            val fp = state.folderImportProgress
            if (fp != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceMuted)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (fp.isScanning) {
                                tr("폴더 스캔 중…", "Scanning folder…")
                            } else {
                                tr(
                                    "인덱싱 중 ${fp.processedCount} / ${fp.totalDiscovered} · 워커 ${fp.workers}개",
                                    "Indexing ${fp.processedCount} / ${fp.totalDiscovered} · ${fp.workers} workers"
                                )
                            },
                            color = colors.foreground,
                            style = MaterialTheme.typography.labelMedium
                        )
                        RebookBadge(text = "+${fp.newlyIndexedCount}")
                    }
                    if (fp.isScanning || fp.totalDiscovered == 0) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = colors.accentPrimary,
                            trackColor = colors.borderSubtle
                        )
                    } else {
                        RebookProgressBar(
                            progress = fp.processedCount.toFloat() / fp.totalDiscovered.coerceAtLeast(1),
                            height = 4.dp
                        )
                    }
                }
                RebookDivider()
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.accentPrimary,
                    trackColor = colors.surfaceMuted
                )
            }
        }

        state.statusMessage?.let { msg ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceMuted)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(text = msg, color = colors.foreground, style = MaterialTheme.typography.bodySmall)
                Text(
                    text = tr("닫기", "Dismiss"),
                    color = colors.foregroundMuted,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.clickable(onClick = viewModel::clearStatusMessage)
                )
            }
            RebookDivider()
        }

        // Filter & Sort toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RebookChip(
                    label = tr("폴더", "Folders"),
                    selected = state.isFolderTreeMode,
                    leadingIcon = Icons.Outlined.AccountTree,
                    onClick = viewModel::toggleFolderTreeMode
                )
                LibraryFilter.entries.forEach { filter ->
                    RebookChip(
                        label = filter.localizedLabel(),
                        selected = state.filter == filter,
                        onClick = { viewModel.setFilter(filter) }
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Box {
                RebookChip(
                    label = state.sort.localizedLabel(),
                    leadingIcon = Icons.Outlined.SwapVert,
                    onClick = { sortMenuExpanded = true }
                )
                DropdownMenu(
                    expanded = sortMenuExpanded,
                    onDismissRequest = { sortMenuExpanded = false }
                ) {
                    LibrarySort.entries.forEach { sort ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = sort.localizedLabel(),
                                    fontWeight = if (sort == state.sort) FontWeight.SemiBold else FontWeight.Normal
                                )
                            },
                            onClick = {
                                viewModel.setSort(sort)
                                sortMenuExpanded = false
                            }
                        )
                    }
                }
            }
        }

        // Main Content: supports LIST/GRID x SMALL/MEDIUM/LARGE for both Flat & Folder Tree modes!
        val foldersToShow = if (state.isFolderTreeMode) state.childFolders else emptyList()
        val booksToShow = if (state.isFolderTreeMode) state.booksInCurrentFolder else state.visibleBooks

        if (state.layout == LibraryLayout.LIST) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(
                    when (state.density) {
                        ViewDensity.SMALL -> 6.dp
                        ViewDensity.MEDIUM -> 10.dp
                        ViewDensity.LARGE -> 12.dp
                    }
                )
            ) {
                if (!state.isFolderTreeMode) {
                    state.continueReadingBook?.let { activeBook ->
                        item(key = "continue_card") {
                            ContinueReadingCard(book = activeBook, onResume = { onOpenBook(activeBook.id) })
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                    }
                } else {
                    item(key = "breadcrumbs") {
                        FolderBreadcrumbBar(
                            rootLabel = state.mainLibraryFolderLabel.ifBlank { "Root" },
                            hasMainFolder = state.mainLibraryTreeUri.isNotBlank(),
                            currentPath = state.currentFolderPath,
                            folderDirection = state.currentFolderDirection,
                            onNavigateToFolder = viewModel::navigateToFolder,
                            onCycleFolderDirection = viewModel::cycleCurrentFolderDirection,
                            onPickMainFolder = onImportFolderClick
                        )
                    }
                    if (state.currentFolderPath.isNotBlank()) {
                        item(key = "parent_up") {
                            ParentFolderRow(onClick = viewModel::navigateUpFolder)
                        }
                    }
                }

                if (foldersToShow.isNotEmpty()) {
                    item(key = "folders_header") {
                        RebookSectionHeader(title = tr("폴더", "Folders"), trailing = tr("${foldersToShow.size}개", "${foldersToShow.size} dirs"))
                    }
                    items(foldersToShow, key = { "folder_${it.fullPath}" }) { node ->
                        FolderListRow(
                            node = node,
                            density = state.density,
                            onClick = { debounced { viewModel.navigateToFolder(node.fullPath) } }
                        )
                    }
                }

                if (booksToShow.isNotEmpty() || foldersToShow.isEmpty()) {
                    item(key = "books_header") {
                        RebookSectionHeader(
                            title = if (state.isFolderTreeMode) tr("책", "Books") else state.filter.localizedLabel(),
                            trailing = tr("${booksToShow.size}권", "${booksToShow.size} items")
                        )
                    }
                }

                if (booksToShow.isEmpty() && foldersToShow.isEmpty()) {
                    item {
                        EmptyLibraryCard(
                            onImportClick = if (state.isFolderTreeMode) onImportFolderClick else onImportClick
                        )
                    }
                } else {
                    items(booksToShow, key = { it.id }) { book ->
                        BookListRow(
                            book = book,
                            density = state.density,
                            isSelected = book.id in selectedBookIds,
                            isSelectionMode = isSelectionMode,
                            onClick = {
                                if (isSelectionMode) {
                                    toggleBookSelection(book.id)
                                } else {
                                    debounced { onOpenBook(book.id) }
                                }
                            },
                            onLongClick = { toggleBookSelection(book.id) },
                            onToggleFavorite = { viewModel.toggleFavorite(book) },
                            onEditCollection = { editingCollectionBook = book },
                            onDelete = { viewModel.deleteBook(book.id) }
                        )
                    }
                }
            }
        } else {
            // GRID mode with dynamic column count (Small=4, Medium=3, Large=2)
            val spacing = when (state.density) {
                ViewDensity.SMALL -> 8.dp
                ViewDensity.MEDIUM -> 10.dp
                ViewDensity.LARGE -> 12.dp
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(state.density.gridColumns),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalArrangement = Arrangement.spacedBy(spacing)
            ) {
                if (!state.isFolderTreeMode) {
                    state.continueReadingBook?.let { activeBook ->
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            ContinueReadingCard(book = activeBook, onResume = { onOpenBook(activeBook.id) })
                        }
                    }
                } else {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        FolderBreadcrumbBar(
                            rootLabel = state.mainLibraryFolderLabel.ifBlank { "Root" },
                            hasMainFolder = state.mainLibraryTreeUri.isNotBlank(),
                            currentPath = state.currentFolderPath,
                            folderDirection = state.currentFolderDirection,
                            onNavigateToFolder = viewModel::navigateToFolder,
                            onCycleFolderDirection = viewModel::cycleCurrentFolderDirection,
                            onPickMainFolder = onImportFolderClick
                        )
                    }
                    if (state.currentFolderPath.isNotBlank()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            ParentFolderRow(onClick = viewModel::navigateUpFolder)
                        }
                    }
                }

                if (foldersToShow.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        RebookSectionHeader(title = "Folders", trailing = "${foldersToShow.size} dirs")
                    }
                    items(foldersToShow, key = { "folder_grid_${it.fullPath}" }) { node ->
                        FolderGridCard(
                            node = node,
                            density = state.density,
                            onClick = { debounced { viewModel.navigateToFolder(node.fullPath) } }
                        )
                    }
                }

                if (booksToShow.isNotEmpty() || foldersToShow.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        RebookSectionHeader(
                            title = if (state.isFolderTreeMode) "Books" else state.filter.label,
                            trailing = "${booksToShow.size} items",
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }

                if (booksToShow.isEmpty() && foldersToShow.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyLibraryCard(
                            onImportClick = if (state.isFolderTreeMode) onImportFolderClick else onImportClick
                        )
                    }
                } else {
                    items(booksToShow, key = { it.id }) { book ->
                        BookGridCard(
                            book = book,
                            density = state.density,
                            isSelected = book.id in selectedBookIds,
                            isSelectionMode = isSelectionMode,
                            onClick = {
                                if (isSelectionMode) {
                                    toggleBookSelection(book.id)
                                } else {
                                    debounced { onOpenBook(book.id) }
                                }
                            },
                            onLongClick = { toggleBookSelection(book.id) },
                            onToggleFavorite = { viewModel.toggleFavorite(book) }
                        )
                    }
                }
            }
        }
    }

        // Bottom Multi-Selection Action Bar (Move to Library / Delete from App Only)
        if (isSelectionMode) {
            val allVisibleIds = (if (state.isFolderTreeMode) state.booksInCurrentFolder else state.visibleBooks)
                .map { it.id }
                .toSet()
            val allSelected = allVisibleIds.isNotEmpty() && allVisibleIds.all { it in selectedBookIds }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.borderStrong)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = tr("${selectedBookIds.size}권 선택됨", "${selectedBookIds.size} selected"),
                        color = colors.foreground,
                        style = MaterialTheme.typography.titleSmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RebookChip(
                            label = if (allSelected) tr("전체 해제", "Deselect All") else tr("전체 선택", "Select All"),
                            onClick = {
                                selectedBookIds = if (allSelected) emptySet() else allVisibleIds
                            }
                        )
                        RebookChip(
                            label = tr("취소", "Cancel"),
                            leadingIcon = Icons.Outlined.Close,
                            onClick = { selectedBookIds = emptySet() }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.accentPrimary)
                            .clickable { showMoveToLibraryDialog = true }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DriveFileMove,
                            contentDescription = null,
                            tint = colors.onAccentPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = tr("라이브러리로 이동", "Move to Library"),
                            color = colors.onAccentPrimary,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surface)
                            .border(1.dp, colors.statusError, RoundedCornerShape(10.dp))
                            .clickable { showDeleteSelectedDialog = true }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = null,
                            tint = colors.statusError,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = tr("앱에서 삭제", "Remove from App"),
                            color = colors.statusError,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }

    if (showRemovedMissingDialog) {
        val displayRemovedList = removedMissingBooks.ifEmpty { removedMissingHistory }
        val dateFmt = remember { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US) }
        AlertDialog(
            onDismissRequest = viewModel::dismissRemovedMissingBooks,
            containerColor = colors.surface,
            title = {
                Text(
                    text = tr(
                        "없는 파일 삭제 내역 (${displayRemovedList.size}권)",
                        "Removed Missing Books (${displayRemovedList.size})"
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.foreground
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (displayRemovedList.isEmpty()) {
                        Text(
                            text = tr(
                                "기록된 삭제 내역이 없습니다. '재스캔 시 없는 파일 삭제'로 제거된 책이 있으면 이곳에 누적 저장되며 언제든 리스트로 내보낼 수 있습니다.",
                                "No removed missing books logged yet. Any books removed during rescan will be saved here for export."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.foregroundMuted
                        )
                    } else {
                        Text(
                            text = tr(
                                "기기에서 원본 파일을 찾을 수 없어 서재 목록에서 제거된 책들입니다. (실제 파일은 삭제하지 않으며, 텍스트 저장 또는 클립보드 복사가 가능합니다.)",
                                "Books removed from the library list because their source files were missing. Export to .txt or copy to clipboard."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.foregroundMuted
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            RebookChip(
                                label = tr("리스트 저장 (.txt)", "Save List (.txt)"),
                                selected = true,
                                onClick = {
                                    val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
                                        .format(java.util.Date())
                                    saveRemovedMissingReportLauncher.launch("rebook_removed_missing_$stamp.txt")
                                }
                            )
                            RebookChip(
                                label = tr("리스트 복사", "Copy List"),
                                onClick = {
                                    val report = com.rebook.app.data.repository.buildRemovedMissingReportText(displayRemovedList)
                                    val cm = exportContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Rebook removed missing books", report))
                                    Toast.makeText(
                                        exportContext,
                                        "삭제된 책 리스트를 복사했습니다 (${displayRemovedList.size}권)",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            )
                        }
                        RebookDivider()
                        displayRemovedList.forEachIndexed { idx, item ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "${idx + 1}. [${item.format.uppercase(java.util.Locale.US)}] ${item.title}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.foreground,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (item.fileName.isNotBlank()) {
                                    Text(
                                        text = tr("파일: ${item.fileName}", "File: ${item.fileName}"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.foregroundMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                val timeSuffix = if (item.removedAt > 0L) " · ${dateFmt.format(java.util.Date(item.removedAt))}" else ""
                                Text(
                                    text = tr(
                                        "폴더: ${item.folderPath.ifBlank { "루트" }}$timeSuffix",
                                        "Folder: ${item.folderPath.ifBlank { "Root" }}$timeSuffix"
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.foregroundSubtle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (displayRemovedList.isNotEmpty()) {
                        TextButton(onClick = viewModel::clearRemovedMissingHistory) {
                            Text(tr("내역 비우기", "Clear"), color = MaterialTheme.colorScheme.error)
                        }
                    }
                    TextButton(onClick = viewModel::dismissRemovedMissingBooks) {
                        Text(tr("닫기", "Close"), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        )
    }

    if (showSftpDialog) {
        SftpSyncDialog(
            initialConfig = sftpConfig,
            syncStatus = sftpSyncStatus,
            testMessage = sftpTestMessage,
            isTesting = isTestingSftp,
            onDismiss = { showSftpDialog = false },
            onSaveConfig = viewModel::saveSftpConfig,
            onTestConnection = viewModel::testSftpConnection,
            onSyncNow = viewModel::syncSftpNow,
            onRepairRemoteBooks = viewModel::repairSftpCorruptedBooks
        )
    }

    if (showIntegrityDialog) {
        BookIntegrityDialog(
            state = integrityScanState,
            onDismiss = { showIntegrityDialog = false },
            onStartScan = viewModel::startIntegrityScan,
            onRepairIssues = viewModel::repairIntegrityIssues
        )
    }

    if (showMoveToLibraryDialog && selectedBookIds.isNotEmpty()) {
        MoveToLibraryDialog(
            selectedCount = selectedBookIds.size,
            availableFolders = state.availableLibraryFolders,
            onMove = { targetPath ->
                viewModel.moveBooksToFolder(selectedBookIds, targetPath)
                selectedBookIds = emptySet()
                showMoveToLibraryDialog = false
            },
            onDismiss = { showMoveToLibraryDialog = false }
        )
    }

    if (showDeleteSelectedDialog && selectedBookIds.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showDeleteSelectedDialog = false },
            title = { Text(tr("앱에서만 삭제", "Remove from App Only")) },
            text = {
                Text(
                    tr(
                        "선택한 ${selectedBookIds.size}권을 앱 목록에서 삭제합니다.\n기기에 저장된 원본 파일은 삭제되지 않고 그대로 유지됩니다.",
                        "Remove ${selectedBookIds.size} selected item(s) from the app library?\nOriginal files on your device storage will NOT be deleted."
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteBooksFromAppOnly(selectedBookIds)
                        selectedBookIds = emptySet()
                        showDeleteSelectedDialog = false
                    }
                ) {
                    Text(tr("앱에서 삭제", "Remove"), color = colors.statusError)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteSelectedDialog = false }) {
                    Text(tr("취소", "Cancel"))
                }
            }
        )
    }

    editingCollectionBook?.let { book ->
        CollectionEditDialog(
            currentCollection = book.collection,
            onDismiss = { editingCollectionBook = null },
            onSave = { newCollection ->
                viewModel.updateCollection(book.id, newCollection)
                editingCollectionBook = null
            }
        )
    }
}

@Composable
private fun FolderBreadcrumbBar(
    rootLabel: String,
    hasMainFolder: Boolean,
    currentPath: String,
    folderDirection: PageTurnDirection?,
    onNavigateToFolder: (String) -> Unit,
    onCycleFolderDirection: () -> Unit,
    onPickMainFolder: () -> Unit
) {
    val colors = RebookTokens.colors
    val segments = remember(currentPath) {
        if (currentPath.isBlank()) emptyList() else currentPath.split('/')
    }
    RebookCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Folder,
                    contentDescription = null,
                    tint = if (hasMainFolder) colors.accentPrimary else colors.foregroundSubtle,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = rootLabel,
                    color = if (segments.isEmpty()) colors.foreground else colors.foregroundMuted,
                    fontWeight = if (segments.isEmpty()) FontWeight.SemiBold else FontWeight.Normal,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.clickable { onNavigateToFolder("") }
                )
                if (!hasMainFolder && segments.isEmpty()) {
                    Text(
                        text = tr("· 메인 폴더 지정", "· Set Main Folder"),
                        color = colors.accentPrimary,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .clickable(onClick = onPickMainFolder)
                    )
                }
                segments.forEachIndexed { idx, segment ->
                    Icon(
                        imageVector = Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = colors.foregroundSubtle,
                        modifier = Modifier.size(14.dp)
                    )
                    val targetPath = segments.take(idx + 1).joinToString("/")
                    val isLast = idx == segments.lastIndex
                    Text(
                        text = segment,
                        color = if (isLast) colors.foreground else colors.foregroundMuted,
                        fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.clickable { onNavigateToFolder(targetPath) }
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            RebookBadge(
                text = when (folderDirection) {
                    null -> "넘김: 기본"
                    PageTurnDirection.LTR -> "우넘김 →"
                    PageTurnDirection.RTL -> "← 좌넘김"
                },
                textColor = if (folderDirection != null) colors.foreground else colors.foregroundSubtle,
                modifier = Modifier.clickable(onClick = onCycleFolderDirection)
            )
        }
    }
}

@Composable
private fun ParentFolderRow(onClick: () -> Unit) {
    val colors = RebookTokens.colors
    RebookCard(onClick = onClick) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.FolderOpen,
                contentDescription = "Up",
                tint = colors.foregroundMuted,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = ".. (상위 폴더)",
                color = colors.foregroundMuted,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

@Composable
private fun FolderListRow(
    node: FolderNode,
    density: ViewDensity,
    onClick: () -> Unit
) {
    val colors = RebookTokens.colors
    val padding = when (density) {
        ViewDensity.SMALL -> 8.dp
        ViewDensity.MEDIUM -> 12.dp
        ViewDensity.LARGE -> 14.dp
    }
    val thumbSize = when (density) {
        ViewDensity.SMALL -> 30.dp
        ViewDensity.MEDIUM -> 40.dp
        ViewDensity.LARGE -> 54.dp
    }

    RebookCard(onClick = onClick) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(padding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (node.previewCoverPath != null) {
                RebookBookCover(
                    title = node.name,
                    formatLabel = "DIR",
                    accentHex = 0xFF18181B,
                    coverPath = node.previewCoverPath,
                    modifier = Modifier.size(width = thumbSize, height = thumbSize * 1.25f)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(thumbSize)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.surfaceMuted)
                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Folder,
                        contentDescription = null,
                        tint = colors.foreground,
                        modifier = Modifier.size(thumbSize * 0.52f)
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = node.name,
                    color = colors.foreground,
                    style = when (density) {
                        ViewDensity.SMALL -> MaterialTheme.typography.titleSmall
                        ViewDensity.MEDIUM -> MaterialTheme.typography.titleMedium
                        ViewDensity.LARGE -> MaterialTheme.typography.titleLarge
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(if (density == ViewDensity.SMALL) 3.dp else 5.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RebookProgressBar(progress = node.averageProgress, modifier = Modifier.weight(1f))
                    Text(
                        text = "${node.totalBooks} books",
                        color = colors.foregroundSubtle,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = colors.foregroundSubtle,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun FolderGridCard(
    node: FolderNode,
    density: ViewDensity,
    onClick: () -> Unit
) {
    val colors = RebookTokens.colors
    val pad = when (density) {
        ViewDensity.SMALL -> 7.dp
        ViewDensity.MEDIUM -> 9.dp
        ViewDensity.LARGE -> 12.dp
    }
    RebookCard(onClick = onClick) {
        Column(modifier = Modifier.padding(pad)) {
            if (node.previewCoverPath != null) {
                RebookBookCover(
                    title = node.name,
                    formatLabel = "${node.totalBooks}",
                    accentHex = 0xFF18181B,
                    coverPath = node.previewCoverPath,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.82f)
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.82f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.surfaceMuted)
                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Folder,
                        contentDescription = null,
                        tint = colors.foreground,
                        modifier = Modifier.size(
                            when (density) {
                                ViewDensity.SMALL -> 24.dp
                                ViewDensity.MEDIUM -> 30.dp
                                ViewDensity.LARGE -> 38.dp
                            }
                        )
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = node.name,
                color = colors.foreground,
                style = if (density == ViewDensity.SMALL) MaterialTheme.typography.labelLarge.copy(fontSize = 11.sp) else MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${node.totalBooks}권",
                color = colors.foregroundSubtle,
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
private fun ContinueReadingCard(
    book: Book,
    onResume: () -> Unit
) {
    val colors = RebookTokens.colors
    RebookCard(onClick = onResume, borderColor = colors.borderStrong) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                RebookBadge(
                    text = "ACTIVE SESSION",
                    textColor = colors.statusSuccess,
                    backgroundColor = colors.statusSuccessBg,
                    borderColor = colors.borderSubtle
                )
                Text(
                    text = formatRelativeTime(book.lastReadAt),
                    color = colors.foregroundSubtle,
                    style = MaterialTheme.typography.labelMedium
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RebookBookCover(
                    title = book.title,
                    formatLabel = book.format.label,
                    accentHex = book.accentHex,
                    coverPath = book.coverPath,
                    modifier = Modifier.size(width = 48.dp, height = 64.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = book.title,
                        color = colors.foreground,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${book.author} · ${book.currentChapterIndex + 1}/${book.totalChapters}",
                        color = colors.foregroundMuted,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    RebookProgressBar(progress = book.progress)
                    Spacer(modifier = Modifier.height(5.dp))
                    Text(
                        text = "${(book.progress * 100).toInt()}% · ${book.estimatedMinutesLeft}m left",
                        color = colors.foregroundSubtle,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.accentPrimary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PlayArrow,
                        contentDescription = "Resume",
                        tint = colors.onAccentPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookListRow(
    book: Book,
    density: ViewDensity,
    isSelected: Boolean = false,
    isSelectionMode: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onToggleFavorite: () -> Unit,
    onEditCollection: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = RebookTokens.colors
    var menuExpanded by remember { mutableStateOf(false) }

    val pad = when (density) {
        ViewDensity.SMALL -> 8.dp
        ViewDensity.MEDIUM -> 12.dp
        ViewDensity.LARGE -> 14.dp
    }
    val coverWidth = when (density) {
        ViewDensity.SMALL -> 32.dp
        ViewDensity.MEDIUM -> 44.dp
        ViewDensity.LARGE -> 62.dp
    }
    val coverHeight = when (density) {
        ViewDensity.SMALL -> 44.dp
        ViewDensity.MEDIUM -> 58.dp
        ViewDensity.LARGE -> 84.dp
    }

    RebookCard(
        borderColor = if (isSelected) colors.accentPrimary else colors.borderSubtle,
        modifier = Modifier.combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(pad),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSelectionMode) {
                Icon(
                    imageVector = if (isSelected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (isSelected) colors.accentPrimary else colors.foregroundSubtle,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            RebookBookCover(
                title = book.title,
                formatLabel = book.format.label,
                accentHex = book.accentHex,
                coverPath = book.coverPath,
                modifier = Modifier.size(width = coverWidth, height = coverHeight)
            )
            Spacer(modifier = Modifier.width(if (density == ViewDensity.SMALL) 10.dp else 12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = book.title,
                        color = colors.foreground,
                        style = when (density) {
                            ViewDensity.SMALL -> MaterialTheme.typography.titleSmall
                            ViewDensity.MEDIUM -> MaterialTheme.typography.titleMedium
                            ViewDensity.LARGE -> MaterialTheme.typography.titleLarge
                        },
                        maxLines = if (density == ViewDensity.LARGE) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (book.isCompleted) {
                        RebookBadge(
                            text = "DONE",
                            textColor = colors.statusSuccess,
                            backgroundColor = colors.statusSuccessBg
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${book.author} · ${book.collection}",
                    color = colors.foregroundMuted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (density != ViewDensity.SMALL) {
                    Spacer(modifier = Modifier.height(7.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RebookProgressBar(progress = book.progress, modifier = Modifier.weight(1f))
                        Text(
                            text = "${(book.progress * 100).toInt()}% · ${formatFileSize(book.fileSizeBytes)}",
                            color = colors.foregroundSubtle,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }

            IconButton(onClick = onToggleFavorite, modifier = Modifier.size(28.dp)) {
                Icon(
                    imageVector = if (book.isFavorite) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                    contentDescription = "Favorite",
                    tint = if (book.isFavorite) colors.statusWarning else colors.foregroundSubtle,
                    modifier = Modifier.size(16.dp)
                )
            }

            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.MoreHoriz,
                        contentDescription = "More",
                        tint = colors.foregroundMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("Move collection") },
                        leadingIcon = { Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        onClick = {
                            menuExpanded = false
                            onEditCollection()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", color = colors.statusError) },
                        leadingIcon = {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = colors.statusError, modifier = Modifier.size(16.dp))
                        },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookGridCard(
    book: Book,
    density: ViewDensity,
    isSelected: Boolean = false,
    isSelectionMode: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onToggleFavorite: () -> Unit
) {
    val colors = RebookTokens.colors
    val pad = when (density) {
        ViewDensity.SMALL -> 6.dp
        ViewDensity.MEDIUM -> 9.dp
        ViewDensity.LARGE -> 12.dp
    }

    RebookCard(
        borderColor = if (isSelected) colors.accentPrimary else colors.borderSubtle,
        modifier = Modifier.combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick
        )
    ) {
        Column(modifier = Modifier.padding(pad)) {
            Box(modifier = Modifier.fillMaxWidth()) {
                RebookBookCover(
                    title = book.title,
                    formatLabel = book.format.label,
                    accentHex = book.accentHex,
                    coverPath = book.coverPath,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.72f)
                )
                if (isSelectionMode) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(4.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceElevated.copy(alpha = 0.92f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isSelected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                            contentDescription = null,
                            tint = if (isSelected) colors.accentPrimary else colors.foregroundMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                if (density != ViewDensity.SMALL && !isSelectionMode) {
                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(26.dp)
                    ) {
                        Icon(
                            imageVector = if (book.isFavorite) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                            contentDescription = "Favorite",
                            tint = if (book.isFavorite) colors.statusWarning else colors.foregroundSubtle,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = book.title,
                color = colors.foreground,
                style = when (density) {
                    ViewDensity.SMALL -> MaterialTheme.typography.labelLarge.copy(fontSize = 11.sp)
                    ViewDensity.MEDIUM -> MaterialTheme.typography.titleSmall
                    ViewDensity.LARGE -> MaterialTheme.typography.titleMedium
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (density != ViewDensity.SMALL) {
                Text(
                    text = book.author,
                    color = colors.foregroundMuted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(5.dp))
            RebookProgressBar(progress = book.progress)
            if (density == ViewDensity.LARGE) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${(book.progress * 100).toInt()}%",
                        color = colors.foregroundSubtle,
                        style = MaterialTheme.typography.labelSmall
                    )
                    Text(
                        text = book.collection,
                        color = colors.foregroundSubtle,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyLibraryCard(onImportClick: () -> Unit) {
    val colors = RebookTokens.colors
    RebookCard(onClick = onImportClick) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "No matching books",
                color = colors.foreground,
                style = MaterialTheme.typography.titleMedium
            )
            RebookChip(
                label = "Import EPUB / PDF / TXT / MD",
                selected = true,
                onClick = onImportClick
            )
        }
    }
}

@Composable
private fun CollectionEditDialog(
    currentCollection: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var value by remember { mutableStateOf(currentCollection) }
    val presets = listOf("Inbox", "Design", "Essays", "Literature", "Tech", "Study")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Collection", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    placeholder = { Text("Collection name") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { preset ->
                        RebookChip(
                            label = preset,
                            selected = value.equals(preset, ignoreCase = true),
                            onClick = { value = preset }
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(value) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun MoveToLibraryDialog(
    selectedCount: Int,
    availableFolders: List<String>,
    onMove: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors
    var customFolder by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(tr("라이브러리로 이동 (${selectedCount}권)", "Move to Library ($selectedCount)"))
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = tr("이동할 위치를 선택하거나 새 폴더 이름을 입력하세요.", "Choose a destination folder or enter a new folder name."),
                    color = colors.foregroundMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                RebookCard(
                    onClick = { onMove("") },
                    borderColor = colors.accentPrimary
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FolderOpen,
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = tr("내 서재 (라이브러리 최상위)", "My Library (Root)"),
                            color = colors.foreground,
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                }
                if (availableFolders.isNotEmpty()) {
                    Text(
                        text = tr("기존 라이브러리 폴더", "Existing Folders"),
                        color = colors.foregroundSubtle,
                        style = MaterialTheme.typography.labelMedium
                    )
                    availableFolders.forEach { folder ->
                        RebookCard(onClick = { onMove(folder) }) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Folder,
                                    contentDescription = null,
                                    tint = colors.foregroundMuted,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = folder,
                                    color = colors.foreground,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = customFolder,
                    onValueChange = { customFolder = it },
                    label = { Text(tr("새 폴더 이름 (선택)", "New folder name (optional)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            if (customFolder.isNotBlank()) {
                TextButton(onClick = { onMove(customFolder.trim()) }) {
                    Text(tr("새 폴더로 이동", "Move to New Folder"))
                }
            } else {
                TextButton(onClick = { onMove("") }) {
                    Text(tr("내 서재로 이동", "Move to Library"))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("취소", "Cancel"))
            }
        }
    )
}
