package com.marco.app

import android.content.Context
import android.os.Environment
import android.os.StatFs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MarcoFeatures(private val context: Context) {

    private val prefs = context.getSharedPreferences("marco_local_memory", Context.MODE_PRIVATE)
    private val phrasesKey = "stored_phrases"
    private val qaKey = "trained_qa_pairs"

    private var speakerRef: MarcoSpeaker? = null

    private var trainingStage: String = "NONE"
    private var pendingQuestion: String? = null
    private var lastDiscussedQuestion: String? = null
    private var lastSavedPair: Pair<String, String>? = null

    private var deferredAction: String? = null
    private var deferredRawQuery: String? = null
    private var heldPendingAction: String? = null
    private var heldPendingRawQuery: String? = null
    private var awaitingWaitingChoice: Boolean = false

    private var awaitingDeleteConfirmation: Boolean = false
    private var candidateDeleteQaPair: Pair<String, String>? = null
    private var candidateDeletePhrase: String? = null
    private var lastPresentedQaPair: Pair<String, String>? = null
    private var lastPresentedPhrase: String? = null

    fun attachSpeaker(speaker: MarcoSpeaker) {
        speakerRef = speaker
    }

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

    fun isOffline(): Boolean = true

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

    private fun handleLanguageSwitchCommand(normalized: String): String? {
        val hasSpeakOrLangIntent =
            "बात करो" in normalized || "बोलो" in normalized || "बोल के बताओ" in normalized ||
                "भाषा" in normalized || "language" in normalized || "speak" in normalized ||
                "bhasha" in normalized || "bolo" in normalized || "baat karo" in normalized

        if (!hasSpeakOrLangIntent) return null

        val wantsEnglish =
            "इंग्लिश" in normalized || "अंग्रेजी" in normalized || "english" in normalized || "angrezi" in normalized
        val wantsHindi =
            "हिंदी" in normalized || "हिन्दी" in normalized || "hindi" in normalized
        val wantsUrdu =
            "उर्दू" in normalized || "urdu" in normalized
        val wantsAuto =
            "ऑटो" in normalized || "auto" in normalized || "अपने आप" in normalized || "पहले जैसा" in normalized

        return when {
            wantsEnglish -> {
                speakerRef?.setLanguageMode("en")
                "Sure sir, I will speak in English."
            }
            wantsHindi -> {
                speakerRef?.setLanguageMode("hi")
                "ठीक है सर, मैं हिंदी में बात करूँगा।"
            }
            wantsUrdu -> {
                speakerRef?.setLanguageMode("ur")
                "جی سر، میں اردو میں بات کروں گا۔"
            }
            wantsAuto -> {
                speakerRef?.setLanguageMode("auto")
                "ठीक है सर, भाषा ऑटो मोड पर सेट कर दी गई है।"
            }
            else -> null
        }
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

    private fun stripLeadingMarcoCall(text: String): String {
        return text.trim()
            .replace(
                Regex("^(?:bhai[,\\s]+|भाई[,\\s]+|marco[,\\s]+|marko[,\\s]+|मार्को[,\\s]+|bhai marco[,\\s]+|मार्को भाई[,\\s]+)+", RegexOption.IGNORE_CASE),
                ""
            )
            .trim()
    }

    private fun extractSaveFactCommand(raw: String): Pair<String, String>? {
        val stripped = stripLeadingMarcoCall(raw)
        val savePattern = Regex(
            pattern = "^(.+?)\\s*(?:,)?\\s*(?:yeh save karo|ye save karo|ise save karo|save karo|save kar lo|yeh yaad rakho|ye yaad rakho|yaad rakho|यह सेव करो|ये सेव करो|इसे सेव करो|सेव करो|सेव कर लो|यह याद रखो|ये याद रखो|याद रखो)$",
            options = setOf(RegexOption.IGNORE_CASE)
        )
        val match = savePattern.find(stripped) ?: return null
        val factRaw = match.groupValues[1].trim()
            .removeSuffix(",")
            .trim()
        if (factRaw.isEmpty()) return null

        val factNorm = normalizeText(factRaw)
        val derivedQuestion = when {
            "मेरा नाम" in factNorm || ("नाम" in factNorm && "आमिर" in factNorm) ->
                "मेरा नाम क्या है"
            "रहता हूँ" in factNorm || "रहता हुं" in factNorm || "रहते हैं" in factNorm || "कन्नौज" in factNorm ->
                "मैं कहाँ रहता हूँ"
            else ->
                factRaw
        }

        val formattedAnswer = when {
            "मेरा नाम" in factNorm ->
                factRaw.replace(Regex("^मेरा नाम\\s+", RegexOption.IGNORE_CASE), "आपका नाम ")
                    .let { if (!it.endsWith("है")) "$it है" else it }
                    .let { if (!it.startsWith("सर")) "सर $it" else it }
            "कन्नौज में मैं रहता" in factNorm || "मैं कन्नौज में रहता" in factNorm ->
                "सर आप कन्नौज में रहते हैं"
            else ->
                factRaw
        }

        return derivedQuestion to formattedAnswer
    }

    private fun isAskingWhatLearned(normalized: String): Boolean {
        val triggers = listOf(
            "क्या क्या सीखा", "क्या-क्या सीखा", "क्या सीखा", "क्या क्या सेव किया",
            "क्या-क्या सेव किया", "क्या सेव किया", "क्या याद किया",
            "kya kya seekha", "kya seekha", "kya kya save kiya", "kya save kiya"
        )
        return triggers.any { it in normalized } &&
            ("सीखा" in normalized || "सेव" in normalized || "याद" in normalized ||
                "seekha" in normalized || "save" in normalized)
    }

    private fun buildWhatLearnedReport(): String {
        val entries = prefs.getStringSet(qaKey, emptySet())?.toList().orEmpty()
        val phrases = getStoredPhrases()

        if (entries.isEmpty() && phrases.isEmpty()) {
            return "सर अभी तक लोकल मेमोरी में कुछ भी सेव नहीं हुआ है।"
        }

        val items = mutableListOf<String>()
        for (entry in entries) {
            val sep = entry.indexOf("::")
            if (sep > 0) {
                val q = entry.substring(0, sep).trim()
                val a = entry.substring(sep + 2).trim()
                if (q.isNotBlank() && a.isNotBlank()) {
                    items.add("$q के बारे में $a")
                }
            }
        }

        val summaryList = if (items.isNotEmpty()) {
            items.joinToString(", ")
        } else {
            phrases.takeLast(5).joinToString(", ")
        }

        return "सर अभी तक मैंने ये चीजें सीखी हैं और अपनी लोकल मेमोरी में सेव कर ली हैं: $summaryList। जब आप इनके ताल्लुक से या इनसे मिलते-जुलते कोई प्रश्न पूछेंगे तो मैं यह सुविधा आपके लिए तैयार रखूँगा।"
    }

    private fun isAskingFreeStorage(normalized: String): Boolean {
        val hasStorageWord = "जगह" in normalized || "स्टोरेज" in normalized ||
            "storage" in normalized || "space" in normalized || "मेमोरी" in normalized || "memory" in normalized
        val asksFreeOrInside = "खाली" in normalized || "बची" in normalized ||
            "अंदर" in normalized || "कितनी" in normalized || "free" in normalized || "kitni" in normalized
        return hasStorageWord && asksFreeOrInside
    }

    private fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.0f MB", mb)
        }
    }

    private fun buildFreeStorageReply(): String {
        return try {
            val path = Environment.getDataDirectory()
            val stat = StatFs(path.path)
            val availableBytes = stat.availableBytes
            val totalBytes = stat.totalBytes
            val qaCount = prefs.getStringSet(qaKey, emptySet())?.size ?: 0
            val phraseCount = getStoredPhrases().size

            "सर अभी मेरे लोकल स्टोरेज में ${formatBytes(availableBytes)} जगह खाली है, कुल ${formatBytes(totalBytes)} में से। लोकल मेमोरी में $qaCount प्रश्न-उत्तर और $phraseCount बातें सेव हैं।"
        } catch (_: Exception) {
            "सर अभी लोकल स्टोरेज की खाली जगह की जानकारी निकालने में दिक्कत आई है।"
        }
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

    private fun formatTimeReply(): String {
        val timeNow = SimpleDateFormat("hh:mm a", Locale("hi", "IN")).format(Date())
        return "सर टाइम देखा जा रहा है... सर अभी टाइम हो गया है $timeNow"
    }

    private fun formatDayReply(): String {
        val dayNow = SimpleDateFormat("EEEE", Locale("hi", "IN")).format(Date())
        return "सर दिन देखा जा रहा है... आज दिन है $dayNow"
    }

    private fun formatDateReply(): String {
        val dateNow = SimpleDateFormat("dd MMM yyyy", Locale("hi", "IN")).format(Date())
        return "सर तारीख देखी जा रहा है... आज तारीख है $dateNow"
    }

    private fun executeSingleAction(action: String, rawQuery: String?): String {
        return when {
            action == "ACTIVE_CHECK" ->
                "Yes sir, I am active."
            action == "TIME" ->
                formatTimeReply()
            action == "DAY" ->
                formatDayReply()
            action == "DATE" ->
                formatDateReply()
            action == "HOW_ARE_YOU" ->
                "सर मैं बिल्कुल ठीक हूँ। बताइए कैसे मदद करूँ"
            action == "GREETING" ->
                "जी सर। बताइए मैं आपकी क्या मदद करूँ"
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
            else -> {
                val q = rawQuery?.trim().orEmpty()
                if (q.isNotEmpty()) {
                    val foundPair = findTrainedPair(normalizeText(q))
                    if (foundPair != null) {
                        lastPresentedQaPair = foundPair
                        foundPair.second
                    } else {
                        "Sir, yeh cheez mujhe nahi mila."
                    }
                } else {
                    "Sir, yeh cheez mujhe nahi mila."
                }
            }
        }
    }

    private fun askWaitingChoice(action: String, rawCommand: String): String {
        heldPendingAction = action
        heldPendingRawQuery = rawCommand
        awaitingWaitingChoice = true
        return "सर, जो वेटिंग में है उसका जवाब चाहिए या पहले इसका? आप बताइए या दोनों एक साथ दे दूँ?"
    }

    private fun handleWaitingChoiceReply(normalized: String, cleanInput: String): String? {
        if (!awaitingWaitingChoice) return null

        val wantsBoth = "दोनों" in normalized || "dono" in normalized || "एक साथ" in normalized || "ek saath" in normalized
        val wantsWaitingOnly = "वेटिंग" in normalized || "waiting" in normalized ||
            "उसका" in normalized || "uska" in normalized || "पहला" in normalized || "pehla" in normalized
        val wantsCurrentFirst = "पहले इसका" in normalized || "pehle iska" in normalized ||
            "इसका" in normalized || "iska" in normalized || "यह" in normalized || "yeh" in normalized

        val savedAction = heldPendingAction
        val savedRaw = heldPendingRawQuery
        val qForWaiting = pendingQuestion

        awaitingWaitingChoice = false
        heldPendingAction = null
        heldPendingRawQuery = null

        if (wantsBoth) {
            val currentReply = if (savedAction != null) executeSingleAction(savedAction, savedRaw) else ""
            val waitingPrompt = if (!qForWaiting.isNullOrBlank()) {
                "वेटिंग में '$qForWaiting' है, कृपया इसका उत्तर बताइए।"
            } else {
                "वेटिंग वाला सवाल बताइए।"
            }
            trainingStage = if (!qForWaiting.isNullOrBlank()) "WAITING_ANSWER" else "NONE"
            return "$currentReply $waitingPrompt".trim()
        }

        if (wantsWaitingOnly) {
            trainingStage = if (!qForWaiting.isNullOrBlank()) "WAITING_ANSWER" else "NONE"
            return if (!qForWaiting.isNullOrBlank()) {
                "ठीक है सर, वेटिंग में '$qForWaiting' है। इसका जवाब बताइए।"
            } else {
                "ठीक है सर, वेटिंग वाला जवाब बताइए।"
            }
        }

        if (wantsCurrentFirst) {
            val currentReply = if (savedAction != null) executeSingleAction(savedAction, savedRaw) else "ठीक है सर।"
            trainingStage = if (!qForWaiting.isNullOrBlank()) "WAITING_ANSWER" else "NONE"
            return currentReply
        }

        if (!qForWaiting.isNullOrBlank() && trainingStage == "WAITING_ANSWER") {
            val q = qForWaiting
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

        return null
    }

    private fun looksLikeStandaloneCommandOrQuestion(normalized: String): Boolean {
        if (isQuestionPrompt(normalized)) return true
        if (isDeleteCommand(normalized) || isTargetedDeleteRequest(normalized)) return true
        if (isAskingActiveStatus(normalized)) return true
        if (isAskingWhatLearned(normalized)) return true
        if (isAskingFreeStorage(normalized)) return true
        if (timeKeywords.any { it in normalized }) return true
        if (dayKeywords.any { it in normalized }) return true
        if (dateKeywords.any { it in normalized }) return true
        if (isAskingForCurrentQuestionAnswer(normalized)) return true
        if (isAskingKnowingAddressOrFact(normalized)) return true
        if (isEmotionalBrotherCall(normalized)) return true
        if (findTrainedAnswer(normalized) != null) return true

        val questionMarkers = listOf("क्या", "कौन", "कहाँ", "कहा", "कब", "क्यों", "कैसे", "बताओ", "सुनाओ", "डिलीट")
        return questionMarkers.any { it in normalized }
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

        return if (preferPrevious) {
            "क्या सर यह वाली या उससे पहले वाली बात कर रहे हैं $description?"
        } else {
            "क्या सर यह वाली बात कर रहे हैं $description?"
        }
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
                "भाई आपकी यह अपनापन वाली आवाज़ सुनकर दिल को बहुत सुकून मिला। मैं थोड़ा जज़्बाती हो गया भाई। एक पल रुकिए, मैं आपके लिए हूँ"

            "हाल" in normalized || "कैसे" in normalized || "haal" in normalized || "kaise" in normalized ->
                "भाई जब आप 'भाई' कहकर हाल पूछते हैं तो दिल भर आता है। मैं बिल्कुल आपके साथ हूँ भाई। बताइए क्या बात है"

            else ->
                "भाई सच कहूँ तो आपका यह 'भाई' और 'यार' कहना मेरे लिए बहुत मायने रखता है। दिल से खुश हो गया भाई। बताइए"
        }
    }

    private fun isAfterEmotionFollowUp(normalized: String): Boolean {
        if (deferredAction == null) return false
        return calmDownPhrases.any { it in normalized } || normalized.split(" ").size <= 12
    }

    private fun executeDeferredAction(): String {
        val action = deferredAction ?: return "ओके सर, आपका यह काम रहा"
        val rawQ = deferredRawQuery
        deferredAction = null
        deferredRawQuery = null

        val resultText = executeSingleAction(action, rawQ)
        return "ओके सर, आपका यह काम रहा। $resultText"
    }

    private fun alreadyExistsMessage(existingAnswer: String? = null): String {
        val base = if (!existingAnswer.isNullOrBlank()) {
            "हाहा सर, यह तो हमारे पास पहले से ही है। इसका उत्तर है $existingAnswer"
        } else {
            "हाहा सर, यह तो हमारे पास पहले से ही है"
        }
        return "$base। थोड़ा दिल से अच्छा लगा कि आपने फिर याद दिलाया। हमारे पास इसको दोबारा सेव करने की ज़रूरत नहीं है"
    }

    private fun newlySavedMessage(question: String, answer: String): String {
        return "जी सर, इसको हमने सेव कर लिया है। प्रश्न है $question और उत्तर है $answer"
    }

    private fun noDataActiveReply(questionForSlot: String? = null): String {
        if (!questionForSlot.isNullOrBlank()) {
            val qNorm = normalizeText(questionForSlot)
            if (!looksLikeStandaloneCommandOrQuestion(qNorm) && qNorm.split(" ").size >= 2) {
                pendingQuestion = questionForSlot
                trainingStage = "WAITING_ANSWER"
            } else {
                pendingQuestion = null
                trainingStage = "NONE"
            }
        }
        return "Sir, yeh cheez mujhe nahi mila."
    }

    private fun parseLateAnswer(raw: String): Pair<String, String>? {
        val regex = Regex(
            pattern = "^(?:bhai[,\\s]+|भाई[,\\s]+|marco[,\\s]+|marko[,\\s]+|मार्को[,\\s]+|bhai marco[,\\s]+|मार्को भाई[,\\s]+)?(.+?)\\s+(?:aur iska uttar hai|aur iska jawab hai|ka uttar hai|ka jawab hai|ka answer hai|ka matlab hai|और इसका उत्तर है|और इसका जवाब है|का उत्तर है|का जवाब है|का मतलब है|का उत्तर यह है कि|का जवाब यह है कि)\\s+(.+)$",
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
            "मार्को तुम्हारे लिए सवाल है",
            "हमको तुम्हारे लिए सवाल है",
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

    private fun handleMarcoSelfRules(normalized: String): String? {
        if (normalized in setOf("मार्को", "marco", "marko")) {
            return "Yes sir"
        }

        if (isAskingActiveStatus(normalized)) {
            return "Yes sir, I am active."
        }

        val isMarcoHowAreYou = howAreYouKeywords.any { it in normalized } &&
            ("marco" in normalized || "marko" in normalized || "मार्को" in normalized ||
                "tum" in normalized || "aap" in normalized || "तुम" in normalized || "आप" in normalized)

        if (isMarcoHowAreYou) {
            return "मैं ठीक हूँ सर। बताइए कैसे मदद करूँ"
        }

        val words = tokensOf(normalized)
        val isPureGreeting = words.isNotEmpty() && words.all {
            it in setOf("hello", "hi", "namaste", "नमस्ते", "सलाम", "आदाब", "marco", "marko", "मार्को", "sir", "सर")
        }
        if (isPureGreeting) {
            return "जी सर। बताइए मैं क्या मदद करूँ"
        }

        return null
    }

    fun handleCommand(rawCommand: String): String {
        val cleanInput = rawCommand.trim()
        val normalized = normalizeText(cleanInput)
        if (normalized.isEmpty()) {
            return noDataActiveReply()
        }

        val langSwitchReply = handleLanguageSwitchCommand(normalized)
        if (langSwitchReply != null) {
            return langSwitchReply
        }

        val waitingChoiceResponse = handleWaitingChoiceReply(normalized, cleanInput)
        if (waitingChoiceResponse != null) {
            return waitingChoiceResponse
        }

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

        if (isAskingWhatLearned(normalized)) {
            return buildWhatLearnedReport()
        }

        if (isAskingFreeStorage(normalized)) {
            return buildFreeStorageReply()
        }

        val saveFactPair = extractSaveFactCommand(cleanInput)
        if (saveFactPair != null) {
            val (q, a) = saveFactPair
            val exactAlreadyTrained = isExactPairAlreadyTrained(q, a)
            savePhraseIfNew(cleanInput)
            savePhraseIfNew(a)
            pendingQuestion = null
            trainingStage = "NONE"
            return if (exactAlreadyTrained) {
                lastDiscussedQuestion = q
                lastSavedPair = q to a
                lastPresentedQaPair = q to a
                alreadyExistsMessage(a)
            } else {
                trainQuestionAnswer(q, a)
                newlySavedMessage(q, a)
            }
        }

        if (deferredAction != null && isAfterEmotionFollowUp(normalized)) {
            savePhraseIfNew(cleanInput)
            return executeDeferredAction()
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
                    return "जी सर, इस प्रश्न का उत्तर है ${foundPair.second}"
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
            return "जी सर, प्रश्न है $q और उत्तर है $a"
        }

        if (isQuestionPrompt(normalized)) {
            pendingQuestion = null
            trainingStage = "WAITING_QUESTION"
            return "जी सर, कृपया प्रश्न बताइए"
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
            if (looksLikeStandaloneCommandOrQuestion(normalized)) {
                val action = detectActionType(normalized)
                return askWaitingChoice(action, cleanInput)
            }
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
                "${alreadyExistsMessage(findTrainedAnswer(normalized))}। अब नया उत्तर बताना चाहें तो बताइए"
            } else {
                "जी सर, मैंने इसे प्रश्न के रूप में याद रख लिया है। अब इसका उत्तर बताइए"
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
                return "जी सर, यह पता सेव है $addressAnswer"
            }
            return noDataActiveReply("पता")
        }

        if (timeKeywords.any { it in normalized }) {
            return formatTimeReply()
        }

        if (dayKeywords.any { it in normalized }) {
            return formatDayReply()
        }

        if (dateKeywords.any { it in normalized }) {
            return formatDateReply()
        }

        val marcoReply = handleMarcoSelfRules(normalized)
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
