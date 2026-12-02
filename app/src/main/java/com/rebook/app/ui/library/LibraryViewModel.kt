package com.rebook.app.ui.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.rebook.app.data.preferences.ReaderPreferencesRepository
import com.rebook.app.data.repository.FolderImportProgress
import com.rebook.app.data.repository.LibraryRepository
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
    val booksInCurrentFolder: List<Book> = emptyList(),
    val searchQuery: String = "",
    val isImporting: Boolean = false,
    val folderImportProgress: FolderImportProgress? = null,
    val statusMessage: String? = null
)

class LibraryViewModel(
    private val repository: LibraryRepository,
    private val preferences: ReaderPreferencesRepository
) : ViewModel() {

    private val filterFlow = MutableStateFlow(LibraryFilter.ALL)
    private val sortFlow = MutableStateFlow(LibrarySort.RECENT)
    private val layoutFlow = MutableStateFlow(LibraryLayout.LIST)
    private val densityFlow = MutableStateFlow(ViewDensity.MEDIUM)
    private val isFolderTreeModeFlow = MutableStateFlow(true)
    private val currentFolderPathFlow = MutableStateFlow("")
    private val searchQueryFlow = MutableStateFlow("")
    private val isImportingFlow = MutableStateFlow(false)
    private val folderImportFlow = MutableStateFlow<FolderImportProgress?>(null)
    private val statusMessageFlow = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            repository.ensureSeeded()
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
        }
    ) { booksAndFolders, opts, extra ->
        val (books, folderSettings) = booksAndFolders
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

        val (childFolders, directBooks) = buildFolderLevel(sorted, extra.currentFolderPath)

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
            booksInCurrentFolder = directBooks,
            searchQuery = extra.query,
            isImporting = extra.isImporting,
            folderImportProgress = extra.folderProgress,
            statusMessage = extra.statusMessage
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
    }

    fun toggleLayout() {
        layoutFlow.value = if (layoutFlow.value == LibraryLayout.LIST) LibraryLayout.GRID else LibraryLayout.LIST
    }

    fun setDensity(density: ViewDensity) {
        densityFlow.value = density
    }

    fun cycleDensity() {
        densityFlow.value = when (densityFlow.value) {
            ViewDensity.SMALL -> ViewDensity.MEDIUM
            ViewDensity.MEDIUM -> ViewDensity.LARGE
            ViewDensity.LARGE -> ViewDensity.SMALL
        }
    }

    fun toggleFolderTreeMode() {
        isFolderTreeModeFlow.value = !isFolderTreeModeFlow.value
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

    private fun buildFolderLevel(books: List<Book>, currentPath: String): Pair<List<FolderNode>, List<Book>> {
        val normalizedCurrent = currentPath.trim('/')
        val prefix = if (normalizedCurrent.isEmpty()) "" else "$normalizedCurrent/"
        val folderGroups = mutableMapOf<String, MutableList<Book>>()
        val directBooks = mutableListOf<Book>()

        for (book in books) {
            val bookPath = book.folderPath.trim('/').ifBlank { book.collection.trim('/') }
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

        val folderNodes = folderGroups.entries
            .map { (fullPath, groupBooks) ->
                FolderNode(
                    name = fullPath.substringAfterLast('/'),
                    fullPath = fullPath,
                    totalBooks = groupBooks.size,
                    completedBooks = groupBooks.count { it.isCompleted },
                    averageProgress = groupBooks.map { it.progress }.average().toFloat(),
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
            statusMessageFlow.value = "Removed from library"
        }
    }

    fun importBook(uri: Uri, onImported: (Long) -> Unit = {}) {
        viewModelScope.launch {
            isImportingFlow.value = true
            statusMessageFlow.value = null
            repository.importBook(uri)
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

    fun importFolder(treeUri: Uri) {
        viewModelScope.launch {
            isImportingFlow.value = true
            statusMessageFlow.value = null
            repository.importFolder(treeUri).collect { progress ->
                folderImportFlow.value = progress
                if (progress.isFinished) {
                    isImportingFlow.value = false
                    folderImportFlow.value = null
                    if (progress.newlyIndexedCount > 0) {
                        isFolderTreeModeFlow.value = true
                        currentFolderPathFlow.value = ""
                    }
                    statusMessageFlow.value = when {
                        progress.totalDiscovered == 0 -> "No EPUB, PDF, TXT, or Markdown files found"
                        progress.newlyIndexedCount == 0 -> "All ${progress.totalDiscovered} books already indexed"
                        else -> "Indexed ${progress.newlyIndexedCount} books (${progress.skippedDuplicates} skipped)"
                    }
                }
            }
        }
    }

    fun clearStatusMessage() {
        statusMessageFlow.value = null
    }

    fun cycleAppTheme() {
        viewModelScope.launch {
            preferences.updateSettings { current ->
                val next = when (current.appThemeMode) {
                    AppThemeMode.SYSTEM -> AppThemeMode.LIGHT
                    AppThemeMode.LIGHT -> AppThemeMode.DARK
                    AppThemeMode.DARK -> AppThemeMode.SYSTEM
                }
                current.copy(appThemeMode = next)
            }
        }
    }

    companion object {
        fun factory(
            repository: LibraryRepository,
            preferences: ReaderPreferencesRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return LibraryViewModel(repository, preferences) as T
            }
        }
    }
}
