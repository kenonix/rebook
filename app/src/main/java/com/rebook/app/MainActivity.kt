package com.rebook.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rebook.app.domain.model.ReaderSettings
import com.rebook.app.ui.navigation.RebookNavHost
import com.rebook.app.ui.theme.RebookTheme

class MainActivity : ComponentActivity() {

    private var volumeKeyHandler: ((isVolumeDown: Boolean) -> Boolean)? = null
    private val incomingUriState = mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleViewIntent(intent)

        val container = (application as RebookApplication).container

        setContent {
            val settings by container.preferencesRepository.settingsFlow.collectAsStateWithLifecycle(
                initialValue = ReaderSettings()
            )
            val customAppThemes by container.preferencesRepository.customAppThemesFlow.collectAsStateWithLifecycle(
                initialValue = emptyList()
            )
            val activeCustomTheme = customAppThemes.firstOrNull { it.id == settings.activeCustomAppThemeId }
            RebookTheme(
                appThemeMode = settings.appThemeMode,
                customAppTheme = activeCustomTheme
            ) {
                RebookNavHost(
                    container = container,
                    incomingUri = incomingUriState.value,
                    onIncomingUriConsumed = { incomingUriState.value = null },
                    registerVolumeKeyHandler = { handler -> volumeKeyHandler = handler }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleViewIntent(intent)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handler = volumeKeyHandler
        if (handler != null && event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> if (handler(true)) return true
                KeyEvent.KEYCODE_VOLUME_UP -> if (handler(false)) return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleViewIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { uri ->
                incomingUriState.value = uri
            }
        }
    }
}
