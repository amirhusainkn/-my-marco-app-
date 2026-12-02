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
    private val prefs = appContext.getSharedPreferences("marco_speaker_prefs", Context.MODE_PRIVATE)

    private var tts: TextToSpeech? = TextToSpeech(appContext, this)
    private var isReady = false
    private var activeUtteranceId: String? = null

    // Modes: "auto", "en", "hi", "ur"
    private var preferredLanguageMode: String = prefs.getString("lang_mode", "auto") ?: "auto"

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val engine = tts
            if (engine != null) {
                engine.setSpeechRate(0.95f)
                engine.setPitch(1.0f)
                applyActiveLanguage(engine, "I am Marco sir, sabhi system active.")

                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        if (utteranceId == activeUtteranceId) {
                            mainHandler.post { onStartSpeaking() }
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == activeUtteranceId) {
                            activeUtteranceId = null
                            mainHandler.post { onDoneSpeaking() }
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId == activeUtteranceId || utteranceId == null) {
                            activeUtteranceId = null
                            mainHandler.post { onDoneSpeaking() }
                        }
                    }
                })
                isReady = true
            } else {
                isReady = false
            }
        } else {
            isReady = false
        }
        mainHandler.post { onReady() }
    }

    fun setLanguageMode(mode: String): String {
        val normalized = when (mode.trim().lowercase(Locale.ROOT)) {
            "en", "english", "angrezi" -> "en"
            "hi", "hindi" -> "hi"
            "ur", "urdu" -> "ur"
            else -> "auto"
        }
        preferredLanguageMode = normalized
        prefs.edit().putString("lang_mode", normalized).apply()

        val engine = tts
        if (isReady && engine != null) {
            try {
                engine.stop()
            } catch (_: Exception) {
            }
            activeUtteranceId = null
            applyActiveLanguage(engine, "")
        }
        return normalized
    }

    fun getLanguageMode(): String = preferredLanguageMode

    private fun isLanguageSupported(engine: TextToSpeech, locale: Locale): Boolean {
        val availability = engine.isLanguageAvailable(locale)
        return availability == TextToSpeech.LANG_AVAILABLE ||
            availability == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
            availability == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
    }

    private fun candidatesForMode(mode: String, text: String): List<Locale> {
        return when (mode) {
            "en" -> listOf(
                Locale("en", "IN"),
                Locale.US,
                Locale.UK
            )
            "hi" -> listOf(
                Locale("hi", "IN"),
                Locale("ur", "PK"),
                Locale("en", "IN")
            )
            "ur" -> listOf(
                Locale("ur", "PK"),
                Locale("ur", "IN"),
                Locale("hi", "IN"),
                Locale("en", "IN")
            )
            else -> {
                val hasUrduScript = text.any { it in '\u0600'..'\u06FF' }
                val hasHindiScript = text.any { it in '\u0900'..'\u097F' }
                when {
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
            }
        }
    }

    private fun applyActiveLanguage(engine: TextToSpeech, text: String) {
        val candidates = candidatesForMode(preferredLanguageMode, text)
        val fallback = when (preferredLanguageMode) {
            "hi" -> Locale("hi", "IN")
            "ur" -> Locale("ur", "PK")
            else -> Locale("en", "IN")
        }
        val chosen = candidates.firstOrNull { isLanguageSupported(engine, it) } ?: fallback
        engine.language = chosen
    }

    fun speak(text: String) {
        val engine = tts
        if (!isReady || engine == null) {
            mainHandler.post { onDoneSpeaking() }
            return
        }

        val cleanedText = text
            .replace("...", ", ")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (cleanedText.isEmpty()) {
            mainHandler.post { onDoneSpeaking() }
            return
        }

        try {
            engine.stop()
        } catch (_: Exception) {
        }

        applyActiveLanguage(engine, cleanedText)

        val utteranceId = "marco_speak_${System.currentTimeMillis()}"
        activeUtteranceId = utteranceId

        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
        }

        val result = engine.speak(cleanedText, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
        if (result == TextToSpeech.ERROR) {
            activeUtteranceId = null
            mainHandler.post { onDoneSpeaking() }
        }
    }

    fun shutdown() {
        activeUtteranceId = null
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        isReady = false
    }
}
