package com.rebook.app

import android.app.Application
import com.rebook.app.di.AppContainer

class RebookApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
