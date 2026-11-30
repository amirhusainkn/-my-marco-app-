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

    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = TextToSpeech(context.applicationContext, this)
    private var isReady = false

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("en", "IN")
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

    fun speak(text: String) {
        if (!isReady || tts == null) {
            onDoneSpeaking()
            return
        }
        onStartSpeaking()
        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "marco_line")
        }
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, "marco_line")
    }

    fun shutdown() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
    }
}
