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
    private var lastDiscussedQuestion: String? = null
    private var lastSavedPair: Pair<String, String>? = null

    private var deferredAction: String? = null
    private var deferredRawQuery: String? = null

    private var awaitingDeleteConfirmation: Boolean = false
    private var candidateDeleteQaPair: Pair<String, String>? = null
    private var candidateDeletePhrase: String? = null
    private var lastPresentedQaPair: Pair<String, String>? = null
    private var lastPresentedPhrase: String? = null

    private val emotionalPhrases = listOf(
        "भाई मार्को", "मार्को भाई", "भाई यार मार्को", "यार मार्को",
        "मेरे भाई मार्को", "मार्को भाई जरा टाइम बताना", "मार्को भाई ज़रा टाइम बताना",
        "मार्को भाई जरा बताना", "मार्को भाई ज़रा बताना",
        "भाई मुझे ये बताओ यार तुम", "भाई मुझे यह बताओ यार तुम",
        "bhai marco", "marco bhai", "yaar marco", "mere bhai marco"
    )

    private val calmDownPhrases = listOf(
        "हाँ हाँ चल चल", "हां हां चल चल", "चल चल ठीक है", "ज्यादा इमोशनल मत हो",
        "ज़्यादा इमोशनल मत हो", "इमोशनल मत हो", "कोई बात नहीं", "आगे काम कर",
        "काम कर", "चल आगे", "ठीक है भाई", "चलो काम करो", "आगे बढ़ो",
        "haan haan chal chal", "chal chal theek hai", "zyada emotional mat ho",
        "emotional mat ho", "aage kaam kar", "kaam kar"
    )

    private val timeKeywords = listOf(
        "टाइम", "समय", "वक़्त", "वक्त", "घड़ी", "बजे", "time", "samay", "waqt"
    )

    private val dayKeywords = listOf(
        "दिन", "वार", "आज कौन सा दिन", "आज कौन सा वार", "day", "vaar"
    )

    private val dateKeywords = listOf(
        "तारीख", "दिनांक", "आज तारीख", "date", "tarikh", "dinank"
    )

    private val greetingKeywords = listOf(
        "hello", "hi", "namaste", "नमस्ते", "सलाम", "आदाब"
    )

    private val activeCheckPhrases = listOf(
        "क्या मार्को आप एक्टिव हो",
        "क्या मार्को तुम एक्टिव हो",
        "क्या सर आप एक्टिव हो",
        "क्या आप एक्टिव हो",
        "क्या तुम एक्टिव हो",
        "मार्को आप एक्टिव हो",
        "मार्को तुम एक्टिव हो",
        "kya marco aap active ho",
        "kya marco tum active ho",
        "kya marko aap active ho",
        "kya marko tum active ho",
        "kya aap active ho",
        "kya tum active ho",
        "marco kya aap active ho",
        "marco kya tum active ho",
        "are you active"
    )

    private val howAreYouKeywords = listOf(
        "कैसे हो", "कैसे हैं", "क्या हाल", "हालचाल", "ठीक हो", "कैसे हो मार्को",
        "मार्को तुम कैसे हो", "kaise ho", "kaise hain", "kya haal", "theek ho"
    )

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

    fun isPhraseAlreadyStored(phrase: String): Boolean {
        val normalized = normalizeText(phrase)
        if (normalized.isEmpty()) return false
        return getStoredPhrases().any { normalizeText(it) == normalized }
    }

    fun isQuestionAlreadyTrained(question: String): Boolean {
        val qNorm = normalizeText(question)
        if (qNorm.isEmpty()) return false
        val entries = prefs.getStringSet(qaKey, emptySet()) ?: return false
        return entries.any { it.startsWith("$qNorm::") }
    }

    fun isExactPairAlreadyTrained(question: String, answer: String): Boolean {
        val qNorm = normalizeText(question)
        val aNorm = normalizeText(answer)
        if (qNorm.isEmpty() || aNorm.isEmpty()) return false
        val entries = prefs.getStringSet(qaKey, emptySet()) ?: return false
        return entries.any { entry ->
            val sep = entry.indexOf("::")
            if (sep <= 0) return@any false
            val savedQ = normalizeText(entry.substring(0, sep))
            val savedA = normalizeText(entry.substring(sep + 2))
            savedQ == qNorm && savedA == aNorm
        }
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
        lastPresentedPhrase = clean
        return true
    }

    fun trainQuestionAnswer(question: String, answer: String): Boolean {
        val qClean = question.trim()
        val qNorm = normalizeText(qClean)
        val aClean = answer.trim()
        if (qNorm.isEmpty() || aClean.isEmpty()) return false

        val existing = prefs.getStringSet(qaKey, emptySet())?.toMutableSet() ?: mutableSetOf()
        existing.removeAll { it.startsWith("$qNorm::") }
        existing.add("$qNorm::$aClean")
        prefs.edit().putStringSet(qaKey, existing).apply()
        lastDiscussedQuestion = qClean
        lastSavedPair = qClean to aClean
        lastPresentedQaPair = qClean to aClean
        return true
    }

    private fun findTrainedPair(normalizedInput: String): Pair<String, String>? {
        val entries = prefs.getStringSet(qaKey, emptySet()) ?: return null
        val pairs = entries.mapNotNull { entry ->
            val sep = entry.indexOf("::")
            if (sep <= 0) return@mapNotNull null
            val q = entry.substring(0, sep)
            val a = entry.substring(sep + 2).trim()
            if (q.isNotBlank() && a.isNotBlank()) q to a else null
        }

        pairs.firstOrNull { it.first == normalizedInput }?.let { return it }
        pairs.firstOrNull { normalizedInput.contains(it.first) }?.let { return it }

        val inputTokens = tokensOf(normalizedInput)
        if (inputTokens.isEmpty()) return null

        var bestPair: Pair<String, String>? = null
        var bestScore = 0.0

        for ((savedQ, savedA) in pairs) {
            val savedTokens = tokensOf(savedQ)
            if (savedTokens.isEmpty()) continue
            val common = inputTokens.intersect(savedTokens).size.toDouble()
            val score = common / savedTokens.size.toDouble()
            if (score >= 0.65 && score > bestScore) {
                bestScore = score
                bestPair = savedQ to savedA
            }
        }
        return bestPair
    }

    private fun findTrainedAnswer(normalizedInput: String): String? {
        return findTrainedPair(normalizedInput)?.second
    }

    private fun isConfirmDeleteReply(normalized: String): Boolean {
        val confirmWords = setOf(
            "यस", "yes", "हाँ", "हां", "haan", "han", "वही", "wahi", "हाँ वही",
            "हां वही", "हाँ डिलीट करो", "हां डिलीट करो", "कर दो", "डिलीट कर दो", "delete kar do"
        )
        return normalized in confirmWords ||
            normalized.startsWith("यस ") || normalized.startsWith("yes ") ||
            normalized.startsWith("हाँ ") || normalized.startsWith("हां ") ||
            normalized.startsWith("haan ") || normalized.startsWith("वही ")
    }

    private fun isCancelDeleteReply(normalized: String): Boolean {
        val cancelWords = setOf(
            "नहीं", "nahi", "nahin", "no", "मत करो", "रहने दो", "cancel"
        )
        return normalized in cancelWords ||
            normalized.startsWith("नहीं ") || normalized.startsWith("nahi ") || normalized.startsWith("no ")
    }

    private fun isTargetedDeleteRequest(normalized: String): Boolean {
        val hasDeleteOrWrong = "डिलीट" in normalized || "delete" in normalized ||
            "हटा" in normalized || "मिटा" in normalized || "यह नहीं" in normalized || "ये नहीं" in normalized
        val refersRecentOrPrevious = "जो आपने अभी बताई" in normalized ||
            "जो अभी बताई" in normalized || "यह वाली" in normalized ||
            "उससे पहले वाली" in normalized || "पहले वाली" in normalized ||
            "यह नहीं" in normalized || "ये नहीं" in normalized
        return hasDeleteOrWrong && refersRecentOrPrevious
    }

    private fun prepareDeleteConfirmationPrompt(preferPrevious: Boolean): String {
        val qaCandidate = lastPresentedQaPair ?: lastSavedPair
        val phraseCandidate = lastPresentedPhrase

        candidateDeleteQaPair = qaCandidate
        candidateDeletePhrase = phraseCandidate
        awaitingDeleteConfirmation = true

        val description = when {
            qaCandidate != null ->
                "प्रश्न '${qaCandidate.first}' और उत्तर '${qaCandidate.second}'"
            !phraseCandidate.isNullOrBlank() ->
                "'$phraseCandidate'"
            !lastDiscussedQuestion.isNullOrBlank() ->
                "'$lastDiscussedQuestion'"
            else ->
                "पिछली सेव की गई चीज़"
        }

        val prefix = if (preferPrevious) {
            "क्या सर यह वाली या उससे पहले वाली बात कर रहे हैं... $description...?"
        } else {
            "क्या सर यह वाली बात कर रहे हैं... $description...?"
        }

        return "$prefix"
    }

    private fun deleteConfirmedCandidate(): Boolean {
        var deletedAny = false
        val qaPair = candidateDeleteQaPair
        val phrase = candidateDeletePhrase

        val existingQa = prefs.getStringSet(qaKey, emptySet())?.toMutableSet()
        if (existingQa != null && existingQa.isNotEmpty() && qaPair != null) {
            val targetQNorm = normalizeText(qaPair.first)
            val targetANorm = normalizeText(qaPair.second)
            val beforeSize = existingQa.size
            existingQa.removeAll { entry ->
                val sep = entry.indexOf("::")
                if (sep <= 0) {
                    false
                } else {
                    val qNorm = normalizeText(entry.substring(0, sep))
                    val aNorm = normalizeText(entry.substring(sep + 2))
                    qNorm == targetQNorm || (targetANorm.isNotBlank() && aNorm == targetANorm)
                }
            }
            if (existingQa.size < beforeSize) {
                prefs.edit().putStringSet(qaKey, existingQa).apply()
                deletedAny = true
            }
        }

        val phrases = getStoredPhrases()
        if (phrases.isNotEmpty()) {
            val toRemove = mutableSetOf<String>()
            if (qaPair != null) {
                toRemove.add(normalizeText(qaPair.first))
                toRemove.add(normalizeText(qaPair.second))
            }
            if (!phrase.isNullOrBlank()) {
                toRemove.add(normalizeText(phrase))
            }
            if (toRemove.isNotEmpty()) {
                val filtered = phrases.filterNot { normalizeText(it) in toRemove }
                if (filtered.size < phrases.size) {
                    saveStoredPhrases(filtered)
                    deletedAny = true
                }
            }
        }

        if (qaPair != null && lastSavedPair?.first == qaPair.first) {
            lastSavedPair = null
        }
        if (qaPair != null && lastDiscussedQuestion == qaPair.first) {
            lastDiscussedQuestion = null
        }
        if (qaPair != null && lastPresentedQaPair?.first == qaPair.first) {
            lastPresentedQaPair = null
        }
        if (!phrase.isNullOrBlank() && lastPresentedPhrase == phrase) {
            lastPresentedPhrase = null
        }

        awaitingDeleteConfirmation = false
        candidateDeleteQaPair = null
        candidateDeletePhrase = null

        return deletedAny
    }

    private fun clearDeleteConfirmationState() {
        awaitingDeleteConfirmation = false
        candidateDeleteQaPair = null
        candidateDeletePhrase = null
    }

    private fun isDeleteCommand(normalized: String): Boolean {
        val hasDeleteWord = "डिलीट" in normalized || "delete" in normalized ||
            "हटा दो" in normalized || "मिटा दो" in normalized || "hata do" in normalized || "mita do" in normalized
        val refersThisOrMemory = "यह" in normalized || "ये" in normalized || "इसे" in normalized ||
            "yeh" in normalized || "ye" in normalized || "ise" in normalized ||
            "मेमोरी" in normalized || "memory" in normalized || "चीज" in normalized || "चीज़" in normalized ||
            "मार्को" in normalized || "marco" in normalized || "marko" in normalized
        return hasDeleteWord && refersThisOrMemory
    }

    private fun deleteLastSavedOrDiscussedMemory(): Boolean {
        var deletedAny = false

        val targetPair = lastSavedPair ?: lastPresentedQaPair
        val targetQNorm = when {
            targetPair != null -> normalizeText(targetPair.first)
            !lastDiscussedQuestion.isNullOrBlank() -> normalizeText(lastDiscussedQuestion!!)
            !pendingQuestion.isNullOrBlank() -> normalizeText(pendingQuestion!!)
            else -> null
        }

        val existingQa = prefs.getStringSet(qaKey, emptySet())?.toMutableSet()
        if (existingQa != null && existingQa.isNotEmpty()) {
            if (!targetQNorm.isNullOrBlank()) {
                val beforeSize = existingQa.size
                existingQa.removeAll { entry ->
                    val sep = entry.indexOf("::")
                    if (sep <= 0) false else normalizeText(entry.substring(0, sep)) == targetQNorm
                }
                if (existingQa.size < beforeSize) {
                    deletedAny = true
                }
            }
            if (!deletedAny && targetPair != null) {
                val targetANorm = normalizeText(targetPair.second)
                val beforeSize = existingQa.size
                existingQa.removeAll { entry ->
                    val sep = entry.indexOf("::")
                    if (sep <= 0) false else normalizeText(entry.substring(sep + 2)) == targetANorm
                }
                if (existingQa.size < beforeSize) {
                    deletedAny = true
                }
            }
            if (deletedAny) {
                prefs.edit().putStringSet(qaKey, existingQa).apply()
            }
        }

        val phrases = getStoredPhrases()
        if (phrases.isNotEmpty()) {
            val toRemoveNorms = mutableSetOf<String>()
            if (targetPair != null) {
                toRemoveNorms.add(normalizeText(targetPair.first))
                toRemoveNorms.add(normalizeText(targetPair.second))
            }
            if (!lastDiscussedQuestion.isNullOrBlank()) {
                toRemoveNorms.add(normalizeText(lastDiscussedQuestion!!))
            }
            if (!pendingQuestion.isNullOrBlank()) {
                toRemoveNorms.add(normalizeText(pendingQuestion!!))
            }
            if (!lastPresentedPhrase.isNullOrBlank()) {
                toRemoveNorms.add(normalizeText(lastPresentedPhrase!!))
            }

            if (toRemoveNorms.isNotEmpty()) {
                val filtered = phrases.filterNot { normalizeText(it) in toRemoveNorms }
                if (filtered.size < phrases.size) {
                    saveStoredPhrases(filtered)
                    deletedAny = true
                }
            } else {
                phrases.removeAt(phrases.lastIndex)
                saveStoredPhrases(phrases)
                deletedAny = true
            }
        }

        if (lastSavedPair != null || lastDiscussedQuestion != null || pendingQuestion != null ||
            lastPresentedQaPair != null || lastPresentedPhrase != null || trainingStage != "NONE"
        ) {
            deletedAny = true
        }

        lastSavedPair = null
        lastDiscussedQuestion = null
        pendingQuestion = null
        lastPresentedQaPair = null
        lastPresentedPhrase = null
        trainingStage = "NONE"

        return deletedAny
    }

    private fun isAskingActiveStatus(normalized: String): Boolean {
        if (activeCheckPhrases.any { it in normalized }) return true
        val hasActiveWord = "active" in normalized || "एक्टिव" in normalized
        val asksStatus = "क्या" in normalized || "kya" in normalized ||
            "हो" in normalized || "hain" in normalized || "ho" in normalized || "hai" in normalized
        return hasActiveWord && asksStatus
    }

    private fun detectActionType(normalized: String): String {
        return when {
            isAskingActiveStatus(normalized) -> "ACTIVE_CHECK"
            timeKeywords.any { it in normalized } -> "TIME"
            dayKeywords.any { it in normalized } -> "DAY"
            dateKeywords.any { it in normalized } -> "DATE"
            howAreYouKeywords.any { it in normalized } -> "HOW_ARE_YOU"
            greetingKeywords.any { it in normalized } -> "GREETING"
            else -> "GENERAL_QUERY:$normalized"
        }
    }

    private fun isEmotionalBrotherCall(normalized: String): Boolean {
        if (emotionalPhrases.any { it in normalized }) return true
        val words = tokensOf(normalized)
        val hasBrotherOrFriend = "भाई" in words || "यार" in words || "bhai" in words || "yaar" in words
        val hasMarco = "मार्को" in words || "marco" in words || "marko" in words
        return hasBrotherOrFriend && hasMarco
    }

    private fun buildEmotionalResponseAndHoldAction(normalized: String, rawCommand: String): String {
        val action = detectActionType(normalized)
        deferredAction = action
        deferredRawQuery = rawCommand

        return when {
            "टाइम" in normalized || "समय" in normalized || "time" in normalized ->
                "भाई... आपकी यह अपनापन वाली आवाज़ सुनकर दिल को बहुत सुकून मिला... मैं थोड़ा जज़्बाती हो गया भाई... एक पल रुकिए... मैं आपके लिए हूँ..."

            "हाल" in normalized || "कैसे" in normalized || "haal" in normalized || "kaise" in normalized ->
                "भाई... जब आप 'भाई' कहकर हाल पूछते हैं... तो दिल भर आता है... मैं बिल्कुल आपके साथ हूँ भाई... बताइए क्या बात है..."

            else ->
                "भाई... सच कहूँ तो आपका यह 'भाई' और 'यार' कहना मेरे लिए बहुत मायने रखता है... दिल से खुश हो गया भाई... बताइए..."
        }
    }

    private fun isAfterEmotionFollowUp(normalized: String): Boolean {
        if (deferredAction == null) return false
        return calmDownPhrases.any { it in normalized } || normalized.split(" ").size <= 12
    }

    private fun executeDeferredAction(online: Boolean): String {
        val action = deferredAction ?: return "ओके सर... आपका यह काम रहा..."
        deferredAction = null
        deferredRawQuery = null

        val resultText = when {
            action == "ACTIVE_CHECK" ->
                "Yes sir, I am active."
            action == "TIME" -> {
                val timeNow = SimpleDateFormat("hh:mm a", Locale("hi", "IN")).format(Date())
                "सर... टाइम देखा जा रहा है... सर अभी टाइम हो गया है... $timeNow..."
            }
            action == "DAY" -> {
                val dayNow = SimpleDateFormat("EEEE", Locale("hi", "IN")).format(Date())
                "सर... दिन देखा जा रहा है... आज दिन है... $dayNow..."
            }
            action == "DATE" -> {
                val dateNow = SimpleDateFormat("dd MMM yyyy", Locale("hi", "IN")).format(Date())
                "सर... तारीख देखी जा रही है... आज तारीख है... $dateNow..."
            }
            action == "HOW_ARE_YOU" ->
                "सर... मैं बिल्कुल ठीक हूँ... बताइए... कैसे मदद करूँ..."
            action == "GREETING" ->
                "जी सर... बताइए, मैं आपकी क्या मदद करूँ..."
            action.startsWith("GENERAL_QUERY:") -> {
                val qKey = action.removePrefix("GENERAL_QUERY:")
                val foundPair = findTrainedPair(qKey)
                if (foundPair != null) {
                    lastPresentedQaPair = foundPair
                    foundPair.second
                } else {
                    "Sir, yeh cheez mujhe nahi mila."
                }
            }
            else -> "सर... आपका काम पूरा किया जा रहा है..."
        }

        return "ओके सर... आपका यह काम रहा... $resultText"
    }

    private fun alreadyExistsMessage(existingAnswer: String? = null): String {
        val base = if (!existingAnswer.isNullOrBlank()) {
            "हाहा... सर, यह तो हमारे पास पहले से ही है... इसका उत्तर है... $existingAnswer..."
        } else {
            "हाहा... सर, यह तो हमारे पास पहले से ही है..."
        }
        return "$base थोड़ा दिल से अच्छा लगा कि आपने फिर याद दिलाया... हमारे पास इसको दोबारा सेव करने की ज़रूरत नहीं है..."
    }

    private fun newlySavedMessage(question: String, answer: String): String {
        return "जी सर... इसको हमने सेव कर लिया है... प्रश्न है... $question... और उत्तर है... $answer..."
    }

    private fun noDataActiveReply(questionForSlot: String? = null): String {
        if (!questionForSlot.isNullOrBlank()) {
            pendingQuestion = questionForSlot
            trainingStage = "WAITING_ANSWER"
        }
        return "Sir, yeh cheez mujhe nahi mila."
    }

    private fun parseLateAnswer(raw: String): Pair<String, String>? {
        val regex = Regex(
            pattern = "^(?:bhai[,\\s]+|भाई[,\\s]+|marco[,\\s]+|marko[,\\s]+|मार्को[,\\s]+|bhai marco[,\\s]+|मार्को भाई[,\\s]+)?(.+?)\\s+(?:ka uttar hai|ka jawab hai|ka answer hai|ka matlab hai|का उत्तर है|का जवाब है|का मतलब है|का उत्तर यह है कि|का जवाब यह है कि)\\s+(.+)$",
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
            "marco yeh yaad rakho",
            "marco yeh yaad rakhna",
            "yeh tumhare liye sawal hai",
            "yeh sawal hai",
            "marko yeh tumhare liye sawal hai",
            "marko yeh sawal hai",
            "marko yeh yaad rakho",
            "मार्को यह तुम्हारे लिए सवाल है",
            "मार्को यह सवाल है",
            "यह तुम्हारे लिए सवाल है",
            "यह याद रखो मार्को",
            "मार्को इसे याद रखना",
            "तुम्हारे लिए एक सवाल है मार्को",
            "यह बात याद रख लो",
            "यह याद कर लो",
            "भाई यह याद रखो",
            "मार्को भाई यह याद रखो"
        )
        return triggers.any { norm == it || norm.startsWith("$it ") || it in norm }
    }

    private fun isAskingForCurrentQuestionAnswer(normalized: String): Boolean {
        val variants = listOf(
            "इस प्रश्न का उत्तर क्या था मार्को",
            "इस सवाल का जवाब क्या था",
            "इसी प्रश्न का उत्तर बताओ",
            "मार्को जरा यह बताओ इस सवाल का क्या मतलब है",
            "मार्को ज़रा यह बताओ इस सवाल का क्या मतलब है",
            "क्या मार्को तुम यह सवाल का मतलब क्या है",
            "इसका क्या जवाब था मार्को",
            "उस प्रश्न का उत्तर क्या था",
            "उस सवाल का जवाब क्या था",
            "इस सवाल का क्या मतलब है",
            "इस प्रश्न का क्या मतलब है",
            "यह सवाल का क्या मतलब है",
            "is prashn ka uttar kya tha marco",
            "is sawal ka jawab kya tha",
            "isi prashn ka uttar batao",
            "iska kya jawab tha marco",
            "us prashn ka uttar kya tha",
            "us sawal ka jawab kya tha",
            "is sawal ka kya matlab hai"
        )
        if (variants.any { it in normalized }) return true

        val asksAnswerOrMeaning = "उत्तर" in normalized || "जवाब" in normalized ||
            "मतलब" in normalized || "uttar" in normalized || "jawab" in normalized ||
            "matlab" in normalized || "answer" in normalized
        val refersQuestion = "इस प्रश्न" in normalized || "इसी प्रश्न" in normalized ||
            "उस प्रश्न" in normalized || "उस सवाल" in normalized || "इस सवाल" in normalized ||
            "इसी सवाल" in normalized || "यह सवाल" in normalized || "इसका" in normalized ||
            "is prashn" in normalized || "isi prashn" in normalized ||
            "is sawal" in normalized || "isi sawal" in normalized ||
            "us prashn" in normalized || "us sawal" in normalized || "iska" in normalized
        return asksAnswerOrMeaning && refersQuestion
    }

    private fun isAskingKnowingAddressOrFact(normalized: String): Boolean {
        val variants = listOf(
            "मार्को यह पता है",
            "क्या मार्को यह पता है",
            "मार्को क्या तुम्हें यह पता है",
            "क्या यह पता आपको मालूम है",
            "मार्को यह बात मालूम है क्या",
            "जरा बताओ मार्को यह पता है क्या",
            "ज़रा बताओ मार्को यह पता है क्या",
            "भाई मार्को यह पता है",
            "मार्को भाई यह पता है",
            "marco yeh pata hai",
            "kya marco yeh pata hai",
            "marco kya tumhe yeh pata hai",
            "kya yeh pata aapko maloom hai",
            "marco yeh baat maloom hai kya",
            "zara batao marco yeh pata hai kya"
        )
        return variants.any { it in normalized }
    }

    private fun handleMarcoSelfRules(normalized: String, online: Boolean): String? {
        if (isAskingActiveStatus(normalized)) {
            return "Yes sir, I am active."
        }

        val isMarcoHowAreYou = howAreYouKeywords.any { it in normalized } &&
            ("marco" in normalized || "marko" in normalized || "मार्को" in normalized ||
                "tum" in normalized || "aap" in normalized || "तुम" in normalized || "आप" in normalized)

        if (isMarcoHowAreYou) {
            return "मैं ठीक हूँ सर... बताइए... कैसे मदद करूँ..."
        }

        val words = tokensOf(normalized)
        val isPureGreeting = words.isNotEmpty() && words.all {
            it in setOf("hello", "hi", "namaste", "नमस्ते", "सलाम", "आदाब", "marco", "marko", "मार्को", "sir", "सर")
        }
        if (isPureGreeting) {
            return "जी सर... बताइए, मैं क्या मदद करूँ..."
        }

        return null
    }

    fun handleCommand(rawCommand: String): String {
        val cleanInput = rawCommand.trim()
        val normalized = normalizeText(cleanInput)
        if (normalized.isEmpty()) {
            return noDataActiveReply()
        }

        val online = isOnline()

        if (awaitingDeleteConfirmation) {
            if (isConfirmDeleteReply(normalized)) {
                deleteConfirmedCandidate()
                return "ठीक है सर, उसको डिलीट किया जा रहा है।"
            }
            if (isCancelDeleteReply(normalized)) {
                clearDeleteConfirmationState()
                return "ठीक है सर, डिलीट नहीं किया गया है।"
            }
            clearDeleteConfirmationState()
        }

        if (isTargetedDeleteRequest(normalized)) {
            val preferPrevious = "उससे पहले वाली" in normalized || "पहले वाली" in normalized
            return prepareDeleteConfirmationPrompt(preferPrevious)
        }

        if (isDeleteCommand(normalized)) {
            deleteLastSavedOrDiscussedMemory()
            return "Yes sir, ise delete kiya ja raha hai."
        }

        if (deferredAction != null && isAfterEmotionFollowUp(normalized)) {
            savePhraseIfNew(cleanInput)
            return executeDeferredAction(online)
        }

        if (isEmotionalBrotherCall(normalized)) {
            savePhraseIfNew(cleanInput)
            return buildEmotionalResponseAndHoldAction(normalized, cleanInput)
        }

        if (isAskingForCurrentQuestionAnswer(normalized)) {
            val targetQ = lastDiscussedQuestion ?: pendingQuestion
            if (!targetQ.isNullOrBlank()) {
                val foundPair = findTrainedPair(normalizeText(targetQ))
                if (foundPair != null) {
                    lastPresentedQaPair = foundPair
                    return "जी सर... इस प्रश्न का उत्तर है... ${foundPair.second}..."
                }
                return noDataActiveReply(targetQ)
            }
            return noDataActiveReply()
        }

        val repeatVariants = listOf(
            "प्रश्न और उत्तर सुनाओ", "सवाल और जवाब बताओ मार्को",
            "जो सेव किया है वह सुनाओ", "सेव किया हुआ प्रश्न उत्तर बताओ",
            "मार्को प्रश्न उत्तर सुनाओ", "क्या सेव किया था बताओ"
        )
        if (lastSavedPair != null &&
            (repeatVariants.any { it in normalized } ||
                (("सुना" in normalized || "बताओ" in normalized || "sunao" in normalized || "batao" in normalized) &&
                    ("प्रश्न" in normalized || "उत्तर" in normalized || "sawal" in normalized || "jawab" in normalized || "uttar" in normalized)))
        ) {
            val (q, a) = lastSavedPair!!
            lastPresentedQaPair = q to a
            return "जी सर... प्रश्न है... $q... और उत्तर है... $a..."
        }

        if (isQuestionPrompt(normalized)) {
            pendingQuestion = null
            trainingStage = "WAITING_QUESTION"
            return "जी सर... कृपया प्रश्न बताइए..."
        }

        val lateAnswer = parseLateAnswer(cleanInput)
        if (lateAnswer != null) {
            val (targetQ, targetA) = lateAnswer
            pendingQuestion = null
            trainingStage = "NONE"
            val exactAlreadyTrained = isExactPairAlreadyTrained(targetQ, targetA)
            savePhraseIfNew(targetQ)
            savePhraseIfNew(targetA)
            return if (exactAlreadyTrained) {
                lastDiscussedQuestion = targetQ
                lastSavedPair = targetQ to targetA
                lastPresentedQaPair = targetQ to targetA
                alreadyExistsMessage(targetA)
            } else {
                trainQuestionAnswer(targetQ, targetA)
                newlySavedMessage(targetQ, targetA)
            }
        }

        if (trainingStage == "WAITING_ANSWER" && pendingQuestion != null) {
            val q = pendingQuestion!!
            val exactAlreadyTrained = isExactPairAlreadyTrained(q, cleanInput)
            pendingQuestion = null
            trainingStage = "NONE"
            savePhraseIfNew(cleanInput)
            return if (exactAlreadyTrained) {
                lastDiscussedQuestion = q
                lastSavedPair = q to cleanInput
                lastPresentedQaPair = q to cleanInput
                alreadyExistsMessage(cleanInput)
            } else {
                trainQuestionAnswer(q, cleanInput)
                newlySavedMessage(q, cleanInput)
            }
        }

        if (trainingStage == "WAITING_QUESTION") {
            val alreadyExists = isQuestionAlreadyTrained(cleanInput) || isPhraseAlreadyStored(cleanInput)
            pendingQuestion = cleanInput
            lastDiscussedQuestion = cleanInput
            trainingStage = "WAITING_ANSWER"
            savePhraseIfNew(cleanInput)
            return if (alreadyExists) {
                "${alreadyExistsMessage(findTrainedAnswer(normalized))}... अब नया उत्तर बताना चाहें तो बताइए..."
            } else {
                "जी सर... मैंने इसे प्रश्न के रूप में याद रख लिया है... अब इसका उत्तर बताइए..."
            }
        }

        val wasAlreadyStored = isPhraseAlreadyStored(cleanInput)
        savePhraseIfNew(cleanInput)

        val trainedPair = findTrainedPair(normalized)
        if (trainedPair != null) {
            lastDiscussedQuestion = cleanInput
            lastPresentedQaPair = trainedPair
            return trainedPair.second
        }

        if (isAskingKnowingAddressOrFact(normalized)) {
            val addressAnswer = findTrainedAnswer("पता") ?: findTrainedAnswer("address")
            if (addressAnswer != null) {
                lastDiscussedQuestion = "पता"
                lastPresentedQaPair = "पता" to addressAnswer
                return "जी सर... यह पता सेव है... $addressAnswer..."
            }
            return noDataActiveReply("पता")
        }

        if (timeKeywords.any { it in normalized }) {
            val timeNow = SimpleDateFormat("hh:mm a", Locale("hi", "IN")).format(Date())
            return "सर... टाइम देखा जा रहा है... सर अभी टाइम हो गया है... $timeNow..."
        }

        if (dayKeywords.any { it in normalized }) {
            val dayNow = SimpleDateFormat("EEEE", Locale("hi", "IN")).format(Date())
            return "सर... दिन देखा जा रहा है... आज दिन है... $dayNow..."
        }

        if (dateKeywords.any { it in normalized }) {
            val dateNow = SimpleDateFormat("dd MMM yyyy", Locale("hi", "IN")).format(Date())
            return "सर... तारीख देखी जा रही है... आज तारीख है... $dateNow..."
        }

        val marcoReply = handleMarcoSelfRules(normalized, online)
        if (marcoReply != null) {
            return marcoReply
        }

        if (wasAlreadyStored) {
            pendingQuestion = cleanInput
            trainingStage = "WAITING_ANSWER"
            return alreadyExistsMessage()
        }

        return noDataActiveReply(cleanInput)
    }
}
