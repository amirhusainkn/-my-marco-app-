package com.marco.app

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MarcoFeatures {

    fun handleCommand(rawCommand: String): String {
        val command = rawCommand.trim().lowercase(Locale.US)
        if (command.isEmpty()) {
            return "I did not catch that."
        }

        return when {
            "hello" in command || "hi" in command || "marco" in command ->
                "Hello Aamir Hussain, Marco is online and ready."

            "time" in command -> {
                val timeNow = SimpleDateFormat("hh:mm a", Locale.US).format(Date())
                "The current time is $timeNow."
            }

            "date" in command -> {
                val dateNow = SimpleDateFormat("dd MMMM yyyy", Locale.US).format(Date())
                "Today's date is $dateNow."
            }

            else -> "You said: $rawCommand"
        }
    }
}

