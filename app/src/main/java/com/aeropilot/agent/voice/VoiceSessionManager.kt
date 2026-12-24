package com.aeropilot.agent.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

class VoiceSessionManager(
    private val context: Context,
    private val onTranscript: (String) -> Unit
) : TextToSpeech.OnInitListener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var listening = false

    init {
        tts = TextToSpeech(context.applicationContext, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.getDefault()
            ttsReady = true
        }
    }

    fun speak(message: String) {
        if (ttsReady && message.isNotBlank()) {
            tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "aeropilot_tts")
        }
    }

    fun startListening() {
        mainHandler.post {
            if (listening || !SpeechRecognizer.isRecognitionAvailable(context)) return@post
            listening = true
            ensureRecognizer()
            beginRecognitionCycle()
        }
    }

    fun stopListening() {
        mainHandler.post {
            listening = false
            runCatching { recognizer?.cancel() }
        }
    }

    fun release() {
        mainHandler.post {
            listening = false
            runCatching { recognizer?.destroy() }
            recognizer = null
            runCatching { tts?.stop(); tts?.shutdown() }
            tts = null
        }
    }

    private fun ensureRecognizer() {
        if (recognizer != null) return
        recognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val heard = matches?.firstOrNull()?.trim().orEmpty()
                    if (heard.isNotEmpty()) {
                        onTranscript(heard)
                    }
                    scheduleRestart(350L)
                }

                override fun onError(error: Int) {
                    scheduleRestart(750L)
                }
            })
        }
    }

    private fun beginRecognitionCycle() {
        if (!listening) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching { recognizer?.startListening(intent) }
    }

    private fun scheduleRestart(delayMs: Long) {
        if (!listening) return
        mainHandler.postDelayed({ beginRecognitionCycle() }, delayMs)
    }
}
