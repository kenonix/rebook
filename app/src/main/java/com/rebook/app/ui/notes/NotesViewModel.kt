package com.rebook.app.ui.notes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.rebook.app.data.repository.LibraryRepository
import com.rebook.app.domain.model.AnnotationType
import com.rebook.app.domain.model.BookAnnotation
import com.rebook.app.ui.reader.PdfNoteMemoPayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class NotesFilter(val label: String) {
    ALL("All"),
    NOTE_MEMOS("Note Memos"),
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
                NotesFilter.ALL -> ann.type != AnnotationType.READING_LINE
                NotesFilter.NOTE_MEMOS -> ann.type == AnnotationType.NOTE_MEMO
                NotesFilter.HIGHLIGHTS -> ann.type == AnnotationType.HIGHLIGHT ||
                    ann.type == AnnotationType.UNDERLINE ||
                    ann.type == AnnotationType.PDF_UNDERLINE
                NotesFilter.NOTES -> ann.type == AnnotationType.NOTE ||
                    ann.type == AnnotationType.POST_IT ||
                    ann.type == AnnotationType.NOTE_MEMO
                NotesFilter.BOOKMARKS -> ann.type == AnnotationType.BOOKMARK
            }
            val q = query.trim()
            val searchableNote = when (ann.type) {
                AnnotationType.NOTE_MEMO -> PdfNoteMemoPayload.fromJson(ann.note, ann.excerpt).title
                AnnotationType.PDF_UNDERLINE, AnnotationType.READING_LINE -> ""
                else -> ann.note
            }
            val matchQuery = q.isEmpty() ||
                ann.excerpt.contains(q, ignoreCase = true) ||
                searchableNote.contains(q, ignoreCase = true) ||
                ann.bookTitle.contains(q, ignoreCase = true) ||
                ann.chapterTitle.contains(q, ignoreCase = true)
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

    fun updateNoteMemo(
        existing: BookAnnotation,
        pageIndex: Int?,
        title: String,
        payloadJson: String
    ) {
        val chapterIdx = pageIndex ?: -1
        val locationLabel = if (pageIndex == null) {
            "책 전체"
        } else if (existing.chapterTitle.startsWith("Ch", ignoreCase = true)) {
            "Ch.${pageIndex + 1}"
        } else {
            "Page ${pageIndex + 1}"
        }
        val cleanTitle = title.trim().ifBlank { existing.excerpt.ifBlank { "노트 메모" } }
        viewModelScope.launch {
            repository.addAnnotation(
                existing.copy(
                    chapterIndex = chapterIdx,
                    chapterTitle = locationLabel,
                    type = AnnotationType.NOTE_MEMO,
                    excerpt = cleanTitle.take(120),
                    note = payloadJson
                )
            )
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
                    when (item.type) {
                        AnnotationType.NOTE_MEMO -> {
                            val payload = PdfNoteMemoPayload.fromJson(item.note, item.excerpt)
                            val memoTitle = payload.title.ifBlank { item.excerpt.ifBlank { "노트 메모" } }
                            appendLine("- **노트 메모:** $memoTitle (필기 ${payload.strokes.size}획)")
                            val scopeLabel = if (item.chapterIndex < 0) "책 전체" else item.chapterTitle
                            appendLine("- *$scopeLabel*")
                            appendLine()
                        }
                        AnnotationType.PDF_UNDERLINE -> {
                            appendLine("> ${item.excerpt}")
                            appendLine("- *${item.chapterTitle}*")
                            appendLine()
                        }
                        AnnotationType.READING_LINE -> {
                            appendLine("> ${item.excerpt}")
                            appendLine("- *${item.chapterTitle} (¶${item.paragraphIndex + 1})*")
                            appendLine()
                        }
                        else -> {
                            appendLine("> ${item.excerpt}")
                            if (item.note.isNotBlank() && item.note.trim() != item.excerpt.trim()) {
                                appendLine("- **Note:** ${item.note}")
                            }
                            appendLine("- *${item.chapterTitle} (¶${item.paragraphIndex + 1})*")
                            appendLine()
                        }
                    }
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
