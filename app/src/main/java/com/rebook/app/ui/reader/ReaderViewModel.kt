package com.rebook.app.ui.reader

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.rebook.app.data.preferences.ReaderPreferencesRepository
import com.rebook.app.data.repository.LibraryRepository
import com.rebook.app.domain.model.AnnotationType
import com.rebook.app.domain.model.Book
import com.rebook.app.domain.model.BookAnnotation
import com.rebook.app.domain.model.Chapter
import com.rebook.app.domain.model.CustomThemePreset
import com.rebook.app.domain.model.HighlightTone
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.domain.model.ReaderSettings
import com.rebook.app.domain.model.SearchHit
import com.rebook.app.reader.TtsController
import com.rebook.app.reader.TtsState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

data class ReaderUiState(
    val book: Book? = null,
    val chapters: List<Chapter> = emptyList(),
    val currentChapterIndex: Int = 0,
    val currentParagraphIndex: Int = 0,
    val annotations: List<BookAnnotation> = emptyList(),
    val settings: ReaderSettings = ReaderSettings(),
    val effectivePageTurnDirection: PageTurnDirection = PageTurnDirection.LTR,
    val ttsState: TtsState = TtsState(),
    val isAutoScrolling: Boolean = false,
    val searchQuery: String = "",
    val searchHits: List<SearchHit> = emptyList(),
    val activeHighlightQuery: String = "",
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val explicitJumpCount: Int = 0
) {
    val currentChapter: Chapter? get() = chapters.getOrNull(currentChapterIndex)

    val isCurrentParagraphBookmarked: Boolean
        get() = annotations.any {
            it.type == AnnotationType.BOOKMARK &&
                it.chapterIndex == currentChapterIndex &&
                it.paragraphIndex == currentParagraphIndex
        }

    val overallProgress: Float
        get() {
            if (chapters.isEmpty()) return 0f
            val chapter = chapters.getOrNull(currentChapterIndex) ?: return 0f
            val pCount = chapter.paragraphs.size.coerceAtLeast(1)
            val withinChapter = (currentParagraphIndex + 1).toFloat() / pCount.toFloat()
            return ((currentChapterIndex + withinChapter) / chapters.size.toFloat()).coerceIn(0f, 1f)
        }
}

