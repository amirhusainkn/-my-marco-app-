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
    private var isShutdown = false
    private var pendingText: String? = null
    private var speechSessionCounter = 0
    private var activeSessionId = 0

    init {
        tts = TextToSpeech(appContext) { status ->
            if (isShutdown) return@TextToSpeech

            if (status == TextToSpeech.SUCCESS) {
                isReady = true
                applyBestLocaleForText("सर, टाइम देखा जा रहा है।")
                tts?.setSpeechRate(0.95f)
                tts?.setPitch(1.0f)

                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        if (isShutdown || utteranceId == null) return
                        val parsed = parseUtteranceId(utteranceId) ?: return
                        if (parsed.sessionId == activeSessionId && parsed.isFirstChunk) {
                            mainHandler.post {
                                if (!isShutdown && parsed.sessionId == activeSessionId) {
                                    onStartSpeaking?.invoke()
                                }
                            }
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        if (isShutdown || utteranceId == null) return
                        val parsed = parseUtteranceId(utteranceId) ?: return
                        if (parsed.sessionId == activeSessionId && parsed.isLastChunk) {
                            mainHandler.post {
                                if (!isShutdown && parsed.sessionId == activeSessionId) {
                                    onDoneSpeaking?.invoke()
                                }
                            }
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (isShutdown || utteranceId == null) return
                        val parsed = parseUtteranceId(utteranceId) ?: return
                        if (parsed.sessionId == activeSessionId && parsed.isLastChunk) {
                            mainHandler.post {
                                if (!isShutdown && parsed.sessionId == activeSessionId) {
                                    onDoneSpeaking?.invoke()
                                }
                            }
                        }
                    }
                })

                mainHandler.post {
                    if (!isShutdown) {
                        onReady?.invoke()
                    }
                }

                val queued = pendingText
                pendingText = null
                if (!queued.isNullOrBlank()) {
                    speak(queued)
                }
            } else {
                isReady = false
                mainHandler.post {
                    if (!isShutdown) {
                        onDoneSpeaking?.invoke()
                    }
                }
            }
        }
    }

    private data class UtteranceInfo(
        val sessionId: Int,
        val isFirstChunk: Boolean,
        val isLastChunk: Boolean
    )

    private fun parseUtteranceId(id: String): UtteranceInfo? {
        val parts = id.split("_")
        if (parts.size < 4 || parts[0] != "marco" || parts[1] != "speech") return null
        val sessionId = parts[2].toIntOrNull() ?: return null
        val flags = parts[3]
        return UtteranceInfo(
            sessionId = sessionId,
            isFirstChunk = flags.contains("F"),
            isLastChunk = flags.contains("L")
        )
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
        try {
            tts?.language = chosen
        } catch (_: Exception) {
            tts?.language = Locale.getDefault()
        }
    }

    fun speak(text: String) {
        if (isShutdown) return

        val clean = text.trim()
        if (clean.isEmpty()) {
            mainHandler.post {
                if (!isShutdown) {
                    onDoneSpeaking?.invoke()
                }
            }
            return
        }

        if (!isReady || tts == null) {
            pendingText = clean
            return
        }

        val chunks = clean.split("...").map { it.trim() }.filter { it.isNotEmpty() }
        if (chunks.isEmpty()) {
            mainHandler.post {
                if (!isShutdown) {
                    onDoneSpeaking?.invoke()
                }
            }
            return
        }

        val sessionId = ++speechSessionCounter
        activeSessionId = sessionId

        try {
            tts?.stop()
        } catch (_: Exception) {
        }

        chunks.forEachIndexed { index, chunk ->
            applyBestLocaleForText(chunk)
            val isFirst = index == 0
            val isLast = index == chunks.lastIndex
            val flagTag = buildString {
                if (isFirst) append("F")
                if (isLast) append("L")
                if (isEmpty()) append("M")
            }
            val utteranceId = "marco_speech_${sessionId}_${flagTag}_${index}"
            val queueMode = if (isFirst) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            tts?.speak(chunk, queueMode, null, utteranceId)

            if (!isLast) {
                playSilentUtterance(250L, "marco_pause_${sessionId}_$index")
            }
        }
    }

    private fun playSilentUtterance(durationMs: Long, utteranceId: String) {
        try {
            tts?.playSilentUtterance(durationMs, TextToSpeech.QUEUE_ADD, utteranceId)
        } catch (_: Exception) {
        }
    }

    fun stop() {
        activeSessionId = ++speechSessionCounter
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
    }

    fun shutdown() {
        isShutdown = true
        activeSessionId = ++speechSessionCounter
        pendingText = null
        mainHandler.removeCallbacksAndMessages(null)
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        } finally {
            tts = null
            isReady = false
        }
    }
}
