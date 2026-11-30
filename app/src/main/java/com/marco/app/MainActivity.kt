package com.marco.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var outputText: TextView
    private lateinit var micButton: Button

    private lateinit var speaker: MarcoSpeaker
    private lateinit var features: MarcoFeatures
    private lateinit var listener: MarcoListener

    private var isListening = false
    private val micPermissionCode = 101

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        outputText = findViewById(R.id.outputText)
        micButton = findViewById(R.id.micButton)

        speaker = MarcoSpeaker(this)
        features = MarcoFeatures()
        listener = MarcoListener(
            context = this,
            onResult = { heardText ->
                runOnUiThread {
                    val reply = features.handleCommand(heardText)
                    outputText.text = reply
                    speaker.speak(reply)
                    stopMicState()
                }
            },
            onError = { errorMsg ->
                runOnUiThread {
                    statusText.text = errorMsg
                    stopMicState()
                }
            }
        )

        listener.initModel("model-en-us")
        statusText.text = "Marco is ready"

        micButton.setOnClickListener {
            if (!isListening) {
                checkMicPermissionAndListen()
            } else {
                listener.stopListening()
                stopMicState()
            }
        }
    }

    private fun checkMicPermissionAndListen() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            isListening = true
            statusText.text = "Listening..."
            listener.startListening()
        } else {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                micPermissionCode
            )
        }
    }

    private fun stopMicState() {
        isListening = false
        statusText.text = "Marco is ready"
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == micPermissionCode) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                isListening = true
                statusText.text = "Listening..."
                listener.startListening()
            } else {
                statusText.text = "Microphone permission required"
            }
        }
    }

    override fun onDestroy() {
        listener.destroy()
        speaker.shutdown()
        super.onDestroy()
    }
}
