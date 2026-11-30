package com.rebook.app.reader

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

data class TtsState(
    val isReady: Boolean = false,
    val isSpeaking: Boolean = false,
    val currentParagraphIndex: Int = -1,
    val sleepTimerMinutesRemaining: Int? = null
)

class TtsController(context: Context) {

    private var tts: TextToSpeech? = null
    private val _state = MutableStateFlow(TtsState())
    val state: StateFlow<TtsState> = _state.asStateFlow()

    private var onParagraphFinished: ((Int) -> Unit)? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.getDefault()
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        val idx = utteranceId?.toIntOrNull() ?: -1
                        _state.value = _state.value.copy(isSpeaking = true, currentParagraphIndex = idx)
                    }

                    override fun onDone(utteranceId: String?) {
                        val idx = utteranceId?.toIntOrNull() ?: -1
                        onParagraphFinished?.invoke(idx)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _state.value = _state.value.copy(isSpeaking = false)
                    }
                })
                _state.value = _state.value.copy(isReady = true)
            }
        }
    }

    fun configure(rate: Float, pitch: Float) {
        tts?.setSpeechRate(rate.coerceIn(0.5f, 2.5f))
        tts?.setPitch(pitch.coerceIn(0.5f, 2.0f))
    }

    fun speakParagraph(
        text: String,
        paragraphIndex: Int,
        rate: Float,
        pitch: Float,
        onFinished: (Int) -> Unit
    ) {
        if (!_state.value.isReady) return
        onParagraphFinished = onFinished
        val locale = if (text.any { it in '\uAC00'..'\uD7A3' }) Locale.KOREAN else Locale.US
        tts?.language = locale
        configure(rate, pitch)
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, paragraphIndex.toString())
        _state.value = _state.value.copy(isSpeaking = true, currentParagraphIndex = paragraphIndex)
    }

    fun stop() {
        onParagraphFinished = null
        tts?.stop()
        _state.value = _state.value.copy(isSpeaking = false, currentParagraphIndex = -1)
    }

    fun updateSleepTimerDisplay(minutesRemaining: Int?) {
        _state.value = _state.value.copy(sleepTimerMinutesRemaining = minutesRemaining)
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
    }
}
