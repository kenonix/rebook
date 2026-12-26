package com.rebook.app.ui.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.rebook.app.data.preferences.ReaderPreferencesRepository
import com.rebook.app.data.repository.FolderImportProgress
import com.rebook.app.data.repository.LibraryRepository
import com.rebook.app.data.repository.RemovedMissingBookEntry
import com.rebook.app.data.sync.BookIntegrityChecker
import com.rebook.app.data.sync.IntegrityScanState
import com.rebook.app.data.sync.SftpConfig
import com.rebook.app.data.sync.SftpConfigRepository
import com.rebook.app.data.sync.SftpSyncManager
import com.rebook.app.data.sync.SftpSyncStatus
import com.rebook.app.domain.model.AppLanguage
import com.rebook.app.domain.model.AppThemeMode
import com.rebook.app.domain.model.Book
import com.rebook.app.domain.model.FolderNode
import com.rebook.app.domain.model.LibraryFilter
import com.rebook.app.domain.model.LibraryLayout
import com.rebook.app.domain.model.LibrarySort
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.domain.model.ViewDensity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LibraryUiState(
    val allBooks: List<Book> = emptyList(),
    val visibleBooks: List<Book> = emptyList(),
    val continueReadingBook: Book? = null,
    val filter: LibraryFilter = LibraryFilter.ALL,
    val sort: LibrarySort = LibrarySort.RECENT,
    val layout: LibraryLayout = LibraryLayout.LIST,
    val density: ViewDensity = ViewDensity.MEDIUM,
    val isFolderTreeMode: Boolean = false,
    val currentFolderPath: String = "",
    val currentFolderDirection: PageTurnDirection? = null,
    val childFolders: List<FolderNode> = emptyList(),
    val availableLibraryFolders: List<String> = emptyList(),
    val booksInCurrentFolder: List<Book> = emptyList(),
    val searchQuery: String = "",
    val isImporting: Boolean = false,
    val folderImportProgress: FolderImportProgress? = null,
    val statusMessage: String? = null,
    val mainLibraryTreeUri: String = "",
    val mainLibraryFolderLabel: String = ""
)

