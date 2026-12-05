package com.marco.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
    private lateinit var speaker: MarcoSpeaker
    private lateinit var listener: MarcoListener

    private val mainHandler = Handler(Looper.getMainLooper())
    private var welcomeSpoken = false
    private var welcomeScheduled = false
    private var isProcessingCommand = false

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        try {
            if (granted) {
                statusText.text = "Microphone active hai, sir."
                if (::listener.isInitialized && !isProcessingCommand) {
                    listener.startListening()
                }
            } else {
                statusText.text = "Microphone permission needed"
                sayAndShow("Sir, microphone permission zaroori hai taaki main aapki awaaz sun sakoon.")
            }
        } catch (e: Exception) {
            statusText.text = "Mic error: ${e.message}"
            sayAndShow("Sir, microphone shuru karne mein problem aayi hai.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        chatScrollView = findViewById(R.id.chatScrollView)
        chatContainer = findViewById(R.id.chatContainer)

        try {
            listener = MarcoListener(
                context = this,
                onStatus = { status ->
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            statusText.text = status
                        }
                    }
                },
                onResult = { heardText ->
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            val cleanText = heardText.trim()
                            if (cleanText.isNotEmpty()) {
                                processUserSpeech(cleanText)
                            } else {
                                if (!isProcessingCommand) {
                                    statusText.text = "Listening..."
                                    checkMicAndListen()
                                }
                            }
                        }
                    }
                }
            )

            speaker = MarcoSpeaker(
                context = this,
                onReady = {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed && !welcomeSpoken && !welcomeScheduled) {
                            welcomeScheduled = true
                            mainHandler.postDelayed({
                                if (!isFinishing && !isDestroyed && !welcomeSpoken) {
                                    welcomeSpoken = true
                                    try {
                                        if (::listener.isInitialized) {
                                            listener.pauseListening()
                                        }
                                    } catch (_: Exception) {
                                    }
                                    val welcome = "Sir, I'm Marco. Sabhi system active hain."
                                    sayAndShow(welcome)
                                }
                            }, 1000L)
                        }
                    }
                },
                onStartSpeaking = {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            try {
                                if (::listener.isInitialized) {
                                    listener.pauseListening()
                                }
                            } catch (_: Exception) {
                            }
                            statusText.text = "Marco is speaking..."
                        }
                    }
                },
                onDoneSpeaking = {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            mainHandler.postDelayed({
                                if (!isFinishing && !isDestroyed && !isProcessingCommand) {
                                    checkMicAndListen()
                                }
                            }, 350L)
                        }
                    }
                }
            )

            checkMicAndListen()
        } catch (e: Exception) {
            statusText.text = "Startup issue: ${e.message}"
            addChatBubble("Startup error: ${e.localizedMessage ?: e.message}", isUser = false)
        }
    }

    private fun sayAndShow(message: String) {
        if (isFinishing || isDestroyed) return

        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            try {
                if (::listener.isInitialized) {
                    listener.pauseListening()
                }
            } catch (_: Exception) {
            }

            addChatBubble(message, isUser = false)

            try {
                if (::speaker.isInitialized) {
                    speaker.speak(message)
                } else {
                    isProcessingCommand = false
                    checkMicAndListen()
                }
            } catch (_: Exception) {
                isProcessingCommand = false
                checkMicAndListen()
            }
        }
    }

    private fun checkMicAndListen() {
        if (isFinishing || isDestroyed) return
        try {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            if (granted) {
                if (::listener.isInitialized && !isProcessingCommand) {
                    listener.startListening()
                }
            } else {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        } catch (e: Exception) {
            statusText.text = "Mic check error: ${e.message}"
        }
    }

    private fun processUserSpeech(userText: String) {
        if (isProcessingCommand) return
        isProcessingCommand = true

        try {
            if (::listener.isInitialized) {
                listener.pauseListening()
            }
            addChatBubble(userText, isUser = true)
            statusText.text = "Checking local memory..."

            val reply = try {
                val rawReply = handleMarcoFeatureInput(this, userText)?.trim().orEmpty()
                if (rawReply.isEmpty()) {
                    "Sir, is command ka koi jawab nahi mila."
                } else {
                    rawReply
                }
            } catch (_: SecurityException) {
                "Sir, offline memory access mein permission issue aaya hai."
            } catch (e: Exception) {
                "Reply error: ${e.localizedMessage ?: e.message}"
            }

            isProcessingCommand = false
            sayAndShow(reply)
        } catch (e: Exception) {
            isProcessingCommand = false
            statusText.text = "Reply error: ${e.message}"
            checkMicAndListen()
        }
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
        isProcessingCommand = true
        mainHandler.removeCallbacksAndMessages(null)
        try {
            if (::listener.isInitialized) {
                listener.destroy()
            }
        } catch (_: Exception) {
        }
        try {
            if (::speaker.isInitialized) {
                speaker.shutdown()
            }
        } catch (_: Exception) {
        }
        super.onDestroy()
    }
}
