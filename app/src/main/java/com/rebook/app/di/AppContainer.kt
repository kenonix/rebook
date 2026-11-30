package com.rebook.app.di

import android.content.Context
import com.rebook.app.data.local.RebookDatabase
import com.rebook.app.data.preferences.ReaderPreferencesRepository
import com.rebook.app.data.repository.LibraryRepository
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
    val ttsController: TtsController by lazy { TtsController(appContext) }
}
