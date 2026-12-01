package com.marco.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var chatScrollView: ScrollView
    private lateinit var chatContainer: LinearLayout
    private lateinit var features: MarcoFeatures
    private lateinit var speaker: MarcoSpeaker
    private lateinit var listener: MarcoListener

    private var welcomeSpoken = false

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            listener.startListening()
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

        listener = MarcoListener(
            context = this,
            onStatus = { status ->
                runOnUiThread { statusText.text = status }
            },
            onResult = { heardText ->
                runOnUiThread {
                    if (heardText.isNotBlank()) {
                        processUserSpeech(heardText)
                    }
                }
            }
        )

        speaker = MarcoSpeaker(
            context = this,
            onReady = {
                runOnUiThread {
                    if (!welcomeSpoken) {
                        welcomeSpoken = true
                        listener.pauseListening()
                        val modeLabel = if (features.isOnline()) "online" else "offline"
                        val welcome = "Hello Aamir Hussain, Marco is $modeLabel and ready."
                        addChatBubble(welcome, isUser = false)
                        speaker.speak(welcome)
                    }
                }
            },
            onStartSpeaking = {
                runOnUiThread {
                    listener.pauseListening()
                    statusText.text = "Marco is speaking..."
                }
            },
            onDoneSpeaking = {
                runOnUiThread {
                    checkMicAndListen()
                }
            }
        )
    }

    private fun checkMicAndListen() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            listener.startListening()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun processUserSpeech(userText: String) {
        listener.pauseListening()
        addChatBubble(userText, isUser = true)
        statusText.text = "Checking local memory..."
        val reply = features.handleCommand(userText)
        addChatBubble(reply, isUser = false)
        speaker.speak(reply)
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
        listener.destroy()
        speaker.shutdown()
        super.onDestroy()
    }
}
