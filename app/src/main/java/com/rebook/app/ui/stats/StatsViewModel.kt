package com.rebook.app.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.rebook.app.data.preferences.ReaderPreferencesRepository
import com.rebook.app.data.repository.LibraryRepository
import com.rebook.app.data.sync.ActivitySyncStatus
import com.rebook.app.data.sync.SftpConfigRepository
import com.rebook.app.data.sync.SftpSyncManager
import com.rebook.app.domain.model.AppLanguage
import com.rebook.app.domain.model.AppThemeMode
import com.rebook.app.domain.model.CustomThemePreset
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.domain.model.ReaderSettings
import com.rebook.app.domain.model.ReadingSession
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

data class DailyActivityPoint(
    val dayLabel: String,
    val minutes: Int
)

data class StatsUiState(
    val todayMinutes: Int = 0,
    val dailyGoalMinutes: Int = 30,
    val streakDays: Int = 0,
    val totalMinutes: Int = 0,
    val completedBooks: Int = 0,
    val totalHighlights: Int = 0,
    val last7Days: List<DailyActivityPoint> = emptyList(),
    val recentSessions: List<ReadingSession> = emptyList(),
    val appThemeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val activeCustomAppThemeId: String? = null,
    val customAppThemes: List<CustomThemePreset> = emptyList(),
    val appLanguage: AppLanguage = AppLanguage.KO,
    val pageTurnDirection: PageTurnDirection = PageTurnDirection.LTR,
    val removeMissingOnRescan: Boolean = false,
    val isSftpConfigured: Boolean = false,
    val syncReaderSettings: Boolean = true,
    val readerSettings: ReaderSettings = ReaderSettings(),
    val activitySyncStatus: ActivitySyncStatus = ActivitySyncStatus()
)

class StatsViewModel(
    private val repository: LibraryRepository,
    private val preferences: ReaderPreferencesRepository,
    private val sftpConfigRepository: SftpConfigRepository,
    private val sftpSyncManager: SftpSyncManager
) : ViewModel() {

    val uiState: StateFlow<StatsUiState> = combine(
        combine(
            repository.sessionsFlow,
            repository.booksFlow,
            repository.allAnnotationsFlow
        ) { sessions, books, annotations -> Triple(sessions, books, annotations) },
        preferences.settingsFlow,
        preferences.customAppThemesFlow,
        sftpConfigRepository.configFlow,
        sftpSyncManager.activityStatus
    ) { libraryTriple, settings, customAppThemes, sftpConfig, activitySync ->
        val (sessions, books, annotations) = libraryTriple
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)

        val minutesByDate = sessions
            .groupBy { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate() }
            .mapValues { (_, list) -> list.sumOf { it.durationSeconds } / 60 }

        val todayMinutes = minutesByDate[today] ?: 0
        val totalMinutes = sessions.sumOf { it.durationSeconds } / 60

        var streak = 0
        var cursor = if (todayMinutes > 0) today else today.minusDays(1)
        while ((minutesByDate[cursor] ?: 0) > 0) {
            streak++
            cursor = cursor.minusDays(1)
        }

        val dayLocale = if (settings.appLanguage == AppLanguage.EN) Locale.ENGLISH else Locale.KOREAN
        val last7 = (6 downTo 0).map { offset ->
            val date = today.minusDays(offset.toLong())
            DailyActivityPoint(
                dayLabel = date.dayOfWeek.getDisplayName(TextStyle.SHORT, dayLocale).take(2),
                minutes = minutesByDate[date] ?: 0
            )
        }

        StatsUiState(
            todayMinutes = todayMinutes,
            dailyGoalMinutes = settings.dailyGoalMinutes,
            streakDays = streak,
            totalMinutes = totalMinutes,
            completedBooks = books.count { it.isCompleted },
            totalHighlights = annotations.size,
            last7Days = last7,
            recentSessions = sessions.take(12),
            appThemeMode = settings.appThemeMode,
            activeCustomAppThemeId = settings.activeCustomAppThemeId,
            customAppThemes = customAppThemes,
            appLanguage = settings.appLanguage,
            pageTurnDirection = settings.pageTurnDirection,
            removeMissingOnRescan = settings.removeMissingOnRescan,
            isSftpConfigured = sftpConfig.isConfigured,
            syncReaderSettings = sftpConfig.syncReaderSettings,
            readerSettings = settings,
            activitySyncStatus = activitySync
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = StatsUiState()
    )

    fun setDailyGoal(minutes: Int) {
        viewModelScope.launch {
            preferences.setDailyGoalMinutes(minutes)
        }
    }

    fun syncActivityManually() {
        viewModelScope.launch {
            sftpSyncManager.syncActivityAndRecordsNow(manual = true)
        }
    }

    fun setSyncReaderSettings(enabled: Boolean) {
        viewModelScope.launch {
            sftpConfigRepository.setSyncReaderSettings(enabled)
            if (enabled) {
                sftpSyncManager.scheduleAutoActivitySync(immediate = true)
            }
        }
    }

    fun setAppTheme(mode: AppThemeMode) {
        viewModelScope.launch {
            preferences.updateSettings { it.copy(appThemeMode = mode, activeCustomAppThemeId = null) }
        }
    }

    fun selectCustomAppTheme(id: String) {
        viewModelScope.launch {
            val preset = preferences.getCustomThemesSnapshot(isAppTheme = true).firstOrNull { it.id == id }
            preferences.updateSettings { current ->
                val base = current.copy(activeCustomAppThemeId = id)
                preset?.typography?.applyTo(base) { fileName ->
                    preferences.resolveCustomFontByFileName(fileName)
                } ?: base
            }
        }
    }

    fun saveCustomAppTheme(preset: CustomThemePreset) {
        viewModelScope.launch {
            preferences.saveCustomTheme(preset.copy(isAppTheme = true))
            preferences.updateSettings { current ->
                val base = current.copy(activeCustomAppThemeId = preset.id)
                preset.typography?.applyTo(base) { fileName ->
                    preferences.resolveCustomFontByFileName(fileName)
                } ?: base
            }
        }
    }

    fun deleteCustomAppTheme(id: String) {
        viewModelScope.launch {
            preferences.deleteCustomTheme(id, isAppTheme = true)
        }
    }

    fun importCustomAppThemes(json: String, onResult: (Int) -> Unit) {
        viewModelScope.launch {
            val count = preferences.importCustomThemes(json, isAppTheme = true)
            onResult(count)
        }
    }

    fun setAppLanguage(language: AppLanguage) {
        viewModelScope.launch {
            preferences.updateSettings { it.copy(appLanguage = language) }
        }
    }

    fun setPageTurnDirection(direction: PageTurnDirection) {
        viewModelScope.launch {
            preferences.updateSettings { it.copy(pageTurnDirection = direction) }
        }
    }

    fun setRemoveMissingOnRescan(enabled: Boolean) {
        viewModelScope.launch {
            preferences.updateSettings { it.copy(removeMissingOnRescan = enabled) }
        }
    }

    companion object {
        fun factory(
            repository: LibraryRepository,
            preferences: ReaderPreferencesRepository,
            sftpConfigRepository: SftpConfigRepository,
            sftpSyncManager: SftpSyncManager
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return StatsViewModel(repository, preferences, sftpConfigRepository, sftpSyncManager) as T
            }
        }
    }
}