class ReaderViewModel(
    private val bookId: Long,
    private val repository: LibraryRepository,
    private val preferences: ReaderPreferencesRepository,
    private val ttsController: TtsController
) : ViewModel() {

    private val currentChapterIndexFlow = MutableStateFlow(0)
    private val currentParagraphIndexFlow = MutableStateFlow(0)
    private val isAutoScrollingFlow = MutableStateFlow(false)
    private val searchQueryFlow = MutableStateFlow("")
    private val searchHitsFlow = MutableStateFlow<List<SearchHit>>(emptyList())
    private val activeHighlightQueryFlow = MutableStateFlow("")
    private val errorMessageFlow = MutableStateFlow<String?>(null)
    private val explicitJumpCountFlow = MutableStateFlow(0)

    private var initializedPosition = false
    private var sessionStartedAt = System.currentTimeMillis()
    private var pagesTurnedCount = 0
    private var sleepTimerJob: Job? = null
    private var progressSaveJob: Job? = null
    private var pendingProgressSave: Triple<Int, Int, Float>? = null

    init {
        retryHydration()
    }

    fun retryHydration(forceReparse: Boolean = false) {
        viewModelScope.launch {
            errorMessageFlow.value = null
            repository.ensureBookContentHydrated(bookId, forceReparse = forceReparse)
                .onFailure { err ->
                    errorMessageFlow.value = "책을 여는 중 오류가 발생했습니다: ${err.message ?: "파일을 읽을 수 없습니다."}"
                }
        }
    }

    val uiState: StateFlow<ReaderUiState> = combine(
        repository.observeBook(bookId),
        repository.observeChapters(bookId),
        repository.observeAnnotationsForBook(bookId),
        combine(preferences.settingsFlow, repository.folderSettingsFlow) { s, f -> s to f },
        combine(
            currentChapterIndexFlow,
            currentParagraphIndexFlow,
            ttsController.state,
            isAutoScrollingFlow,
            combine(
                searchQueryFlow,
                searchHitsFlow,
                activeHighlightQueryFlow,
                errorMessageFlow,
                explicitJumpCountFlow
            ) { q, hits, active, err, jumpCount ->
                SearchAndError(q, hits, active, err, jumpCount)
            }
        ) { chIdx, pIdx, tts, autoScroll, se ->
            ReaderVolatileState(chIdx, pIdx, tts, autoScroll, se.query, se.hits, se.active, se.error, se.jumpCount)
        }
    ) { book, chapters, annotations, settingsPair, v ->
        val (settings, folderSettings) = settingsPair
        if (book != null && !initializedPosition && chapters.isNotEmpty()) {
            initializedPosition = true
            val safeCh = book.currentChapterIndex.coerceIn(0, chapters.lastIndex)
            val safeP = book.currentParagraphIndex.coerceAtLeast(0)
            currentChapterIndexFlow.value = safeCh
            currentParagraphIndexFlow.value = safeP
        }
        val effectiveDir = repository.resolveEffectiveDirection(book, folderSettings, settings.pageTurnDirection)
        ReaderUiState(
            book = book,
            chapters = chapters,
            currentChapterIndex = v.chapterIndex,
            currentParagraphIndex = v.paragraphIndex,
            annotations = annotations,
            settings = settings,
            effectivePageTurnDirection = effectiveDir,
            ttsState = v.ttsState,
            isAutoScrolling = v.isAutoScrolling,
            searchQuery = v.searchQuery,
            searchHits = v.searchHits,
            activeHighlightQuery = v.activeHighlightQuery,
            isLoading = book == null,
            errorMessage = v.errorMessage,
            explicitJumpCount = v.explicitJumpCount
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ReaderUiState()
    )

    val customReaderThemes: StateFlow<List<CustomThemePreset>> = preferences.customReaderThemesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    fun saveCustomReaderTheme(preset: CustomThemePreset) {
        viewModelScope.launch {
            preferences.saveCustomTheme(preset.copy(isAppTheme = false))
            preferences.updateSettings { current ->
                val withColors = current.copy(
                    customBackgroundHex = preset.backgroundHex,
                    customTextColorHex = preset.textHex
                )
                preset.typography?.applyTo(withColors) { fileName ->
                    preferences.resolveCustomFontByFileName(fileName)
                } ?: withColors
            }
        }
    }

    fun deleteCustomReaderTheme(id: String) {
        viewModelScope.launch {
            preferences.deleteCustomTheme(id, isAppTheme = false)
        }
    }

    fun importCustomReaderThemes(json: String, onResult: (Int) -> Unit) {
        viewModelScope.launch {
            val count = preferences.importCustomThemes(json, isAppTheme = false)
            onResult(count)
        }
    }

    private data class SearchAndError(
        val query: String,
        val hits: List<SearchHit>,
        val active: String,
        val error: String?,
        val jumpCount: Int
    )

    private data class ReaderVolatileState(
        val chapterIndex: Int,
        val paragraphIndex: Int,
        val ttsState: TtsState,
        val isAutoScrolling: Boolean,
        val searchQuery: String,
        val searchHits: List<SearchHit>,
        val activeHighlightQuery: String,
        val errorMessage: String?,
        val explicitJumpCount: Int
    )

    fun updateSettings(transform: (ReaderSettings) -> ReaderSettings) {
        viewModelScope.launch {
            preferences.updateSettings(transform)
            val updated = uiState.value.settings
            ttsController.configure(updated.ttsRate, updated.ttsPitch)
        }
    }

    fun jumpTo(chapterIndex: Int, paragraphIndex: Int = 0, highlightQuery: String = "") {
        val chapters = uiState.value.chapters
        if (chapters.isEmpty()) return
        val safeChapter = chapterIndex.coerceIn(0, chapters.lastIndex)
        val maxParagraph = (chapters[safeChapter].paragraphs.size - 1).coerceAtLeast(0)
        val safeParagraph = paragraphIndex.coerceIn(0, maxParagraph)

        currentChapterIndexFlow.value = safeChapter
        currentParagraphIndexFlow.value = safeParagraph
        activeHighlightQueryFlow.value = highlightQuery
        explicitJumpCountFlow.value = explicitJumpCountFlow.value + 1
        pagesTurnedCount++
        persistProgress(safeChapter, safeParagraph)
    }

    fun onParagraphVisible(paragraphIndex: Int) {
        if (paragraphIndex != currentParagraphIndexFlow.value) {
            currentParagraphIndexFlow.value = paragraphIndex
            persistProgress(currentChapterIndexFlow.value, paragraphIndex)
        }
    }

    fun onOriginalCssPositionChanged(
        chapterIndex: Int,
        pageIndex: Int,
        totalPages: Int,
        scrollFraction: Float
    ) {
        val chapters = uiState.value.chapters
        if (chapters.isEmpty()) return
        val safeChapter = chapterIndex.coerceIn(0, chapters.lastIndex)
        val pCount = chapters.getOrNull(safeChapter)?.paragraphs?.size?.coerceAtLeast(1) ?: 1
        val ratio = if (totalPages > 1) {
            (pageIndex.toFloat() / (totalPages - 1).coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        } else {
            scrollFraction.coerceIn(0f, 1f)
        }
        val withinChapterProgress = if (totalPages > 1) {
            ((pageIndex + 1f) / totalPages.toFloat()).coerceIn(0f, 1f)
        } else {
            scrollFraction.coerceIn(0f, 1f)
        }
        val mappedParagraph = (ratio * (pCount - 1).coerceAtLeast(0))
            .roundToInt()
            .coerceIn(0, (pCount - 1).coerceAtLeast(0))

        currentParagraphIndexFlow.value = mappedParagraph
        pagesTurnedCount++
        val overallProgress = ((safeChapter + withinChapterProgress) / chapters.size.toFloat()).coerceIn(0f, 1f)
        scheduleDebouncedProgressSave(safeChapter, mappedParagraph, overallProgress)
    }

    fun onPdfPageChanged(pageIndex: Int, totalPages: Int) {
        if (pageIndex != currentChapterIndexFlow.value) {
            currentChapterIndexFlow.value = pageIndex
            pagesTurnedCount++
        }
        val progress = ((pageIndex + 1).toFloat() / totalPages.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        scheduleDebouncedProgressSave(pageIndex, 0, progress)
    }

    fun nextChapter(): Boolean {
        val state = uiState.value
        if (state.currentChapterIndex + 1 < state.chapters.size) {
            jumpTo(state.currentChapterIndex + 1, 0)
            return true
        }
        return false
    }

    fun previousChapter(): Boolean {
        val state = uiState.value
        if (state.currentChapterIndex > 0) {
            jumpTo(state.currentChapterIndex - 1, 0)
            return true
        }
        return false
    }

    fun toggleBookmarkAtCurrent() {
        val state = uiState.value
        val book = state.book ?: return
        val chapter = state.currentChapter ?: return
        viewModelScope.launch {
            repository.toggleBookmark(
                book = book,
                chapter = chapter,
                paragraphIndex = state.currentParagraphIndex,
                alreadyBookmarked = state.isCurrentParagraphBookmarked
            )
        }
    }

    fun togglePdfBookmark(pageIndex: Int) {
        val state = uiState.value
        val book = state.book ?: return
        val existing = state.annotations.firstOrNull {
            it.type == AnnotationType.BOOKMARK && it.chapterIndex == pageIndex
        }
        viewModelScope.launch {
            if (existing != null) {
                repository.deleteAnnotation(existing.id)
            } else {
                repository.addAnnotation(
                    BookAnnotation(
                        bookId = book.id,
                        bookTitle = book.title,
                        chapterIndex = pageIndex,
                        chapterTitle = "Page ${pageIndex + 1}",
                        paragraphIndex = 0,
                        type = AnnotationType.BOOKMARK,
                        excerpt = "${book.title} · Page ${pageIndex + 1}",
                        note = "",
                        tone = HighlightTone.AMBER,
                        createdAt = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    fun addHighlightOrNote(
        paragraphIndex: Int,
        excerpt: String,
        tone: HighlightTone,
        note: String,
        asUnderline: Boolean = false
    ) {
        val state = uiState.value
        val book = state.book ?: return
        val chapter = state.currentChapter ?: return
        val type = when {
            note.isNotBlank() -> AnnotationType.NOTE
            asUnderline -> AnnotationType.UNDERLINE
            else -> AnnotationType.HIGHLIGHT
        }
        viewModelScope.launch {
            repository.addAnnotation(
                BookAnnotation(
                    bookId = book.id,
                    bookTitle = book.title,
                    chapterIndex = chapter.index,
                    chapterTitle = chapter.title,
                    paragraphIndex = paragraphIndex,
                    type = type,
                    excerpt = excerpt.take(280),
                    note = note.trim(),
                    tone = tone,
                    createdAt = System.currentTimeMillis()
                )
            )
        }
    }

    fun addPostItNote(
        chapterOrPageIndex: Int,
        paragraphIndex: Int,
        locationTitle: String,
        noteText: String,
        tone: HighlightTone
    ) {
        val book = uiState.value.book ?: return
        viewModelScope.launch {
            repository.addAnnotation(
                BookAnnotation(
                    bookId = book.id,
                    bookTitle = book.title,
                    chapterIndex = chapterOrPageIndex,
                    chapterTitle = locationTitle,
                    paragraphIndex = paragraphIndex,
                    type = AnnotationType.POST_IT,
                    excerpt = noteText.take(160),
                    note = noteText.trim(),
                    tone = tone,
                    createdAt = System.currentTimeMillis()
                )
            )
        }
    }

    fun addPdfUnderlineRegion(
        pageIndex: Int,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        tone: HighlightTone
    ) {
        val book = uiState.value.book ?: return
        val encodedRect = String.format("%.4f,%.4f,%.4f,%.4f", x1, y1, x2, y2)
        viewModelScope.launch {
            repository.addAnnotation(
                BookAnnotation(
                    bookId = book.id,
                    bookTitle = book.title,
                    chapterIndex = pageIndex,
                    chapterTitle = "Page ${pageIndex + 1}",
                    paragraphIndex = 0,
                    type = AnnotationType.PDF_UNDERLINE,
                    excerpt = "PDF 밑줄 (Page ${pageIndex + 1})",
                    note = encodedRect,
                    tone = tone,
                    createdAt = System.currentTimeMillis()
                )
            )
        }
    }

    /**
     * Creates or updates a PDF Note Memo (digitizer drawing/handwriting canvas).
     * @param pageIndex null for book-scoped note (chapterIndex = -1), or 0-based page index for page-scoped note.
     */
    fun savePdfNoteMemo(
        existingId: Long?,
        pageIndex: Int?,
        title: String,
        payloadJson: String
    ) {
        val book = uiState.value.book ?: return
        val chapterIdx = pageIndex ?: -1
        val locationLabel = if (pageIndex == null) "책 전체" else "Page ${pageIndex + 1}"
        val cleanTitle = title.trim().ifBlank {
            if (pageIndex == null) "책 노트 메모" else "Page ${pageIndex + 1} 노트 메모"
        }
        viewModelScope.launch {
            val existing = existingId?.let { id ->
                uiState.value.annotations.firstOrNull { it.id == id }
            }
            if (existing != null) {
                repository.addAnnotation(
                    existing.copy(
                        chapterIndex = chapterIdx,
                        chapterTitle = locationLabel,
                        type = AnnotationType.NOTE_MEMO,
                        excerpt = cleanTitle.take(120),
                        note = payloadJson
                    )
                )
            } else {
                repository.addAnnotation(
                    BookAnnotation(
                        bookId = book.id,
                        bookTitle = book.title,
                        chapterIndex = chapterIdx,
                        chapterTitle = locationLabel,
                        paragraphIndex = 0,
                        type = AnnotationType.NOTE_MEMO,
                        excerpt = cleanTitle.take(120),
                        note = payloadJson,
                        tone = HighlightTone.SKY,
                        createdAt = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    fun toggleBookPageTurnDirection() {
        val currentEffective = uiState.value.effectivePageTurnDirection
        val next = if (currentEffective == PageTurnDirection.LTR) PageTurnDirection.RTL else PageTurnDirection.LTR
        viewModelScope.launch {
            repository.setBookPageTurnDirection(bookId, next)
            preferences.updateSettings { it.copy(pageTurnDirection = next) }
        }
    }

    fun setBackgroundImage(uri: Uri) {
        viewModelScope.launch {
            repository.saveBackgroundImage(uri).onSuccess { path ->
                preferences.updateSettings { it.copy(backgroundImagePath = path) }
            }
        }
    }

    fun clearBackgroundImage() {
        viewModelScope.launch {
            preferences.updateSettings { it.copy(backgroundImagePath = null) }
        }
    }

    fun deleteAnnotation(annotationId: Long) {
        viewModelScope.launch {
            repository.deleteAnnotation(annotationId)
        }
    }

    fun setReadingLine(
        chapterIndex: Int,
        paragraphIndex: Int,
        charOffset: Int,
        excerpt: String
    ) {
        val book = uiState.value.book ?: return
        val chapterTitle = uiState.value.chapters.getOrNull(chapterIndex)?.title ?: "Ch ${chapterIndex + 1}"
        val existingLines = uiState.value.annotations.filter { it.type == AnnotationType.READING_LINE }
        viewModelScope.launch {
            existingLines.forEach { repository.deleteAnnotation(it.id) }
            repository.addAnnotation(
                BookAnnotation(
                    bookId = book.id,
                    type = AnnotationType.READING_LINE,
                    chapterIndex = chapterIndex,
                    paragraphIndex = paragraphIndex,
                    chapterTitle = chapterTitle,
                    excerpt = excerpt.trim().take(40),
                    note = charOffset.coerceAtLeast(0).toString(),
                    tone = HighlightTone.AMBER,
                    createdAt = System.currentTimeMillis()
                )
            )
        }
    }

    fun clearReadingLine() {
        val existingLines = uiState.value.annotations.filter { it.type == AnnotationType.READING_LINE }
        if (existingLines.isEmpty()) return
        viewModelScope.launch {
            existingLines.forEach { repository.deleteAnnotation(it.id) }
        }
    }

    fun updateAnnotation(updated: BookAnnotation) {
        viewModelScope.launch {
            repository.addAnnotation(updated)
        }
    }

    fun searchInBook(query: String) {
        searchQueryFlow.value = query
        viewModelScope.launch {
            searchHitsFlow.value = repository.searchInBook(bookId, query)
        }
    }

    fun clearActiveHighlight() {
        activeHighlightQueryFlow.value = ""
    }

    fun toggleAutoScroll() {
        isAutoScrollingFlow.value = !isAutoScrollingFlow.value
    }

    fun stopAutoScroll() {
        isAutoScrollingFlow.value = false
    }

    // --- TTS Controls ---

    fun startTtsFrom(paragraphIndex: Int = uiState.value.currentParagraphIndex) {
        val state = uiState.value
        val chapter = state.currentChapter ?: return
        val paragraphs = chapter.paragraphs
        if (paragraphs.isEmpty()) return

        val safeIdx = paragraphIndex.coerceIn(0, paragraphs.lastIndex)
        currentParagraphIndexFlow.value = safeIdx
        speakRecursive(state.currentChapterIndex, safeIdx)
    }

    private fun speakRecursive(chapterIndex: Int, paragraphIndex: Int) {
        val state = uiState.value
        val chapter = state.chapters.getOrNull(chapterIndex) ?: run {
            ttsController.stop()
            return
        }
        val paragraphs = chapter.paragraphs
        if (paragraphIndex !in paragraphs.indices) {
            if (chapterIndex + 1 < state.chapters.size) {
                jumpTo(chapterIndex + 1, 0)
                speakRecursive(chapterIndex + 1, 0)
            } else {
                ttsController.stop()
            }
            return
        }

        currentChapterIndexFlow.value = chapterIndex
        currentParagraphIndexFlow.value = paragraphIndex
        persistProgress(chapterIndex, paragraphIndex)

        ttsController.speakParagraph(
            text = paragraphs[paragraphIndex],
            paragraphIndex = paragraphIndex,
            rate = state.settings.ttsRate,
            pitch = state.settings.ttsPitch
        ) { finishedIdx ->
            viewModelScope.launch {
                if (ttsController.state.value.isSpeaking) {
                    speakRecursive(chapterIndex, finishedIdx + 1)
                }
            }
        }
    }

    fun toggleTts() {
        if (ttsController.state.value.isSpeaking) {
            ttsController.stop()
        } else {
            startTtsFrom(uiState.value.currentParagraphIndex)
        }
    }

    fun ttsSkipParagraph(delta: Int) {
        val current = uiState.value.currentParagraphIndex
        val target = (current + delta).coerceAtLeast(0)
        startTtsFrom(target)
    }

    fun setSleepTimer(minutes: Int?) {
        sleepTimerJob?.cancel()
        if (minutes == null || minutes <= 0) {
            ttsController.updateSleepTimerDisplay(null)
            return
        }
        ttsController.updateSleepTimerDisplay(minutes)
        sleepTimerJob = viewModelScope.launch {
            var remaining = minutes
            while (remaining > 0) {
                delay(60_000L)
                remaining--
                ttsController.updateSleepTimerDisplay(if (remaining > 0) remaining else null)
            }
            ttsController.stop()
            isAutoScrollingFlow.value = false
        }
    }

    private fun persistProgress(chapterIndex: Int, paragraphIndex: Int) {
        val chapters = uiState.value.chapters
        if (chapters.isEmpty()) return
        val pCount = chapters.getOrNull(chapterIndex)?.paragraphs?.size?.coerceAtLeast(1) ?: 1
        val progress = ((chapterIndex + (paragraphIndex + 1f) / pCount) / chapters.size.toFloat()).coerceIn(0f, 1f)
        scheduleDebouncedProgressSave(chapterIndex, paragraphIndex, progress)
    }

    private fun scheduleDebouncedProgressSave(chapterIndex: Int, paragraphIndex: Int, progress: Float) {
        pendingProgressSave = Triple(chapterIndex, paragraphIndex, progress)
        progressSaveJob?.cancel()
        progressSaveJob = viewModelScope.launch {
            delay(400L)
            pendingProgressSave = null
            repository.updateReadingProgress(bookId, chapterIndex, paragraphIndex, progress)
        }
    }

    fun flushReadingSession() {
        val pending = pendingProgressSave
        if (pending != null) {
            pendingProgressSave = null
            progressSaveJob?.cancel()
        }
        val book = uiState.value.book
        val now = System.currentTimeMillis()
        val elapsedSec = if (book != null) ((now - sessionStartedAt) / 1000L).toInt() else 0
        if (pending != null || (book != null && elapsedSec >= 5)) {
            repository.flushReadingSessionAsync(
                bookId = book?.id ?: bookId,
                bookTitle = book?.title ?: "",
                pendingProgress = pending,
                startedAt = sessionStartedAt,
                durationSeconds = elapsedSec,
                pagesTurned = pagesTurnedCount.coerceAtLeast(1)
            )
            if (book != null && elapsedSec >= 5) {
                sessionStartedAt = now
                pagesTurnedCount = 0
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        sleepTimerJob?.cancel()
        ttsController.stop()
    }

    companion object {
        fun factory(
            bookId: Long,
            repository: LibraryRepository,
            preferences: ReaderPreferencesRepository,
            ttsController: TtsController
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ReaderViewModel(bookId, repository, preferences, ttsController) as T
            }
        }
    }
}