class LibraryViewModel(
    private val repository: LibraryRepository,
    private val preferences: ReaderPreferencesRepository,
    private val sftpConfigRepository: SftpConfigRepository,
    private val sftpSyncManager: SftpSyncManager,
    private val bookIntegrityChecker: BookIntegrityChecker
) : ViewModel() {

    val sftpConfigFlow: StateFlow<SftpConfig> = sftpConfigRepository.configFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SftpConfig()
    )
    val sftpSyncStatus: StateFlow<SftpSyncStatus> = sftpSyncManager.status
    val integrityScanState: StateFlow<IntegrityScanState> = bookIntegrityChecker.state
    private val _sftpTestMessage = MutableStateFlow<String?>(null)
    val sftpTestMessage: StateFlow<String?> = _sftpTestMessage
    private val _isTestingSftp = MutableStateFlow(false)
    val isTestingSftp: StateFlow<Boolean> = _isTestingSftp

    private val filterFlow = MutableStateFlow(LibraryFilter.ALL)
    private val sortFlow = MutableStateFlow(LibrarySort.RECENT)
    private val layoutFlow = MutableStateFlow(LibraryLayout.LIST)
    private val densityFlow = MutableStateFlow(ViewDensity.MEDIUM)
    private val isFolderTreeModeFlow = MutableStateFlow(true)
    private val _removeMissingOnRescan = MutableStateFlow(false)
    val removeMissingOnRescan: StateFlow<Boolean> = _removeMissingOnRescan
    private val _removedMissingBooks = MutableStateFlow<List<RemovedMissingBookEntry>>(emptyList())
    val removedMissingBooks: StateFlow<List<RemovedMissingBookEntry>> = _removedMissingBooks
    private val _removedMissingHistory = MutableStateFlow<List<RemovedMissingBookEntry>>(emptyList())
    val removedMissingHistory: StateFlow<List<RemovedMissingBookEntry>> = _removedMissingHistory
    private val _showRemovedMissingDialog = MutableStateFlow(false)
    val showRemovedMissingDialog: StateFlow<Boolean> = _showRemovedMissingDialog

    fun openRemovedMissingHistoryDialog() {
        viewModelScope.launch {
            val history = repository.loadRemovedMissingHistory()
            _removedMissingHistory.value = history
            _removedMissingBooks.value = history
            _showRemovedMissingDialog.value = true
        }
    }

    fun dismissRemovedMissingBooks() {
        _showRemovedMissingDialog.value = false
    }

    fun clearRemovedMissingHistory() {
        viewModelScope.launch {
            repository.clearRemovedMissingHistory()
            _removedMissingHistory.value = emptyList()
            _removedMissingBooks.value = emptyList()
            _showRemovedMissingDialog.value = false
            statusMessageFlow.value = "없는 파일 삭제 내역을 비웠습니다"
        }
    }
    private val currentFolderPathFlow = MutableStateFlow("")
    private val searchQueryFlow = MutableStateFlow("")
    private val isImportingFlow = MutableStateFlow(false)
    private val folderImportFlow = MutableStateFlow<FolderImportProgress?>(null)
    private val statusMessageFlow = MutableStateFlow<String?>(null)
    private val mainFolderFlow = MutableStateFlow("" to "")
    private val physicalSubfoldersFlow = MutableStateFlow<List<String>>(emptyList())

    init {
        viewModelScope.launch {
            repository.ensureSeeded()
            _removedMissingHistory.value = repository.loadRemovedMissingHistory()
            val sftpCfg = sftpConfigRepository.getConfig()
            val (savedMainUri, savedMainLabel) = preferences.getMainLibraryFolder()
            val effectiveMainUri = savedMainUri.ifBlank { sftpCfg.localTreeUri }
            val effectiveMainLabel = savedMainLabel.ifBlank { sftpCfg.localFolderLabel }
            if (effectiveMainUri.isNotBlank()) {
                if (savedMainUri.isBlank()) {
                    preferences.setMainLibraryFolder(effectiveMainUri, effectiveMainLabel)
                }
                if (sftpCfg.localTreeUri.isBlank()) {
                    sftpConfigRepository.saveConfig(
                        sftpCfg.copy(localTreeUri = effectiveMainUri, localFolderLabel = effectiveMainLabel)
                    )
                }
                runCatching {
                    repository.normalizeAllBookFolderPathsToMainRoot(Uri.parse(effectiveMainUri), effectiveMainLabel)
                }
            }
            if (sftpCfg.autoSyncOnStart && sftpCfg.isConfigured) {
                val syncedCfg = if (sftpCfg.localTreeUri.isBlank() && effectiveMainUri.isNotBlank()) {
                    sftpCfg.copy(localTreeUri = effectiveMainUri, localFolderLabel = effectiveMainLabel)
                } else sftpCfg
                sftpSyncManager.syncNow(syncedCfg).onSuccess { summary ->
                    statusMessageFlow.value = "SFTP 자동 동기화: ${summary.toKoreanSummary()}"
                }
            } else if (sftpCfg.isConfigured && sftpCfg.syncProgressAndNotes) {
                // Lightweight background pull of latest reading time & daily goal on startup
                sftpSyncManager.scheduleAutoActivitySync(immediate = true)
            }
        }
        viewModelScope.launch {
            preferences.settingsFlow.collect { s ->
                layoutFlow.value = s.libraryLayout
                densityFlow.value = s.libraryDensity
                sortFlow.value = s.librarySort
                isFolderTreeModeFlow.value = s.libraryFolderTreeMode
                _removeMissingOnRescan.value = s.removeMissingOnRescan
                mainFolderFlow.value = s.mainLibraryTreeUri to s.mainLibraryFolderLabel
            }
        }
        viewModelScope.launch {
            combine(mainFolderFlow, currentFolderPathFlow) { mainFolder, curPath ->
                mainFolder.first to curPath
            }.collect { (mainTreeUri, curPath) ->
                physicalSubfoldersFlow.value = if (mainTreeUri.isNotBlank()) {
                    repository.listPhysicalSubfolders(mainTreeUri, curPath)
                } else {
                    emptyList()
                }
            }
        }
    }

    private data class ViewOptions(
        val filter: LibraryFilter,
        val sort: LibrarySort,
        val layout: LibraryLayout,
        val density: ViewDensity,
        val isFolderTreeMode: Boolean
    )

    private data class ImportExtra(
        val currentFolderPath: String,
        val query: String,
        val isImporting: Boolean,
        val folderProgress: FolderImportProgress?,
        val statusMessage: String?
    )

    val uiState: StateFlow<LibraryUiState> = combine(
        combine(repository.booksFlow, repository.folderSettingsFlow) { b, fs -> b to fs },
        combine(filterFlow, sortFlow, layoutFlow, densityFlow, isFolderTreeModeFlow) { f, s, l, d, fm ->
            ViewOptions(f, s, l, d, fm)
        },
        combine(
            currentFolderPathFlow,
            searchQueryFlow,
            isImportingFlow,
            folderImportFlow,
            statusMessageFlow
        ) { path, q, imp, fp, msg ->
            ImportExtra(path, q, imp, fp, msg)
        },
        combine(mainFolderFlow, physicalSubfoldersFlow) { mf, phys -> mf to phys }
    ) { booksAndFolders, opts, extra, mainAndPhysical ->
        val (books, folderSettings) = booksAndFolders
        val (mainFolder, physicalSubfolders) = mainAndPhysical
        val (mainTreeUri, mainFolderLabel) = mainFolder
        val continueBook = books
            .filter { it.lastReadAt > 0L && !it.isCompleted }
            .maxByOrNull { it.lastReadAt }
            ?: books.firstOrNull { it.lastReadAt > 0L }

        val filtered = books.filter { book ->
            val matchesFilter = when (opts.filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.READING -> book.progress > 0f && !book.isCompleted
                LibraryFilter.UNREAD -> book.progress == 0f && !book.isCompleted
                LibraryFilter.COMPLETED -> book.isCompleted
                LibraryFilter.FAVORITES -> book.isFavorite
            }
            val matchesQuery = extra.query.isBlank() ||
                book.title.contains(extra.query, ignoreCase = true) ||
                book.author.contains(extra.query, ignoreCase = true) ||
                book.collection.contains(extra.query, ignoreCase = true)
            matchesFilter && matchesQuery
        }

        val sorted = when (opts.sort) {
            LibrarySort.RECENT -> filtered.sortedWith(
                compareByDescending<Book> { it.lastReadAt }.thenByDescending { it.addedAt }
            )
            LibrarySort.TITLE -> filtered.sortedBy { it.title.lowercase() }
            LibrarySort.AUTHOR -> filtered.sortedBy { it.author.lowercase() }
            LibrarySort.PROGRESS -> filtered.sortedByDescending { it.progress }
            LibrarySort.ADDED -> filtered.sortedByDescending { it.addedAt }
        }

        val (childFolders, directBooks) = buildFolderLevel(sorted, extra.currentFolderPath, physicalSubfolders)
        val availableFolders = books
            .map { b ->
                b.folderPath.trim('/').ifBlank {
                    val col = b.collection.trim('/')
                    if (col.equals("Library", ignoreCase = true)) "" else col
                }
            }
            .filter { it.isNotBlank() && !it.equals("Inbox", ignoreCase = true) }
            .distinct()
            .sortedBy { it.lowercase() }

        LibraryUiState(
            allBooks = books,
            visibleBooks = sorted,
            continueReadingBook = continueBook,
            filter = opts.filter,
            sort = opts.sort,
            layout = opts.layout,
            density = opts.density,
            isFolderTreeMode = opts.isFolderTreeMode,
            currentFolderPath = extra.currentFolderPath,
            currentFolderDirection = folderSettings[extra.currentFolderPath.trim('/')],
            childFolders = childFolders,
            availableLibraryFolders = availableFolders,
            booksInCurrentFolder = directBooks,
            searchQuery = extra.query,
            isImporting = extra.isImporting,
            folderImportProgress = extra.folderProgress,
            statusMessage = extra.statusMessage,
            mainLibraryTreeUri = mainTreeUri,
            mainLibraryFolderLabel = mainFolderLabel
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = LibraryUiState()
    )

    fun setFilter(filter: LibraryFilter) {
        filterFlow.value = filter
    }

    fun setSort(sort: LibrarySort) {
        sortFlow.value = sort
        viewModelScope.launch {
            preferences.updateSettings { it.copy(librarySort = sort) }
        }
    }

    fun toggleLayout() {
        val next = if (layoutFlow.value == LibraryLayout.LIST) LibraryLayout.GRID else LibraryLayout.LIST
        layoutFlow.value = next
        viewModelScope.launch {
            preferences.updateSettings { it.copy(libraryLayout = next) }
        }
    }

    fun setDensity(density: ViewDensity) {
        densityFlow.value = density
        viewModelScope.launch {
            preferences.updateSettings { it.copy(libraryDensity = density) }
        }
    }

    fun cycleDensity() {
        val next = when (densityFlow.value) {
            ViewDensity.SMALL -> ViewDensity.MEDIUM
            ViewDensity.MEDIUM -> ViewDensity.LARGE
            ViewDensity.LARGE -> ViewDensity.SMALL
        }
        setDensity(next)
    }

    fun toggleFolderTreeMode() {
        val next = !isFolderTreeModeFlow.value
        isFolderTreeModeFlow.value = next
        viewModelScope.launch {
            preferences.updateSettings { it.copy(libraryFolderTreeMode = next) }
        }
    }

    private fun refreshPhysicalSubfolders() {
        val mainTreeUri = mainFolderFlow.value.first
        val curPath = currentFolderPathFlow.value
        viewModelScope.launch {
            physicalSubfoldersFlow.value = if (mainTreeUri.isNotBlank()) {
                repository.listPhysicalSubfolders(mainTreeUri, curPath)
            } else {
                emptyList()
            }
        }
    }

    fun navigateToFolder(path: String) {
        currentFolderPathFlow.value = path.trim('/')
    }

    fun navigateUpFolder() {
        val current = currentFolderPathFlow.value
        if (current.isEmpty()) return
        currentFolderPathFlow.value = if ('/' in current) current.substringBeforeLast('/') else ""
    }

    fun cycleCurrentFolderDirection() {
        val path = currentFolderPathFlow.value.trim('/')
        val current = uiState.value.currentFolderDirection
        val next = when (current) {
            null -> PageTurnDirection.LTR
            PageTurnDirection.LTR -> PageTurnDirection.RTL
            PageTurnDirection.RTL -> null
        }
        viewModelScope.launch {
            repository.setFolderPageTurnDirection(path, next)
        }
    }

    private fun buildFolderLevel(
        books: List<Book>,
        currentPath: String,
        physicalSubfolders: List<String> = emptyList()
    ): Pair<List<FolderNode>, List<Book>> {
        val normalizedCurrent = currentPath.trim('/')
        val prefix = if (normalizedCurrent.isEmpty()) "" else "$normalizedCurrent/"
        val folderGroups = mutableMapOf<String, MutableList<Book>>()
        val directBooks = mutableListOf<Book>()

        for (book in books) {
            // For real files, trust folderPath directly ("" = Main Folder root) so moved root books
            // never get trapped in phantom collection folders like "Inbox"/"Imported"/old root name
            val bookPath = if (!book.sourceUri.isNullOrBlank()) {
                book.folderPath.trim('/')
            } else {
                book.folderPath.trim('/').ifBlank {
                    val col = book.collection.trim('/')
                    if (col.equals("Library", ignoreCase = true)) "" else col
                }
            }
            if (bookPath == normalizedCurrent) {
                directBooks.add(book)
            } else if (prefix.isEmpty() || bookPath.startsWith(prefix)) {
                val remainder = if (prefix.isEmpty()) bookPath else bookPath.removePrefix(prefix)
                val nextSegment = remainder.substringBefore('/')
                if (nextSegment.isNotBlank()) {
                    val childFullPath = if (normalizedCurrent.isEmpty()) nextSegment else "$normalizedCurrent/$nextSegment"
                    folderGroups.getOrPut(childFullPath) { mutableListOf() }.add(book)
                }
            }
        }

        // Merge live physical subfolders from the Main Library Folder so ALL folders (even 0-book folders)
        // mirror the local device directory 1:1
        val existingLowerKeys = folderGroups.keys.map { it.lowercase() }.toHashSet()
        for (physName in physicalSubfolders) {
            val cleanName = physName.trim('/')
            if (cleanName.isBlank()) continue
            val childFullPath = if (normalizedCurrent.isEmpty()) cleanName else "$normalizedCurrent/$cleanName"
            if (childFullPath.lowercase() !in existingLowerKeys) {
                folderGroups[childFullPath] = mutableListOf()
                existingLowerKeys.add(childFullPath.lowercase())
            }
        }

        val folderNodes = folderGroups.entries
            .map { (fullPath, groupBooks) ->
                FolderNode(
                    name = fullPath.substringAfterLast('/'),
                    fullPath = fullPath,
                    totalBooks = groupBooks.size,
                    completedBooks = groupBooks.count { it.isCompleted },
                    averageProgress = if (groupBooks.isEmpty()) 0f else groupBooks.map { it.progress }.average().toFloat(),
                    previewCoverPath = groupBooks.firstNotNullOfOrNull { it.coverPath }
                )
            }
            .sortedBy { it.name.lowercase() }

        return folderNodes to directBooks
    }

    fun toggleFavorite(book: Book) {
        viewModelScope.launch {
            repository.toggleFavorite(book.id, book.isFavorite)
        }
    }

    fun updateCollection(bookId: Long, collection: String) {
        viewModelScope.launch {
            repository.updateCollection(bookId, collection)
        }
    }

    fun deleteBook(bookId: Long) {
        viewModelScope.launch {
            repository.deleteBook(bookId)
            statusMessageFlow.value = "앱 목록에서 삭제됨 (원본 파일 유지)"
        }
    }

    fun deleteBooksFromAppOnly(bookIds: Set<Long>) {
        if (bookIds.isEmpty()) return
        viewModelScope.launch {
            repository.deleteBooksFromAppOnly(bookIds)
            statusMessageFlow.value = "${bookIds.size}권을 앱에서 삭제했습니다 (원본 파일 유지)"
        }
    }

    fun moveBooksToFolder(bookIds: Set<Long>, targetFolderPath: String) {
        if (bookIds.isEmpty()) return
        viewModelScope.launch {
            val mainUri = mainFolderFlow.value.first
            repository.moveBooksToFolder(bookIds, targetFolderPath, mainLibraryTreeUri = mainUri)
            val rootName = mainFolderFlow.value.second.ifBlank { "메인 서재" }
            val destLabel = targetFolderPath.trim().trim('/').ifBlank { rootName }
            statusMessageFlow.value = "${bookIds.size}권을 '$destLabel'(으)로 이동했습니다"
        }
    }

    fun importBook(uri: Uri, onImported: (Long) -> Unit = {}) {
        viewModelScope.launch {
            isImportingFlow.value = true
            statusMessageFlow.value = null
            repository.importBook(uri, mainLibraryTreeUri = mainFolderFlow.value.first)
                .onSuccess { newId ->
                    statusMessageFlow.value = "Imported successfully"
                    onImported(newId)
                }
                .onFailure { err ->
                    statusMessageFlow.value = "Import failed: ${err.message ?: "Unsupported file"}"
                }
            isImportingFlow.value = false
        }
    }

    /**
     * Designates the chosen device folder as the unified Main Library Folder across the entire app
     * (Library folder tree, Rescan, Integrity Check, SFTP Sync, and in-app Move), normalizes all
     * existing book paths to match 1:1 with the physical folder, and indexes all books inside it.
     */
    fun importFolder(treeUri: Uri) {
        viewModelScope.launch {
            isImportingFlow.value = true
            statusMessageFlow.value = null
            val uriStr = treeUri.toString()
            val label = repository.resolveFolderDisplayName(treeUri)
            preferences.setMainLibraryFolder(uriStr, label)
            val sftpCfg = sftpConfigRepository.getConfig()
            if (sftpCfg.localTreeUri != uriStr || sftpCfg.localFolderLabel != label) {
                sftpConfigRepository.saveConfig(sftpCfg.copy(localTreeUri = uriStr, localFolderLabel = label))
            }
            repository.importFolder(treeUri).collect { progress ->
                folderImportFlow.value = progress
                if (progress.isFinished) {
                    isImportingFlow.value = false
                    folderImportFlow.value = null
                    isFolderTreeModeFlow.value = true
                    currentFolderPathFlow.value = ""
                    refreshPhysicalSubfolders()
                    val relinkPart = if (progress.relinkedCount > 0) {
                        " · 위치 재연결 ${progress.relinkedCount}권"
                    } else ""
                    statusMessageFlow.value = when {
                        progress.totalDiscovered == 0 -> "메인 폴더 '$label'에서 책 파일을 찾지 못했습니다"
                        progress.newlyIndexedCount == 0 && progress.relinkedCount > 0 ->
                            "메인 폴더 '$label' 지정 완료: 총 ${progress.totalDiscovered}권 확인$relinkPart"
                        progress.newlyIndexedCount == 0 ->
                            "메인 폴더 '$label' 지정 완료: 총 ${progress.totalDiscovered}권 (폴더 구조 1:1 통합)"
                        else ->
                            "메인 폴더 '$label' 지정 완료: ${progress.newlyIndexedCount}권 새로 추가됨 (${progress.skippedDuplicates}권 기존 유지)$relinkPart"
                    }
                }
            }
        }
    }

    fun toggleRemoveMissingOnRescan() {
        val next = !_removeMissingOnRescan.value
        _removeMissingOnRescan.value = next
        viewModelScope.launch {
            preferences.updateSettings { it.copy(removeMissingOnRescan = next) }
        }
    }

    fun rescanLoadedFolders() {
        viewModelScope.launch {
            if (isImportingFlow.value) return@launch
            isImportingFlow.value = true
            val removeMissing = _removeMissingOnRescan.value
            val (mainUri, mainLabel) = preferences.getMainLibraryFolder()
            val targetName = mainLabel.ifBlank { "기존 폴더" }
            statusMessageFlow.value = if (removeMissing) {
                "'$targetName' 다시 스캔 및 없는 파일 정리 중…"
            } else {
                "'$targetName' 다시 스캔 중…"
            }
            val savedUris = preferences.getImportedFolderUris()
            repository.rescanLoadedFolders(
                savedFolderUris = savedUris,
                removeMissingFiles = removeMissing,
                mainLibraryTreeUri = mainUri,
                mainLibraryFolderLabel = mainLabel
            ).collect { progress ->
                folderImportFlow.value = progress
                if (progress.isFinished) {
                    isImportingFlow.value = false
                    folderImportFlow.value = null
                    refreshPhysicalSubfolders()
                    if (progress.removedMissingBooks.isNotEmpty()) {
                        _removedMissingBooks.value = progress.removedMissingBooks
                        _removedMissingHistory.value = repository.loadRemovedMissingHistory()
                        _showRemovedMissingDialog.value = true
                    }
                    val relinkPart = if (progress.relinkedCount > 0) {
                        " · 위치 재연결 ${progress.relinkedCount}권"
                    } else ""
                    val removedPart = if (progress.removedMissingCount > 0) {
                        " · 없는 파일 ${progress.removedMissingCount}권 삭제됨"
                    } else ""
                    val dedupPart = if (progress.dedupedCount > 0) {
                        " · 중복 ${progress.dedupedCount}권 정리됨"
                    } else ""
                    statusMessageFlow.value = when {
                        progress.totalDiscovered == 0 && (progress.removedMissingCount > 0 || progress.dedupedCount > 0 || progress.relinkedCount > 0) ->
                            "재스캔 완료$relinkPart$removedPart$dedupPart"
                        progress.totalDiscovered == 0 ->
                            "등록된 기존 폴더가 없거나 책 파일을 찾지 못했습니다"
                        progress.newlyIndexedCount == 0 ->
                            "기존 폴더 스캔 완료: 총 ${progress.totalDiscovered}권 (새 책 없음)$relinkPart$removedPart$dedupPart"
                        else ->
                            "기존 폴더 스캔 완료: ${progress.newlyIndexedCount}권 새로 추가됨$relinkPart$removedPart$dedupPart"
                    }
                }
            }
        }
    }

    fun rescanAllBookCovers() {
        viewModelScope.launch {
            if (isImportingFlow.value) return@launch
            isImportingFlow.value = true
            statusMessageFlow.value = "책 표지 다시 스캔 중…"
            var finalTotal = 0
            repository.rescanAllBookCovers().collect { (done, total) ->
                finalTotal = total
                if (total > 0) {
                    statusMessageFlow.value = "책 표지 다시 스캔 중… ($done / $total)"
                }
            }
            isImportingFlow.value = false
            statusMessageFlow.value = if (finalTotal == 0) {
                "표지를 다시 스캔할 책이 없습니다"
            } else {
                "표지 다시 스캔 완료 (${finalTotal}권)"
            }
        }
    }

    fun clearStatusMessage() {
        statusMessageFlow.value = null
    }

    fun cycleAppTheme() {
        viewModelScope.launch {
            preferences.updateSettings { current ->
                val entries = AppThemeMode.entries
                val next = entries[(entries.indexOf(current.appThemeMode) + 1) % entries.size]
                current.copy(appThemeMode = next)
            }
        }
    }

    fun toggleAppLanguage() {
        viewModelScope.launch {
            preferences.updateSettings { current ->
                val next = if (current.appLanguage == AppLanguage.KO) AppLanguage.EN else AppLanguage.KO
                current.copy(appLanguage = next)
            }
        }
    }

    fun setAppLanguage(language: AppLanguage) {
        viewModelScope.launch {
            preferences.updateSettings { it.copy(appLanguage = language) }
        }
    }

    fun saveSftpConfig(config: SftpConfig) {
        viewModelScope.launch {
            sftpConfigRepository.saveConfig(config)
            if (config.localTreeUri.isNotBlank()) {
                val label = config.localFolderLabel.ifBlank {
                    runCatching { repository.resolveFolderDisplayName(Uri.parse(config.localTreeUri)) }.getOrDefault("Library")
                }
                preferences.setMainLibraryFolder(config.localTreeUri, label)
                runCatching {
                    repository.normalizeAllBookFolderPathsToMainRoot(Uri.parse(config.localTreeUri), label)
                }
            }
        }
    }

    fun testSftpConnection(config: SftpConfig) {
        viewModelScope.launch {
            _isTestingSftp.value = true
            _sftpTestMessage.value = null
            val res = sftpSyncManager.testConnection(config)
            _sftpTestMessage.value = res.fold(
                onSuccess = { it },
                onFailure = { it.message ?: "연결 실패" }
            )
            _isTestingSftp.value = false
        }
    }

    fun syncSftpNow(config: SftpConfig) {
        viewModelScope.launch {
            sftpConfigRepository.saveConfig(config)
            if (config.localTreeUri.isNotBlank()) {
                val label = config.localFolderLabel.ifBlank {
                    runCatching { repository.resolveFolderDisplayName(Uri.parse(config.localTreeUri)) }.getOrDefault("Library")
                }
                preferences.setMainLibraryFolder(config.localTreeUri, label)
            }
            _sftpTestMessage.value = null
            val res = sftpSyncManager.syncNow(config)
            refreshPhysicalSubfolders()
            res.onSuccess { summary ->
                statusMessageFlow.value = "SFTP 동기화 완료: ${summary.toKoreanSummary()}"
            }.onFailure { err ->
                statusMessageFlow.value = err.message ?: "SFTP 동기화 실패"
            }
        }
    }

    fun repairSftpCorruptedBooks(config: SftpConfig) {
        viewModelScope.launch {
            sftpConfigRepository.saveConfig(config)
            _sftpTestMessage.value = null
            val res = sftpSyncManager.repairCorruptedRemoteBooks(config)
            res.onSuccess { summary ->
                statusMessageFlow.value = summary
            }.onFailure { err ->
                statusMessageFlow.value = err.message ?: "서버 손상 복구 실패"
            }
        }
    }

    fun startIntegrityScan() {
        viewModelScope.launch {
            val result = bookIntegrityChecker.scanAllBooks()
            statusMessageFlow.value = result.currentMessage
        }
    }

    fun repairIntegrityIssues() {
        viewModelScope.launch {
            val result = bookIntegrityChecker.repairIssues()
            statusMessageFlow.value = result.currentMessage
        }
    }

    companion object {
        fun factory(
            repository: LibraryRepository,
            preferences: ReaderPreferencesRepository,
            sftpConfigRepository: SftpConfigRepository,
            sftpSyncManager: SftpSyncManager,
            bookIntegrityChecker: BookIntegrityChecker
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return LibraryViewModel(
                    repository,
                    preferences,
                    sftpConfigRepository,
                    sftpSyncManager,
                    bookIntegrityChecker
                ) as T
            }
        }
    }
}
