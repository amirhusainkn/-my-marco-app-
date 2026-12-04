package com.marco.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

class MarcoSpeaker(
    context: Context,
    private val onReady: (() -> Unit)? = null,
    private val onStartSpeaking: (() -> Unit)? = null,
    private val onDoneSpeaking: (() -> Unit)? = null
) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var isReady = false
    private var pendingText: String? = null
    private var utteranceCounter = 0

    init {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                isReady = true
                applyBestLocaleForText("I am Marco sir, sabhi system active.")
                tts?.setSpeechRate(0.95f)
                tts?.setPitch(1.0f)

                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        if (utteranceId?.startsWith("marco_speech_") == true) {
                            mainHandler.post { onStartSpeaking?.invoke() }
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId?.startsWith("marco_speech_") == true) {
                            mainHandler.post { onDoneSpeaking?.invoke() }
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId?.startsWith("marco_speech_") == true) {
                            mainHandler.post { onDoneSpeaking?.invoke() }
                        }
                    }
                })

                mainHandler.post { onReady?.invoke() }

                val queued = pendingText
                pendingText = null
                if (!queued.isNullOrBlank()) {
                    speak(queued)
                }
            } else {
                isReady = false
                mainHandler.post { onDoneSpeaking?.invoke() }
            }
        }
    }

    private fun isLanguageSupported(locale: Locale): Boolean {
        val engine = tts ?: return false
        val availability = engine.isLanguageAvailable(locale)
        return availability == TextToSpeech.LANG_AVAILABLE ||
            availability == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
            availability == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
    }

    private fun applyBestLocaleForText(text: String) {
        val hasArabicOrUrduScript = text.any { it in '\u0600'..'\u06FF' }
        val hasDevanagariScript = text.any { it in '\u0900'..'\u097F' }

        val candidates = when {
            hasArabicOrUrduScript -> listOf(
                Locale("ur", "PK"),
                Locale("ur", "IN"),
                Locale("ur"),
                Locale("hi", "IN"),
                Locale("en", "IN")
            )
            hasDevanagariScript -> listOf(
                Locale("hi", "IN"),
                Locale("hi"),
                Locale("en", "IN"),
                Locale.getDefault()
            )
            else -> listOf(
                Locale("en", "IN"),
                Locale("hi", "IN"),
                Locale.getDefault()
            )
        }

        val chosen = candidates.firstOrNull { isLanguageSupported(it) } ?: Locale.getDefault()
        tts?.language = chosen
    }

    fun speak(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            mainHandler.post { onDoneSpeaking?.invoke() }
            return
        }

        if (!isReady || tts == null) {
            pendingText = clean
            return
        }

        val chunks = clean.split("...").map { it.trim() }.filter { it.isNotEmpty() }
        if (chunks.isEmpty()) {
            mainHandler.post { onDoneSpeaking?.invoke() }
            return
        }

        tts?.stop()

        chunks.forEachIndexed { index, chunk ->
            applyBestLocaleForText(chunk)
            val utteranceId = "marco_speech_${++utteranceCounter}_$index"
            val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            tts?.speak(chunk, queueMode, null, utteranceId)

            if (index < chunks.lastIndex) {
                playSilentUtterance(250L, "${utteranceId}_pause")
            }
        }
    }

    private fun playSilentUtterance(durationMs: Long, utteranceId: String) {
        tts?.playSilentUtterance(durationMs, TextToSpeech.QUEUE_ADD, utteranceId)
    }

    fun stop() {
        tts?.stop()
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        isReady = false
    }
}
