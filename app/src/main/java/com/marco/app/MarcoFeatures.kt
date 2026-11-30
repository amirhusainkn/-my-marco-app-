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
    private val qaKey = "trained_qa_pairs"

    // जब यूज़र "याद रखो <सवाल>" बोलेगा, तो अगली बात को उसका जवाब मानकर सेव करेगा
    private var pendingQuestionToTrain: String? = null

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
            .replace(Regex("[\\p{Punct}]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun tokensOf(text: String): Set<String> {
        return normalizeText(text)
            .split(" ")
            .filter { it.isNotBlank() }
            .toSet()
    }

    private fun getStoredPhrases(): MutableList<String> {
        val raw = prefs.getString(phrasesKey, "") ?: ""
        if (raw.isBlank()) return mutableListOf()
        return raw.split("||").filter { it.isNotBlank() }.toMutableList()
    }

    private fun saveStoredPhrases(phrases: List<String>) {
        prefs.edit().putString(phrasesKey, phrases.joinToString("||")).apply()
    }

    // यदि बिल्कुल वही वाक्य पहले से जमा है तो सेव नहीं करेगा; नया या अलग होने पर सेव करेगा
    fun savePhraseIfNew(phrase: String): Boolean {
        val clean = phrase.trim()
        val normalized = normalizeText(clean)
        if (normalized.isEmpty()) return false

        val currentList = getStoredPhrases()
        val alreadyExists = currentList.any { normalizeText(it) == normalized }
        if (alreadyExists) {
            return false
        }

        currentList.add(clean)
        saveStoredPhrases(currentList)
        return true
    }

    // सवाल और जवाब की जोड़ी को लोकल मेमोरी में सेव करना
    fun trainPair(question: String, answer: String): Boolean {
        val qNorm = normalizeText(question)
        val aClean = answer.trim()
        if (qNorm.isEmpty() || aClean.isEmpty()) return false

        val existing = prefs.getStringSet(qaKey, emptySet())?.toMutableSet() ?: mutableSetOf()
        existing.removeAll { it.startsWith("$qNorm::") }
        existing.add("$qNorm::$aClean")
        prefs.edit().putStringSet(qaKey, existing).apply()
        return true
    }

    // लोकल मेमोरी से सीधा या मिलता-जुलता जवाब ढूँढना
    private fun findTrainedAnswer(normalizedInput: String): String? {
        val entries = prefs.getStringSet(qaKey, emptySet()) ?: return null
        val pairs = entries.mapNotNull { entry ->
            val sep = entry.indexOf("::")
            if (sep <= 0) return@mapNotNull null
            val q = entry.substring(0, sep)
            val a = entry.substring(sep + 2).trim()
            if (q.isNotBlank() && a.isNotBlank()) q to a else null
        }

        // 1. सीधा मेल
        pairs.firstOrNull { it.first == normalizedInput }?.let { return it.second }

        // 2. वाक्य के अंदर सेव किया हुआ सवाल मौजूद हो (जैसे "हेलो तुम कैसे हो" में "तुम कैसे हो")
        pairs.firstOrNull { normalizedInput.contains(it.first) }?.let { return it.second }

        // 3. शब्दों के मेल के आधार पर सबसे करीबी जवाब
        val inputTokens = tokensOf(normalizedInput)
        if (inputTokens.isEmpty()) return null

        var bestAnswer: String? = null
        var bestScore = 0.0

        for ((savedQ, savedA) in pairs) {
            val savedTokens = tokensOf(savedQ)
            if (savedTokens.isEmpty()) continue
            val common = inputTokens.intersect(savedTokens).size.toDouble()
            val score = common / savedTokens.size.toDouble()
            if (score >= 0.65 && score > bestScore) {
                bestScore = score
                bestAnswer = savedA
            }
        }
        return bestAnswer
    }

    fun handleCommand(rawCommand: String): String {
        val cleanInput = rawCommand.trim()
        val normalized = normalizeText(cleanInput)
        if (normalized.isEmpty()) {
            return "Sir, the answer to what you just said is not available with us right now."
        }

        // हर नई बात को लोकल मेमोरी में जांचें (सेम है तो सेव नहीं, नया/अलग है तो सेव)
        savePhraseIfNew(cleanInput)

        // यदि पिछली बार "याद रखो <सवाल>" कहा गया था, तो यह वाक्य उसका जवाब सेव कर लेगा
        val waitingQuestion = pendingQuestionToTrain
        if (waitingQuestion != null) {
            pendingQuestionToTrain = null
            trainPair(waitingQuestion, cleanInput)
            return "Trained, sir. Saved answer for '$waitingQuestion'."
        }

        // एक ही वाक्य में "train <सवाल> -> <जवाब>" या "teach <सवाल> is <जवाब>" पैटर्न
        if (normalized.startsWith("train ") && "->" in cleanInput) {
            val parts = cleanInput.removePrefix("train ").removePrefix("Train ").split("->", limit = 2)
            if (parts.size == 2) {
                val q = parts[0].trim()
                val a = parts[1].trim()
                if (q.isNotEmpty() && a.isNotEmpty()) {
                    trainPair(q, a)
                    return "Trained, sir. I will remember the answer for '$q'."
                }
            }
        }

        // दो चरणों में ट्रेनिंग शुरू करना: "remember <सवाल>" या "learn <सवाल>"
        if (normalized.startsWith("remember ") || normalized.startsWith("learn ")) {
            val targetQ = cleanInput
                .replaceFirst(Regex("^(remember|learn)\\s+", RegexOption.IGNORE_CASE), "")
                .trim()
            if (targetQ.isNotEmpty()) {
                pendingQuestionToTrain = targetQ
                return "Okay sir, what should I answer for '$targetQ'?"
            }
        }

        // 1. ट्रेन की हुई लोकल मेमोरी से जवाब ढूँढें
        val trainedReply = findTrainedAnswer(normalized)
        if (trainedReply != null) {
            return trainedReply
        }

        val online = isOnline()

        // 2. बुनियादी कमांड्स (ऑफ़लाइन व ऑनलाइन दोनों में)
        return when {
            "hello" in normalized || "hi" in normalized || "marco" in normalized -> {
                if (online) {
                    "Hello Aamir Hussain, Marco is online and ready."
                } else {
                    "Hello Aamir Hussain, Marco is offline and ready."
                }
            }

            "time" in normalized -> {
                val timeNow = SimpleDateFormat("hh:mm a", Locale.US).format(Date())
                "The current time is $timeNow."
            }

            "date" in normalized -> {
                val dateNow = SimpleDateFormat("dd MMM yyyy", Locale.US).format(Date())
                "Today's date is $dateNow."
            }

            else -> "Sir, the answer to what you just said is not available with us right now."
        }
    }
}
