package com.marco.app

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

class MarcoSpeaker(
    context: Context,
    private val onReady: () -> Unit,
    private val onStartSpeaking: () -> Unit,
    private val onDoneSpeaking: () -> Unit
) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = TextToSpeech(appContext, this)
    private var isReady = false

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            applyBestLocaleForText("I am Marco sir, sabhi system active.")
            tts?.setSpeechRate(0.95f)
            tts?.setPitch(1.0f)

            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    mainHandler.post { onStartSpeaking() }
                }

                override fun onDone(utteranceId: String?) {
                    mainHandler.post { onDoneSpeaking() }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post { onDoneSpeaking() }
                }
            })

            isReady = true
            mainHandler.post { onReady() }
        } else {
            isReady = false
            mainHandler.post { onReady() }
        }
    }

    private fun isLanguageSupported(engine: TextToSpeech, locale: Locale): Boolean {
        val availability = engine.isLanguageAvailable(locale)
        return availability == TextToSpeech.LANG_AVAILABLE ||
            availability == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
            availability == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
    }

    private fun applyBestLocaleForText(text: String) {
        val engine = tts ?: return

        val hasUrduScript = text.any { it in '\u0600'..'\u06FF' }
        val hasHindiScript = text.any { it in '\u0900'..'\u097F' }

        val candidates: List<Locale> = when {
            hasUrduScript -> listOf(
                Locale("ur", "PK"),
                Locale("ur", "IN"),
                Locale("hi", "IN"),
                Locale("en", "IN")
            )
            hasHindiScript -> listOf(
                Locale("hi", "IN"),
                Locale("ur", "PK"),
                Locale("en", "IN")
            )
            else -> listOf(
                Locale("en", "IN"),
                Locale.US,
                Locale("hi", "IN")
            )
        }

        val chosen = candidates.firstOrNull { isLanguageSupported(engine, it) } ?: Locale("en", "IN")
        engine.language = chosen
    }

    fun speak(text: String) {
        if (!isReady || tts == null) {
            mainHandler.post { onDoneSpeaking() }
            return
        }

        val chunks = text
            .split("...")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (chunks.isEmpty()) {
            mainHandler.post { onDoneSpeaking() }
            return
        }

        val engine = tts ?: return
        engine.stop()

        chunks.forEachIndexed { index, part ->
            applyBestLocaleForText(part)
            val utteranceId = "marco_line_$index"
            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
            }
            val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            engine.speak(part, queueMode, params, utteranceId)

            if (index < chunks.lastIndex) {
                val pauseId = "marco_pause_$index"
                val pauseParams = Bundle().apply {
                    putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, pauseId)
                }
                engine.playSilentUtterance(250L, TextToSpeech.QUEUE_ADD, pauseParams)
            }
        }
    }

    fun shutdown() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        isReady = false
    }
}
