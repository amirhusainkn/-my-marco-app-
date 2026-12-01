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
    private var lastSavedPair: Pair<String, String>? = null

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
        lastSavedPair = question.trim() to aClean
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

    // "<सवाल> का उत्तर है <जवाब>" बोलकर उत्तर जोड़ने की जाँच
    private fun parseLateAnswer(raw: String): Pair<String, String>? {
        val regex = Regex(
            pattern = "^(?:marco[,\\s]+|marko[,\\s]+|मार्को[,\\s]+)?(.+?)\\s+(?:ka uttar hai|ka jawab hai|ka answer hai|का उत्तर है|का जवाब है|का उत्तर यह है कि|का जवाब यह है कि)\\s+(.+)$",
            options = setOf(RegexOption.IGNORE_CASE)
        )
        val match = regex.find(raw.trim()) ?: return null
        val q = match.groupValues[1].trim()
        val a = match.groupValues[2].trim()
        if (q.isEmpty() || a.isEmpty()) return null
        return q to a
    }

    private fun buildSavedConfirmationReply(question: String, answer: String): String {
        return "जी सर... मैंने इस उत्तर को सेव कर लिया है... और इसका प्रश्न भी सेव कर लिया है... अगर चाहें तो मैं आपको उत्तर बता के और प्रश्न बता के... सुना सकता हूँ... प्रश्न है... $question... और उत्तर है... $answer..."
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
            "marko yeh yaad rakhna",
            "मार्को यह तुम्हारे लिए सवाल है",
            "मार्को यह सवाल है",
            "यह तुम्हारे लिए सवाल है"
        )
        return triggers.any { norm == it || norm.startsWith("$it ") }
    }

    private fun looksLikeQuestion(cleanInput: String, normalized: String): Boolean {
        if (cleanInput.endsWith("?") || cleanInput.endsWith("？")) return true
        val questionWords = setOf(
            "kya", "kaun", "kahan", "kab", "kaise", "kyun", "kyon",
            "क्या", "कौन", "कहाँ", "कब", "कैसे", "क्यों"
        )
        return tokensOf(normalized).any { it in questionWords }
    }

    private fun handleMarcoSelfRules(normalized: String, online: Boolean): String? {
        val isMarcoHowAreYou = ("kaise ho" in normalized || "kaise hain" in normalized ||
            "kaisa hai" in normalized || "कैसे हो" in normalized || "कैसे हैं" in normalized) &&
            ("marco" in normalized || "marko" in normalized || "मार्को" in normalized ||
                "tum" in normalized || "aap" in normalized || "तुम" in normalized || "आप" in normalized)

        if (isMarcoHowAreYou) {
            return "मैं ठीक हूँ सर... बताइए... कैसे मदद करूँ..."
        }

        if ("hello" in normalized || "hi" in normalized || "marco" in normalized ||
            "marko" in normalized || "मार्को" in normalized) {
            return if (online) {
                "Hello Aamir Hussain... Marco is online and ready..."
            } else {
                "Hello Aamir Hussain... Marco is offline and ready..."
            }
        }

        return null
    }

    fun handleCommand(rawCommand: String): String {
        val cleanInput = rawCommand.trim()
        val normalized = normalizeText(cleanInput)
        if (normalized.isEmpty()) {
            return "सर... इसका उत्तर क्या है?... मुझे नहीं मिल रहा है... क्या आप इसका उत्तर बता सकते हैं?"
        }

        // अगर पिछली बार सेव हुए जोड़े को सुनाने की बात हो
        if (lastSavedPair != null &&
            ("सुना" in normalized || "बताओ" in normalized || "sunao" in normalized || "batao" in normalized) &&
            ("प्रश्न" in normalized || "उत्तर" in normalized || "sawal" in normalized || "jawab" in normalized || "uttar" in normalized)
        ) {
            val (q, a) = lastSavedPair!!
            return "जी सर... प्रश्न है... $q... और उत्तर है... $a..."
        }

        // 1. "<सवाल> का उत्तर है <जवाब>" बोलकर उत्तर जोड़ने का तरीका
        val lateAnswer = parseLateAnswer(cleanInput)
        if (lateAnswer != null) {
            val (targetQ, targetA) = lateAnswer
            savePhraseIfNew(targetQ)
            savePhraseIfNew(targetA)
            trainQuestionAnswer(targetQ, targetA)
            return buildSavedConfirmationReply(targetQ, targetA)
        }

        // 2. जब मार्को ने पूछा हो "सर... इसका उत्तर क्या है?..." और अगली बारी में उत्तर मिले
        if (trainingStage == "WAITING_ANSWER" && pendingQuestion != null) {
            val q = pendingQuestion!!
            pendingQuestion = null
            trainingStage = "NONE"
            savePhraseIfNew(cleanInput)
            trainQuestionAnswer(q, cleanInput)
            return buildSavedConfirmationReply(q, cleanInput)
        }

        // 3. सवाल सेव करने की बारी
        if (trainingStage == "WAITING_QUESTION") {
            if (isQuestionPrompt(normalized)) {
                return "जी सर... मैंने इसे प्रश्न के रूप में याद रख लिया है..."
            }
            pendingQuestion = cleanInput
            trainingStage = "WAITING_ANSWER"
            savePhraseIfNew(cleanInput)
            return "जी सर... मैंने इसे प्रश्न के रूप में याद रख लिया है... अब इसका उत्तर बताइए..."
        }

        // 4. ट्रेनिंग शुरू करने वाले वाक्य
        if (isQuestionPrompt(normalized)) {
            trainingStage = "WAITING_QUESTION"
            pendingQuestion = null
            return "जी सर... कृपया प्रश्न बताइए..."
        }

        savePhraseIfNew(cleanInput)

        // 5. ट्रेन किए गए सवाल-जवाब लोकल मेमोरी से ढूँढना
        val trainedReply = findTrainedAnswer(normalized)
        if (trainedReply != null) {
            return trainedReply
        }

        val online = isOnline()

        // 6. मार्को के अपने तय नियम
        val marcoReply = handleMarcoSelfRules(normalized, online)
        if (marcoReply != null) {
            return marcoReply
        }

        // 7. समय, दिन और तारीख (डॉट डॉट के साथ ठहराव)
        if ("time" in normalized || "टाइम" in normalized || "समय" in normalized) {
            val timeNow = SimpleDateFormat("hh:mm a", Locale("hi", "IN")).format(Date())
            return "सर... टाइम चेक किया जा रहा है... सर अभी टाइम हो रहा है... $timeNow..."
        }

        if ("day" in normalized || "दिन" in normalized || "वार" in normalized) {
            val dayNow = SimpleDateFormat("EEEE", Locale("hi", "IN")).format(Date())
            return "सर... दिन चेक किया जा रहा है... आज दिन है... $dayNow..."
        }

        if ("date" in normalized || "तारीख" in normalized || "दिनांक" in normalized) {
            val dateNow = SimpleDateFormat("dd MMM yyyy", Locale("hi", "IN")).format(Date())
            return "सर... तारीख चेक की जा रही है... आज तारीख है... $dateNow..."
        }

        // 8. उत्तर न मिलने पर खाली जगह दर्ज करना और पूछना
        if (looksLikeQuestion(cleanInput, normalized)) {
            pendingQuestion = cleanInput
            trainingStage = "WAITING_ANSWER"
        }

        return "सर... इसका उत्तर क्या है?... मुझे नहीं मिल रहा है... क्या आप इसका उत्तर बता सकते हैं?"
    }
}
