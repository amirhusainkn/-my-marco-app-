package com.marco.app

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class MarcoLanguage {
    HINDI,
    ENGLISH,
    URDU
}

class MarcoFeatures(private val context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("marco_memory_prefs", Context.MODE_PRIVATE)

    private var speaker: MarcoSpeaker? = null
    private var pendingQuestion: String? = null
    private var pendingAnswer: String? = null
    private var pendingDeleteKey: String? = null

    companion object {
        private const val KEY_LANGUAGE = "marco_language"
        private const val LEARNED_DATE_PREFIX = "learned_date_"
    }

    fun attachSpeaker(marcoSpeaker: MarcoSpeaker) {
        speaker = marcoSpeaker
    }

    fun switchLanguage(language: MarcoLanguage) {
        prefs.edit().putString(KEY_LANGUAGE, language.name).apply()
    }

    fun getLanguage(): MarcoLanguage {
        val saved = prefs.getString(KEY_LANGUAGE, MarcoLanguage.HINDI.name)
        return try {
            MarcoLanguage.valueOf(saved ?: MarcoLanguage.HINDI.name)
        } catch (_: Exception) {
            MarcoLanguage.HINDI
        }
    }

    fun handleCommand(command: String): String {
        val clean = command.trim()
        if (clean.isEmpty()) {
            return when (getLanguage()) {
                MarcoLanguage.ENGLISH -> "Sir, I did not hear anything. Please speak again."
                MarcoLanguage.URDU -> "Janab, mujhe kuch sunai nahi diya, dobara farmayein."
                MarcoLanguage.HINDI -> "Sir, maine kuch suna nahi, dobara boliye."
            }
        }

        val lower = clean.lowercase(Locale.ROOT)

        // Agar pehle se koi save ya delete confirmation pending hai
        if (pendingQuestion != null && pendingAnswer != null) {
            return handlePendingSaveConfirmation(clean, lower)
        }

        if (pendingDeleteKey != null) {
            return handlePendingDeleteConfirmation(clean, lower)
        }

        // Bhasha badalne ka niyam
        if (lower.contains("english mein") || lower.contains("speak english") || lower == "english") {
            switchLanguage(MarcoLanguage.ENGLISH)
            return "Okay Sir, I will speak in English now."
        }
        if (lower.contains("urdu mein") || lower.contains("speak urdu") || lower == "urdu") {
            switchLanguage(MarcoLanguage.URDU)
            return "Ji zaroor Janab, ab main Urdu mein baat karunga."
        }
        if (lower.contains("hindi mein") || lower.contains("speak hindi") || lower == "hindi") {
            switchLanguage(MarcoLanguage.HINDI)
            return "Ji Sir, ab main Hindi mein baat karunga."
        }

        // Kisi cheez ke baare mein poochhna ya yaad dilana
        val learnedDateMatch = parseLearnedDateQuery(clean, lower)
        if (learnedDateMatch != null) {
            val savedDate = prefs.getString(LEARNED_DATE_PREFIX + learnedDateMatch, null)
            return if (savedDate != null) {
                "Sir, maine \"$learnedDateMatch\" ki yeh baat $savedDate ko seekhi thi."
            } else {
                "Sir, mujhe \"$learnedDateMatch\" ke seekhne ki tareekh yaad nahi hai."
            }
        }

        // Delete karne ki command
        if (lower.startsWith("bhool jao ") || lower.startsWith("delete ") || lower.startsWith("mita do ")) {
            val target = clean
                .removePrefix("bhool jao ")
                .removePrefix("delete ")
                .removePrefix("mita do ")
                .trim()
                .lowercase(Locale.ROOT)

            val matchedKey = findMatchingKey(target)
            if (matchedKey != null) {
                pendingDeleteKey = matchedKey
                return "Sir, kya main \"$matchedKey\" ki yaad mita doon? Haan ya na mein jawab dein."
            }
            return "Sir, mujhe \"$target\" se judi koi yaad nahi mili."
        }

        // Nayi baat seekhane / save karne ki command (jaise: "mera naam ... hai" ya "X ka matlab Y hai")
        val taughtPair = extractQuestionAndAnswer(clean, lower)
        if (taughtPair != null) {
            pendingQuestion = taughtPair.first
            pendingAnswer = taughtPair.second
            return "Sir, kya main yeh yaad rakh loon ke \"${taughtPair.first}\" ka jawab \"${taughtPair.second}\" hai? Kya Sir main kar doon?"
        }

        // Pehle se save ki gayi baaton mein jawab dhoondhna
        val matchedKey = findMatchingKey(lower)
        if (matchedKey != null) {
            val savedAnswer = prefs.getString(matchedKey, null)
            if (!savedAnswer.isNullOrBlank()) {
                return savedAnswer
            }
        }

        // Agar kisi vishay (jaise namaz ya koi aur baat) ki jankari memory mein nahi hai
        if (lower.contains("namaz") || lower.contains("kya hai") || lower.contains("kaun hai") || lower.contains("batao")) {
            return "Sir, mujhe is baare mein abhi poori jaankari nahi hai. Agar aap chahein to mujhe sikha sakte hain."
        }

        return "Sir, aapne kaha: \"$clean\". Main is baat ko samajh gaya hoon."
    }

    private fun handlePendingSaveConfirmation(clean: String, lower: String): String {
        val q = pendingQuestion
        val a = pendingAnswer

        if (isYes(lower)) {
            if (q != null && a != null) {
                val key = q.trim().lowercase(Locale.ROOT)
                val dateStr = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date())
                prefs.edit()
                    .putString(key, a.trim())
                    .putString(LEARNED_DATE_PREFIX + key, dateStr)
                    .apply()
            }
            pendingQuestion = null
            pendingAnswer = null
            return "Theek hai Sir, maine yeh baat yaad rakh li hai."
        }

        if (isNo(lower)) {
            pendingQuestion = null
            pendingAnswer = null
            return "Theek hai Sir, maine yeh save nahi kiya."
        }

        return "Sir, kripya batayein — kya main yeh yaad rakh loon? Haan ya na boliye."
    }

    private fun handlePendingDeleteConfirmation(clean: String, lower: String): String {
        val key = pendingDeleteKey
        if (isYes(lower)) {
            if (key != null) {
                prefs.edit()
                    .remove(key)
                    .remove(LEARNED_DATE_PREFIX + key)
                    .apply()
            }
            pendingDeleteKey = null
            return "Theek hai Sir, maine yeh yaad mita di."
        }

        if (isNo(lower)) {
            pendingDeleteKey = null
            return "Theek hai Sir, maine ise rehne diya."
        }

        return "Sir, kya main is yaad ko mita doon? Haan ya na mein batayein."
    }

    private fun isYes(lower: String): Boolean {
        return lower == "haan" || lower == "ha" || lower == "yes" ||
            lower.contains("save kar do") || lower.contains("kar do") ||
            lower.contains("theek hai") || lower.contains("ok") || lower.contains("ji")
    }

    private fun isNo(lower: String): Boolean {
        return lower == "nahi" || lower == "nahin" || lower == "no" ||
            lower.contains("rehnedo") || lower.contains("rahne do") ||
            lower.contains("cancel") || lower.contains("mat karo")
    }

    private fun parseLearnedDateQuery(clean: String, lower: String): String? {
        if (!lower.contains("kab seekha") && !lower.contains("kis tareekh") && !lower.contains("kab yaad kiya")) {
            return null
        }
        val cleaned = lower
            .replace("yeh kab seekha", "")
            .replace("kab seekha", "")
            .replace("kis tareekh ko seekha", "")
            .replace("kab yaad kiya", "")
            .trim()
        return if (cleaned.isNotEmpty()) findMatchingKey(cleaned) ?: cleaned else null
    }

    private fun extractQuestionAndAnswer(clean: String, lower: String): Pair<String, String>? {
        val separators = listOf(" ka matlab hai ", " ka matlab ", " ka jawab hai ", " hai ")
        for (sep in separators) {
            val idx = lower.indexOf(sep)
            if (idx > 0) {
                val left = clean.substring(0, idx).trim()
                val right = clean.substring(idx + sep.length).trim()
                if (left.isNotEmpty() && right.isNotEmpty()) {
                    return Pair(left, right)
                }
            }
        }
        return null
    }

    private fun findMatchingKey(query: String): String? {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return null

        val allKeys = prefs.all.keys.filter {
            it != KEY_LANGUAGE && !it.startsWith(LEARNED_DATE_PREFIX)
        }

        if (allKeys.contains(q)) return q
        return allKeys.firstOrNull { key ->
            q.contains(key) || key.contains(q)
        }
    }
}

