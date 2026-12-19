package com.rebook.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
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

    companion object {
        @Volatile
        var lastSamsungPenActionMs: Long = 0L
    }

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

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // Samsung One UI sends custom action codes 211..214 (ACTION_PEN_DOWN/UP/MOVE/CANCEL)
        // when touching/dragging while holding the S-Pen side button. Compose's AndroidComposeView
        // ignores unknown action codes, so remap them to standard touch actions here.
        val mappedAction = when (ev.action) {
            211 -> MotionEvent.ACTION_DOWN
            212 -> MotionEvent.ACTION_UP
            213 -> MotionEvent.ACTION_MOVE
            214 -> MotionEvent.ACTION_CANCEL
            else -> -1
        }
        if (mappedAction != -1) {
            if (ev.action == 211 || ev.action == 213) {
                lastSamsungPenActionMs = SystemClock.uptimeMillis()
            } else {
                lastSamsungPenActionMs = 0L
            }
            val copy = MotionEvent.obtain(ev)
            copy.action = mappedAction
            val handled = super.dispatchTouchEvent(copy)
            copy.recycle()
            return handled
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            // Standard ACTION_DOWN (not 211) -> clear any previous Samsung pen-button latch immediately
            lastSamsungPenActionMs = 0L
        }
        return super.dispatchTouchEvent(ev)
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
