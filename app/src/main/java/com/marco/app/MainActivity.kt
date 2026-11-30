package com.marco.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var statusText: TextView
    private lateinit var chatScrollView: ScrollView
    private lateinit var chatContainer: LinearLayout
    private lateinit var features: MarcoFeatures

    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startListeningTurn()
        } else {
            statusText.text = "Microphone permission needed"
            addChatBubble("Sir, please allow microphone permission so I can listen.", isUser = false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        chatScrollView = findViewById(R.id.chatScrollView)
        chatContainer = findViewById(R.id.chatContainer)
        features = MarcoFeatures(this)

        tts = TextToSpeech(this, this)
        setupSpeechRecognizer()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("en", "IN")
            isTtsReady = true
            val welcome = "Hello Aamir Hussain, Marco is ready."
            addChatBubble(welcome, isUser = false)
            speakAndThenListen(welcome)
        } else {
            statusText.text = "Marco is listening"
            checkMicAndListen()
        }
    }

    private fun setupSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            statusText.text = "Voice recognizer unavailable"
            return
        }
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    statusText.text = "Listening to you..."
                }

                override fun onBeginningOfSpeech() {
                    statusText.text = "Hearing..."
                }

                override fun onRmsChanged(rmsdB: Float) {}

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    isListening = false
                    statusText.text = "Thinking..."
                }

                override fun onError(error: Int) {
                    isListening = false
                    statusText.text = "Listening to you..."
                    chatContainer.postDelayed({ startListeningTurn() }, 700)
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val heardText = matches?.firstOrNull()?.trim().orEmpty()
                    if (heardText.isNotEmpty()) {
                        processUserSpeech(heardText)
                    } else {
                        startListeningTurn()
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {}

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun checkMicAndListen() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            startListeningTurn()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startListeningTurn() {
        if (isListening || speechRecognizer == null) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        try {
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            statusText.text = "Ready"
        }
    }

    private fun processUserSpeech(userText: String) {
        addChatBubble(userText, isUser = true)
        statusText.text = "Marco is replying..."
        val reply = features.handleCommand(userText)
        addChatBubble(reply, isUser = false)
        speakAndThenListen(reply)
    }

    private fun speakAndThenListen(text: String) {
        if (!isTtsReady || tts == null) {
            checkMicAndListen()
            return
        }
        statusText.text = "Marco is speaking..."
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "marco_utterance_id")
        // बोलने के बाद सुनने की बारी को सुचारू रूप से वापस माइक पर लाने के लिए छोटा अंतराल
        val delayMs = (text.length * 65L).coerceIn(1200L, 6000L)
        chatContainer.postDelayed({
            checkMicAndListen()
        }, delayMs)
    }

    private fun addChatBubble(message: String, isUser: Boolean) {
        val bubble = TextView(this).apply {
            text = message
            textSize = 15f
            setPadding(32, 22, 32, 22)
            maxWidth = (resources.displayMetrics.widthPixels * 0.78).toInt()

            val bg = GradientDrawable().apply {
                cornerRadius = 32f
                setColor(
                    if (isUser) Color.parseColor("#1D4ED8")
                    else Color.parseColor("#0F766E")
                )
            }
            background = bg
            setTextColor(Color.WHITE)

            alpha = 0f
            translationY = 28f
        }

        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = 14
            gravity = if (isUser) Gravity.END else Gravity.START
        }

        bubble.layoutParams = params
        chatContainer.addView(bubble)

        bubble.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(260)
            .start()

        chatScrollView.post {
            chatScrollView.fullScroll(ScrollView.FOCUS_DOWN)
        }
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
