package com.rebook.app.di

import android.content.Context
import com.rebook.app.data.local.RebookDatabase
import com.rebook.app.data.preferences.ReaderPreferencesRepository
import com.rebook.app.data.repository.LibraryRepository
import com.rebook.app.data.sync.BookIntegrityChecker
import com.rebook.app.data.sync.SftpConfigRepository
import com.rebook.app.data.sync.SftpSyncManager
import com.rebook.app.reader.TtsController

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val database: RebookDatabase = RebookDatabase.getInstance(appContext)

    val preferencesRepository: ReaderPreferencesRepository = ReaderPreferencesRepository(appContext)
    val libraryRepository: LibraryRepository = LibraryRepository(
        context = appContext,
        bookDao = database.bookDao(),
        annotationDao = database.annotationDao(),
        sessionDao = database.readingSessionDao()
    )
    val sftpConfigRepository: SftpConfigRepository = SftpConfigRepository(appContext)
    val sftpSyncManager: SftpSyncManager = SftpSyncManager(
        context = appContext,
        libraryRepository = libraryRepository,
        configRepository = sftpConfigRepository,
        syncBaselineDao = database.syncBaselineDao(),
        preferencesRepository = preferencesRepository
    )
    val bookIntegrityChecker: BookIntegrityChecker = BookIntegrityChecker(
        context = appContext,
        libraryRepository = libraryRepository,
        sftpConfigRepository = sftpConfigRepository,
        preferencesRepository = preferencesRepository
    )
    val ttsController: TtsController by lazy { TtsController(appContext) }

    init {
        // Automatically sync reading sessions, daily reading goal & reader typography settings over SFTP whenever updated
        libraryRepository.onReadingSessionRecorded = {
            sftpSyncManager.scheduleAutoActivitySync()
        }
        preferencesRepository.onDailyGoalUpdated = {
            sftpSyncManager.scheduleAutoActivitySync()
        }
        preferencesRepository.onReaderSettingsUpdated = {
            sftpSyncManager.scheduleAutoActivitySync()
        }
    }
}
