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

    private var trainingStage: String = "NONE"
    private var pendingQuestion: String? = null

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

    fun trainQuestionAnswer(question: String, answer: String): Boolean {
        val qNorm = normalizeText(question)
        val aClean = answer.trim()
        if (qNorm.isEmpty() || aClean.isEmpty()) return false

        val existing = prefs.getStringSet(qaKey, emptySet())?.toMutableSet() ?: mutableSetOf()
        existing.removeAll { it.startsWith("$qNorm::") }
        existing.add("$qNorm::$aClean")
        prefs.edit().putStringSet(qaKey, existing).apply()
        return true
    }

    private fun findTrainedAnswer(normalizedInput: String): String? {
        val entries = prefs.getStringSet(qaKey, emptySet()) ?: return null
        val pairs = entries.mapNotNull { entry ->
            val sep = entry.indexOf("::")
            if (sep <= 0) return@mapNotNull null
            val q = entry.substring(0, sep)
            val a = entry.substring(sep + 2).trim()
            if (q.isNotBlank() && a.isNotBlank()) q to a else null
        }

        pairs.firstOrNull { it.first == normalizedInput }?.let { return it.second }
        pairs.firstOrNull { normalizedInput.contains(it.first) }?.let { return it.second }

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

    // बाद में कभी भी "<सवाल> का उत्तर है <जवाब>" बोलकर उत्तर जोड़ने की जाँच
    private fun parseLateAnswer(raw: String): Pair<String, String>? {
        val regex = Regex(
            pattern = "^(?:marco[,\\s]+|marko[,\\s]+)?(.+?)\\s+(?:ka uttar hai|ka jawab hai|ka answer hai)\\s+(.+)$",
            options = setOf(RegexOption.IGNORE_CASE)
        )
        val match = regex.find(raw.trim()) ?: return null
        val q = match.groupValues[1].trim()
        val a = match.groupValues[2].trim()
        if (q.isEmpty() || a.isEmpty()) return null
        return q to a
    }

    private fun isQuestionPrompt(norm: String): Boolean {
        val triggers = listOf(
            "marco yeh tumhare liye sawal hai",
            "marco yeh sawal hai",
            "marco yeh sawal hai yaad rakhna",
            "marco yeh sawal hai yaad rakho",
            "marco yeh tumhare liye sawal hai yaad rakhna",
            "marco yeh tumhare liye sawal hai yaad rakho",
            "marco yeh yaad rakho",
            "marco yeh yaad rakhna",
            "yeh tumhare liye sawal hai",
            "yeh sawal hai",
            "marko yeh tumhare liye sawal hai",
            "marko yeh sawal hai",
            "marko yeh sawal hai yaad rakhna",
            "marko yeh sawal hai yaad rakho",
            "marko yeh tumhare liye sawal hai yaad rakhna",
            "marko yeh tumhare liye sawal hai yaad rakho",
            "marko yeh yaad rakho",
            "marko yeh yaad rakhna"
        )
        return triggers.any { norm == it || norm.startsWith("$it ") }
    }

    fun handleCommand(rawCommand: String): String {
        val cleanInput = rawCommand.trim()
        val normalized = normalizeText(cleanInput)
        if (normalized.isEmpty()) {
            return "Sir, the answer to what you just said is not available with us right now."
        }

        // बाद में कभी भी उत्तर जोड़ने का तरीका: "<सवाल> का उत्तर है <जवाब>"
        val lateAnswer = parseLateAnswer(cleanInput)
        if (lateAnswer != null) {
            val (targetQ, targetA) = lateAnswer
            savePhraseIfNew(targetQ)
            savePhraseIfNew(targetA)
            trainQuestionAnswer(targetQ, targetA)
            return "Yes sir, done. I will remember this answer for your question."
        }

        // उसी वक़्त अगली बारी में उत्तर बोलने पर
        if (trainingStage == "WAITING_ANSWER" && pendingQuestion != null) {
            val q = pendingQuestion!!
            pendingQuestion = null
            trainingStage = "NONE"
            trainQuestionAnswer(q, cleanInput)
            savePhraseIfNew(cleanInput)
            return "Yes sir, done. I will remember this answer for your question."
        }

        // सवाल सेव करने की बारी
        if (trainingStage == "WAITING_QUESTION") {
            if (isQuestionPrompt(normalized)) {
                return "Yes sir, done. I will remember this as a question."
            }
            pendingQuestion = cleanInput
            trainingStage = "WAITING_ANSWER"
            savePhraseIfNew(cleanInput)
            trainQuestionAnswer(cleanInput, cleanInput)
            return "Yes sir, done. I will remember this as a question."
        }

        // ट्रेनिंग शुरू करने वाले वाक्य
        if (isQuestionPrompt(normalized)) {
            trainingStage = "WAITING_QUESTION"
            pendingQuestion = null
            return "Yes sir, please tell me the question."
        }

        savePhraseIfNew(cleanInput)

        val trainedReply = findTrainedAnswer(normalized)
        if (trainedReply != null) {
            return trainedReply
        }

        val online = isOnline()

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
