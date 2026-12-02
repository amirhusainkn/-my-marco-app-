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
    private var lastHelpTopic: String? = null

    private var deferredAction: String? = null
    private var deferredRawQuery: String? = null
    private var heldPendingAction: String? = null
    private var heldPendingRawQuery: String? = null
    private var awaitingWaitingChoice: Boolean = false

    private var awaitingDeleteConfirmation: Boolean = false
    private var candidateDeleteQaPair: Pair<String, String>? = null
    private var candidateDeletePhrase: String? = null
    private var candidateDeleteUseLastFallback: Boolean = false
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
                Regex(
                    "^(?:dekho[,\\s]+|देखो[,\\s]+|bhai[,\\s]+|भाई[,\\s]+|marco[,\\s]+|marko[,\\s]+|मार्को[,\\s]+|bhai marco[,\\s]+|मार्को भाई[,\\s]+|marco dekho[,\\s]+|मार्को देखो[,\\s]+|marko dekho[,\\s]+)+",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .trim()
    }

    private fun cleanTrailingSaveOrTimePhrases(text: String): String {
        return text.trim()
            .replace(
                Regex(
                    "(?:[,\\s]+)?(?:waqt aane par iska jawab batana|waqt aane par jawab batana|वक्त आने पर इसे इसका जवाब बताना|वक़्त आने पर इसे इसका जवाब बताना|वक्त आने पर इसका जवाब बताना|वक़्त आने पर इसका जवाब बताना|वक्त आने पर जवाब बताना|वक़्त आने पर जवाब बताना)$",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .removeSuffix(",")
            .trim()
    }

    private fun extractSaveFactCommand(raw: String): Pair<String, String>? {
        val trimmed = cleanTrailingSaveOrTimePhrases(raw.trim())

        val prefixSaveRegex = Regex(
            pattern = "^(?:dekho[,\\s]+|देखो[,\\s]+|bhai[,\\s]+|भाई[,\\s]+|marco[,\\s]+|marko[,\\s]+|मार्को[,\\s]+|bhai marco[,\\s]+|मार्को भाई[,\\s]+)*(?:yeh save karo|ye save karo|ise save karo|save karo|save kar lo|yeh yaad rakho|ye yaad rakho|yaad rakho|यह सेव करो|ये सेव करो|इसे सेव करो|सेव करो|सेव कर लो|यह याद रखो|ये याद रखो|याद रखो)[,\\s]+(?:yeh|ye|yah|यह|ये)?\\s*(.+)$",
            options = setOf(RegexOption.IGNORE_CASE)
        )

        val suffixSaveRegex = Regex(
            pattern = "^(.+?)\\s*(?:,)?\\s*(?:yeh save karo|ye save karo|ise save karo|save karo|save kar lo|yeh yaad rakho|ye yaad rakho|yaad rakho|यह सेव करो|ये सेव करो|इसे सेव करो|सेव करो|सेव कर लो|यह याद रखो|ये याद रखो|याद रखो)$",
            options = setOf(RegexOption.IGNORE_CASE)
        )

        val rawFactPart = when {
            prefixSaveRegex.containsMatchIn(trimmed) -> {
                prefixSaveRegex.find(trimmed)?.groupValues?.get(1)?.trim()
            }
            else -> {
                val stripped = stripLeadingMarcoCall(trimmed)
                suffixSaveRegex.find(stripped)?.groupValues?.get(1)?.trim()
            }
        }?.let { cleanTrailingSaveOrTimePhrases(it) }?.removeSuffix(",")?.removePrefix(",")?.trim()

        if (rawFactPart.isNullOrEmpty()) return null

        val factRaw = stripLeadingMarcoCall(rawFactPart)
        val factNorm = normalizeText(factRaw)

        val derivedQuestion = when {
            "मेरा नाम" in factNorm || "mera naam" in factNorm || ("नाम" in factNorm && ("आमिर" in factNorm || "aamir" in factNorm)) ->
                "मेरा नाम क्या है"
            "कहाँ रहता" in factNorm || "कहा रहता" in factNorm || "रहता हूँ" in factNorm || "रहता हुं" in factNorm || "रहते हैं" in factNorm || "कन्नौज" in factNorm || "kannauj" in factNorm ->
                "मैं कहाँ रहता हूँ"
            "मेरा गांव" in factNorm || "मेरा गाँव" in factNorm || "mera gaon" in factNorm || "mera gaanv" in factNorm ->
                "मेरे गांव का नाम क्या है"
            else -> {
                val meraTopicMatch = Regex("^(?:मेरा|mera)\\s+([\\p{L}\\p{N}_]+)\\s+(.+?)(?:\\s+(?:है|hain|hai))?$", RegexOption.IGNORE_CASE).find(factRaw)
                if (meraTopicMatch != null) {
                    val topic = meraTopicMatch.groupValues[1].trim()
                    "मेरा $topic क्या है"
                } else {
                    factRaw
                }
            }
        }

        val formattedAnswer = when {
            "मेरा नाम" in factNorm || "mera naam" in factNorm -> {
                val hasHussain = "हुसैन" in factRaw || "hussain" in factNorm || "husain" in factNorm
                if (hasHussain) {
                    "तुम्हारा नाम आमिर हुसैन है"
                } else {
                    val cleanedNamePart = factRaw
                        .replace(Regex("^(?:मेरा नाम है|मेरा नाम|mera naam hai|mera naam)\\s+", RegexOption.IGNORE_CASE), "")
                        .replace(Regex("\\s+है$", RegexOption.IGNORE_CASE), "")
                        .trim()
                    if ("आमिर" in cleanedNamePart || "aamir" in normalizeText(cleanedNamePart)) {
                        "तुम्हारा नाम आमिर हुसैन है"
                    } else if (cleanedNamePart.isNotEmpty()) {
                        "तुम्हारा नाम $cleanedNamePart है"
                    } else {
                        "तुम्हारा नाम आमिर हुसैन है"
                    }
                }
            }
            "कन्नौज" in factNorm || "kannauj" in factNorm ->
                "सर आप कन्नौज में रहते हैं"
            else -> {
                val meraGaonMatch = Regex("^(?:मेरा|mera)\\s+(?:गांव|गाँव|gaon|gaanv)\\s+(.+?)(?:\\s+(?:है|hain|hai))?$", RegexOption.IGNORE_CASE).find(factRaw)
                val meraTopicMatch = Regex("^(?:मेरा|mera)\\s+([\\p{L}\\p{N}_]+)\\s+(.+?)(?:\\s+(?:है|hain|hai))?$", RegexOption.IGNORE_CASE).find(factRaw)
                when {
                    meraGaonMatch != null -> {
                        val gaonName = meraGaonMatch.groupValues[1].trim()
                        "आपके गांव का नाम $gaonName है"
                    }
                    meraTopicMatch != null -> {
                        val topic = meraTopicMatch.groupValues[1].trim()
                        val value = meraTopicMatch.groupValues[2].trim()
                        "आपका $topic $value है"
                    }
                    else ->
                        factRaw
                }
            }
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
        return prepareGeneralDeletePrompt()
    }

    if (isAskingForHelpHowToReply(normalized)) {
        val requestedLang = extractRequestedLanguageForHelp(normalized)
            ?: when (speakerRef?.getLanguageMode()) {
                "en" -> "en"
                "ur" -> "ur"
                else -> "hi"
            }
        val topic = when {
            "ठीक" in normalized || "हाल" in normalized || "well" in normalized -> "WELL"
            "प्लान" in normalized || "plan" in normalized || "दिन" in normalized -> "PLAN"
            else -> lastHelpTopic
        }
        return buildSuggestedReplyByLanguage(requestedLang, topic)
    }

    val morningReply = isMorningRoutineOrGoodbye(normalized)
    if (morningReply != null) {
        return morningReply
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
