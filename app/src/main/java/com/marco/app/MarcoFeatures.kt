package com.marco.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MarcoFeatures(private val context: Context) {

    private val prefs = context.getSharedPreferences("marco_local_memory", Context.MODE_PRIVATE)
    private val phrasesKey = "stored_phrases"
    private val answersKey = "stored_answers"

    fun isOnline(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun normalizeText(text: String): String {
        return text.trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
    }

    private fun getStoredPhrases(): MutableList<String> {
        val raw = prefs.getString(phrasesKey, "") ?: ""
        if (raw.isBlank()) return mutableListOf()
        return raw.split("||").filter { it.isNotBlank() }.toMutableList()
    }

    private fun saveStoredPhrases(phrases: List<String>) {
        prefs.edit().putString(phrasesKey, phrases.joinToString("||")).apply()
    }

    // यदि पहले से वही वाक्य जमा है तो सेव नहीं करेगा; नया या अलग वाक्य होने पर सेव करेगा
    fun savePhraseIfNew(phrase: String): Boolean {
        val clean = phrase.trim()
        val normalized = normalizeText(clean)
        if (normalized.isEmpty()) return false

        val currentList = getStoredPhrases()
        val alreadySaved = currentList.any { normalizeText(it) == normalized }
        if (alreadySaved) {
            return false
        }

        currentList.add(clean)
        saveStoredPhrases(currentList)
        return true
    }

    // किसी वाक्य के लिए लोकल मेमोरी में जवाब सेव करने के लिए
    fun saveAnswer(phrase: String, answer: String) {
        val key = normalizeText(phrase)
        if (key.isEmpty() || answer.isBlank()) return
        val set = prefs.getStringSet(answersKey, emptySet())?.toMutableSet() ?: mutableSetOf()
        set.removeAll { it.startsWith("$key::") }
        set.add("$key::${answer.trim()}")
        prefs.edit().putStringSet(answersKey, set).apply()
    }

    private fun getSavedAnswer(normalizedPhrase: String): String? {
        val set = prefs.getStringSet(answersKey, emptySet()) ?: return null
        val item = set.firstOrNull { it.startsWith("$normalizedPhrase::") } ?: return null
        return item.substringAfter("::", missingDelimiterValue = "").ifBlank { null }
    }

    fun handleCommand(rawCommand: String): String {
        val cleanCommand = rawCommand.trim()
        val command = normalizeText(cleanCommand)
        if (command.isEmpty()) {
            return "Sir, the answer to what you just said is not available with us right now."
        }

        // हर नई बात को लोकल मेमोरी में जांचें (सेम है तो सेव नहीं, नया/अलग है तो सेव)
        savePhraseIfNew(cleanCommand)

        // पहले लोकल मेमोरी में सेव किया हुआ जवाब जांचें
        val savedReply = getSavedAnswer(command)
        if (savedReply != null) {
            return savedReply
        }

        val online = isOnline()

        return when {
            "hello" in command || "hi" in command || "marco" in command -> {
                if (online) {
                    "Hello Aamir Hussain, Marco is online and ready."
                } else {
                    "Hello Aamir Hussain, Marco is offline and ready."
                }
            }

            "time" in command -> {
                val timeNow = SimpleDateFormat("hh:mm a", Locale.US).format(Date())
                "The current time is $timeNow."
            }

            "date" in command -> {
                val dateNow = SimpleDateFormat("dd MMM yyyy", Locale.US).format(Date())
                "Today's date is $dateNow."
            }

            else -> "Sir, the answer to what you just said is not available with us right now."
        }
    }
}
