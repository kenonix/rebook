package com.rebook.app.ui.notes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.rebook.app.data.repository.LibraryRepository
import com.rebook.app.domain.model.AnnotationType
import com.rebook.app.domain.model.BookAnnotation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class NotesFilter(val label: String) {
    ALL("All"),
    HIGHLIGHTS("Highlights"),
    NOTES("Notes"),
    BOOKMARKS("Bookmarks")
}

data class NotesUiState(
    val annotations: List<BookAnnotation> = emptyList(),
    val filter: NotesFilter = NotesFilter.ALL,
    val query: String = ""
)

class NotesViewModel(
    private val repository: LibraryRepository
) : ViewModel() {

    private val filterFlow = MutableStateFlow(NotesFilter.ALL)
    private val queryFlow = MutableStateFlow("")

    val uiState: StateFlow<NotesUiState> = combine(
        repository.allAnnotationsFlow,
        filterFlow,
        queryFlow
    ) { all, filter, query ->
        val filtered = all.filter { ann ->
            val matchFilter = when (filter) {
                NotesFilter.ALL -> true
                NotesFilter.HIGHLIGHTS -> ann.type == AnnotationType.HIGHLIGHT
                NotesFilter.NOTES -> ann.type == AnnotationType.NOTE
                NotesFilter.BOOKMARKS -> ann.type == AnnotationType.BOOKMARK
            }
            val q = query.trim()
            val matchQuery = q.isEmpty() ||
                ann.excerpt.contains(q, ignoreCase = true) ||
                ann.note.contains(q, ignoreCase = true) ||
                ann.bookTitle.contains(q, ignoreCase = true)
            matchFilter && matchQuery
        }
        NotesUiState(filtered, filter, query)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = NotesUiState()
    )

    fun setFilter(filter: NotesFilter) {
        filterFlow.value = filter
    }

    fun setQuery(query: String) {
        queryFlow.value = query
    }

    fun deleteAnnotation(id: Long) {
        viewModelScope.launch {
            repository.deleteAnnotation(id)
        }
    }

    fun exportAsMarkdown(): String {
        val items = uiState.value.annotations
        if (items.isEmpty()) return "# Rebook Notes\n\nNo annotations yet."
        return buildString {
            appendLine("# Rebook Reading Notes")
            appendLine()
            items.groupBy { it.bookTitle }.forEach { (title, list) ->
                appendLine("## $title")
                appendLine()
                list.forEach { item ->
                    appendLine("> ${item.excerpt}")
                    if (item.note.isNotBlank()) {
                        appendLine("- **Note:** ${item.note}")
                    }
                    appendLine("- *${item.chapterTitle} (¶${item.paragraphIndex + 1})*")
                    appendLine()
                }
            }
        }
    }

    companion object {
        fun factory(repository: LibraryRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return NotesViewModel(repository) as T
                }
            }
    }
}
