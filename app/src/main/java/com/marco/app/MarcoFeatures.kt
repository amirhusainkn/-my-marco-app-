import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MARCO_PREFS_NAME = "marco_memory_prefs"
private const val QA_SET_KEY = "marco_saved_qa_entries"
private const val LEARNED_DATE_PREFIX = "marco_learned_date_"

private var pendingConfirmQuestion: String? = null
private var pendingConfirmAnswer: String? = null
private var awaitingSaveConfirmation: Boolean = false

private var pendingDeleteQuestion: String? = null
private var pendingDeleteAnswer: String? = null
private var awaitingDeleteConfirmation: Boolean = false

private var lastSavedPair: Pair<String, String>? = null
private var lastPresentedQaPair: Pair<String, String>? = null

private val cancelSavePhrases = listOf(
    "नहीं मार्को", "नहीं सेव करना", "यह नहीं सेव करना", "इसे नहीं सेव करना",
    "ऐसा न करो", "ऐसा मत करो", "मत करो इसे सेव", "इसे सेव मत करो",
    "सेव मत करो", "मत करो", "इसकी जरूरत नहीं", "इसकी ज़रूरत नहीं",
    "हमारी जरूरत नहीं", "हमारी ज़रूरत नहीं", "रहने दो", "कैंसिल", "रद्द करो",
    "nahi marco", "nahi save karna", "yeh nahi save karna", "ise nahi save karna",
    "aisa na karo", "aisa mat karo", "mat karo ise save", "save mat karo",
    "mat karo", "iski zaroorat nahi", "hamari zaroorat nahi", "rehne do", "cancel"
)

private val confirmSavePhrases = listOf(
    "हाँ", "हां", "यस", "yes", "ओके", "ok", "okay",
    "ठीक है", "ठीक है कर दो", "सेव कर दो", "कर दो", "बिल्कुल", "जी सर",
    "haan", "kar do", "save kar do", "theek hai kar do", "bilkul", "ji sir"
)

private val askToneKeywords = listOf(
    "बताओ", "बताना", "बताइए", "बताओ जरा", "बताओ ज़रा", "बताना जरा", "बताना ज़रा",
    "क्या है", "क्या हैं", "कौन है", "कौन हैं", "कौन सा", "कौन सी",
    "किस तरह का", "किस तरह की", "क्या नंबर",
    "कितना है", "कितनी है", "कितने हैं", "कितने बजे",
    "कहाँ है", "कहाँ हैं", "कब है", "कैसे है", "दिखाओ", "दिखाना",
    "कृपया बताइए", "जानकारी दीजिए", "क्या रिकॉर्ड",
    "tell me", "what is", "what's", "who is", "how much", "how many",
    "where is", "show me", "details please", "kya hai", "batao na", "zara batana"
)

private val learnedWhenPhrases = listOf(
    "यह कब सीखा", "ये कब सीखा", "कब सीखा", "कब सीखा था", "कब सीखा है",
    "कब बताया था", "कब सेव किया", "कब याद किया", "किस तारीख को सीखा",
    "kab seekha", "kab sikhaya", "kab bataya tha", "kab save kiya"
)

private fun marcoPrefs(context: Context) =
    context.applicationContext.getSharedPreferences(MARCO_PREFS_NAME, Context.MODE_PRIVATE)

private fun normalizeMarcoText(input: String): String {
    return input
        .lowercase(Locale.ROOT)
        .replace(Regex("[?？।!.,:;\"'\\-()\\[\\]{}]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
}

private fun currentDateLabel(): String {
    val sdf = SimpleDateFormat("dd MMM yyyy", Locale("hi", "IN"))
    return sdf.format(Date())
}

private fun saveLearnedDateForQuestion(context: Context, question: String) {
    val normQ = normalizeMarcoText(question)
    if (normQ.isBlank()) return
    val prefs = marcoPrefs(context)
    val key = LEARNED_DATE_PREFIX + normQ.hashCode()
    if (!prefs.contains(key)) {
        prefs.edit().putString(key, currentDateLabel()).apply()
    }
}

private fun getLearnedDateForQuestion(context: Context, question: String): String? {
    val normQ = normalizeMarcoText(question)
    if (normQ.isBlank()) return null
    return marcoPrefs(context).getString(LEARNED_DATE_PREFIX + normQ.hashCode(), null)
}

private fun removeLearnedDateForQuestion(context: Context, question: String) {
    val normQ = normalizeMarcoText(question)
    if (normQ.isBlank()) return
    marcoPrefs(context).edit().remove(LEARNED_DATE_PREFIX + normQ.hashCode()).apply()
}

private fun isDuplicateEntry(context: Context, question: String, answer: String): Boolean {
    val qNorm = normalizeMarcoText(question)
    val aNorm = normalizeMarcoText(answer)
    val entries = marcoPrefs(context).getStringSet(QA_SET_KEY, emptySet()) ?: return false
    return entries.any { entry ->
        val sep = entry.indexOf("::")
        if (sep <= 0) false
        else {
            val savedQ = normalizeMarcoText(entry.substring(0, sep))
            val savedA = normalizeMarcoText(entry.substring(sep + 2))
            savedQ == qNorm && savedA == aNorm
        }
    }
}

private fun trainQuestionAnswerInternal(context: Context, question: String, answer: String) {
    val prefs = marcoPrefs(context)
    val currentSet = (prefs.getStringSet(QA_SET_KEY, emptySet()) ?: emptySet()).toMutableSet()
    val qNorm = normalizeMarcoText(question)
    currentSet.removeAll { entry ->
        val sep = entry.indexOf("::")
        sep > 0 && normalizeMarcoText(entry.substring(0, sep)) == qNorm
    }
    currentSet.add("${question.trim()}::${answer.trim()}")
    prefs.edit().putStringSet(QA_SET_KEY, currentSet).apply()
}

private fun saveQaWithDate(context: Context, question: String, answer: String): Boolean {
    val cleanQ = question.trim()
    val cleanA = answer.trim()
    if (cleanQ.isBlank() || cleanA.isBlank()) return false
    if (isDuplicateEntry(context, cleanQ, cleanA)) return false

    trainQuestionAnswerInternal(context, cleanQ, cleanA)
    saveLearnedDateForQuestion(context, cleanQ)
    lastSavedPair = cleanQ to cleanA
    lastPresentedQaPair = cleanQ to cleanA
    return true
}

private fun stripSpeakerPrefix(text: String): String {
    return text.trim()
        .replace(
            Regex(
                "^(?:dekho[,\\s]+|देखो[,\\s]+|bhai[,\\s]+|भाई[,\\s]+|marco[,\\s]+|marko[,\\s]+|mark[,\\s]+|मार्को[,\\s]+|मार्क[,\\s]+|bhai marco[,\\s]+|मार्को भाई[,\\s]+)+",
                RegexOption.IGNORE_CASE
            ),
            ""
        )
        .replace(
            Regex(
                "(?:[,\\s]+)?(?:यह सेव करो|ये सेव करो|इसे सेव करो|सेव करो|सेव कर लो|यह याद रखो|याद रखो|yeh save karo|ye save karo|ise save karo|save karo|yaad rakho)$",
                RegexOption.IGNORE_CASE
            ),
            ""
        )
        .trim()
}

private fun isAskOrQueryTone(rawText: String): Boolean {
    val norm = normalizeMarcoText(rawText)
    if (norm.endsWith("?") || norm.endsWith("？")) return true
    return askToneKeywords.any { kw ->
        val kwNorm = normalizeMarcoText(kw)
        kwNorm.isNotEmpty() && (norm == kwNorm || norm.startsWith("$kwNorm ") || norm.endsWith(" $kwNorm") || " $kwNorm " in " $norm ")
    }
}

private fun isLearnedWhenQuery(rawText: String): Boolean {
    val norm = normalizeMarcoText(rawText)
    return learnedWhenPhrases.any { phrase ->
        val pNorm = normalizeMarcoText(phrase)
        pNorm.isNotEmpty() && (pNorm in norm || norm in pNorm)
    }
}

private fun extractSubjectFromQuery(rawText: String): String {
    val cleaned = stripSpeakerPrefix(rawText)
        .replace(Regex("[?？।!]+$"), "")
        .trim()
    val withoutQuestionWords = cleaned
        .replace(
            Regex(
                "^(?:मुझे बताओ कि|मुझे बताओ|बताओ कि|बताओ जरा|बताओ ज़रा|बताओ|बताना जरा|बताना ज़रा|बताना|बताइए|क्या है|क्या हैं|कौन है|कौन हैं|कौन सा|कौन सी|किस तरह का|किस तरह की|कितना है|कितनी है|कितने हैं|कहाँ है|कहाँ हैं|कब है|कैसे है|दिखाओ|दिखाना|tell me|what is|what's|who is|where is|how much|how many|show me)\\s+",
                RegexOption.IGNORE_CASE
            ),
            ""
        )
        .replace(
            Regex(
                "\\s+(?:क्या है|क्या हैं|कौन है|कौन हैं|कौन सा|कौन सी|किस तरह का|किस तरह की|कितना है|कितनी है|कितने हैं|कहाँ है|कहाँ हैं|बताओ|बताना|बताइए|क्या हुआ है)$",
                RegexOption.IGNORE_CASE
            ),
            ""
        )
        .trim()
    return if (withoutQuestionWords.isNotEmpty()) withoutQuestionWords else cleaned
}

private fun buildQaFromStatement(rawText: String): Pair<String, String>? {
    val cleaned = stripSpeakerPrefix(rawText)
    if (cleaned.isEmpty() || isAskOrQueryTone(cleaned)) return null

    val meraNaamMatch = Regex("^(?:मेरा नाम|mera naam)\\s+(.+?)\\s+(?:है|hain|hai)$", RegexOption.IGNORE_CASE)
        .find(cleaned)
    if (meraNaamMatch != null) {
        val value = meraNaamMatch.groupValues[1].trim()
        if (value.isNotEmpty()) {
            return "मेरा नाम क्या है" to "सर आपका नाम $value है"
        }
    }

    val kisiKaNaamMatch = Regex("^(.+?)\\s+(?:का नाम|ka naam)\\s+(.+?)\\s+(?:है|hain|hai)$", RegexOption.IGNORE_CASE)
        .find(cleaned)
    if (kisiKaNaamMatch != null) {
        val owner = kisiKaNaamMatch.groupValues[1].trim()
        val valName = kisiKaNaamMatch.groupValues[2].trim()
        if (owner.isNotEmpty() && valName.isNotEmpty()) {
            val fixedOwner = owner.replace(Regex("^मेरे\\b"), "आपके").replace(Regex("^मेरा\\b"), "आपका")
            return "$owner का नाम क्या है" to "सर $fixedOwner का नाम $valName है"
        }
    }

    val statementMatch = Regex("^(.+?)\\s+(?:है|hain|hai)$", RegexOption.IGNORE_CASE)
        .find(cleaned)
    if (statementMatch != null) {
        val subject = statementMatch.groupValues[1].trim()
        if (subject.isNotEmpty() && !subject.contains("क्या") && !subject.contains("kya")) {
            return "$subject क्या है" to "सर $subject है"
        }
    }

    return null
}

private fun applyCorrectionIfAny(rawInput: String): Pair<String, String>? {
    val trimmed = stripSpeakerPrefix(rawInput)
    val correctionMarkers = listOf(
        "यह मेरा नाम नहीं है", "ये मेरा नाम नहीं है", "मेरा नाम नहीं है",
        "बल्कि", "बदले में", "सही करो", "यह मेरे अब्बू का नाम", "मेरे अब्बू का नाम"
    )
    val hasMarker = correctionMarkers.any { normalizeMarcoText(it) in normalizeMarcoText(trimmed) }
    if (!hasMarker) return null

    val abbuMatch = Regex("(?:मेरे अब्बू का नाम|अब्बू का नाम)\\s+(.+?)(?:\\s+(?:है|तो अब सेव कर लो|सेव कर लो))?$", RegexOption.IGNORE_CASE)
        .find(trimmed)
    if (abbuMatch != null) {
        val abbuName = abbuMatch.groupValues[1].trim()
        if (abbuName.isNotEmpty()) {
            return "मेरे अब्बू का नाम क्या है" to "सर आपके अब्बू का नाम $abbuName है"
        }
    }

    return buildQaFromStatement(trimmed)
}

private fun requestSaveConfirmation(question: String, answer: String): String {
    pendingConfirmQuestion = question
    pendingConfirmAnswer = answer
    awaitingSaveConfirmation = true
    return "सर, मैं यह सेव कर रहा हूँ: '$answer' — क्या सर मैं कर दूँ?"
}

private fun clearPendingSaveConfirmation() {
    pendingConfirmQuestion = null
    pendingConfirmAnswer = null
    awaitingSaveConfirmation = false
}

private fun handlePendingSaveConfirmation(context: Context, rawInput: String): String? {
    if (!awaitingSaveConfirmation) return null
    val norm = normalizeMarcoText(rawInput)

    val correctedPair = applyCorrectionIfAny(rawInput)
    if (correctedPair != null) {
        return requestSaveConfirmation(correctedPair.first, correctedPair.second)
    }

    val isCancel = cancelSavePhrases.any { phrase ->
        val pNorm = normalizeMarcoText(phrase)
        pNorm.isNotEmpty() && (norm == pNorm || pNorm in norm)
    }
    if (isCancel) {
        clearPendingSaveConfirmation()
        return "ठीक है सर, फिर मैं इसे सेव नहीं करता हूँ।"
    }

    val isConfirm = confirmSavePhrases.any { phrase ->
        val pNorm = normalizeMarcoText(phrase)
        pNorm.isNotEmpty() && (norm == pNorm || pNorm in norm)
    }
    if (isConfirm) {
        val q = pendingConfirmQuestion
        val a = pendingConfirmAnswer
        clearPendingSaveConfirmation()
        if (!q.isNullOrBlank() && !a.isNullOrBlank()) {
            val saved = saveQaWithDate(context, q, a)
            return if (saved) {
                "जी सर, सेव कर लिया है: '$a'।"
            } else {
                "सर, यह जानकारी पहले से मेमोरी में मौजूद है, इसलिए दोबारा सेव नहीं की है।"
            }
        }
        return "जी सर, सेव कर दिया गया है।"
    }

    return "सर, बताइए—क्या मैं इसे सेव कर दूँ, या रहने दूँ?"
}

private fun findTrainedAnswerDirect(context: Context, query: String): String? {
    val qNorm = normalizeMarcoText(extractSubjectFromQuery(query))
    val rawNorm = normalizeMarcoText(query)
    val entries = marcoPrefs(context).getStringSet(QA_SET_KEY, emptySet()) ?: return null

    for (entry in entries) {
        val sep = entry.indexOf("::")
        if (sep <= 0) continue
        val originalQ = entry.substring(0, sep).trim()
        val savedQ = normalizeMarcoText(originalQ)
        val savedA = entry.substring(sep + 2).trim()

        val matched = (qNorm.isNotEmpty() && (savedQ == qNorm || qNorm in savedQ || savedQ in qNorm)) ||
            (rawNorm.isNotEmpty() && (savedQ == rawNorm || savedQ in rawNorm))

        if (matched) {
            lastPresentedQaPair = originalQ to savedA
            return savedA
        }
    }
    return null
}

private fun formatUnknownSubjectMessage(rawQuery: String): String {
    val cleaned = stripSpeakerPrefix(rawQuery)
        .replace(Regex("[?？।!]+$"), "")
        .trim()
    val normCleaned = normalizeMarcoText(cleaned)

    val namazMatch = Regex(
        "(?:फज्र|फ़ज्र|जुहर|ज़ुहर|जोहर|असर|मगरिब|मग़रिब|इशा|जुमा|जुम्मा)\\s*(?:की|का|के)?\\s*(?:नमाज|नमाज़)",
        RegexOption.IGNORE_CASE
    ).find(cleaned)
    if (namazMatch != null) {
        val namazLabel = namazMatch.value.trim()
        return "सर, मुझे $namazLabel के बारे में नहीं पता।"
    }

    val subject = extractSubjectFromQuery(rawQuery)
        .replace(Regex("^(?:का|की|के)\\s+"), "")
        .trim()

    return when {
        subject.isNotEmpty() && ("नंबर" in normCleaned || "number" in normCleaned) ->
            "सर, मुझे $subject के बारे में नहीं पता।"
        subject.isNotEmpty() ->
            "सर, मुझे $subject के बारे में नहीं पता।"
        else ->
            "सर, यह बात मुझे नहीं पता।"
    }
}

private fun answerLearnedWhenQuery(context: Context, rawText: String): String {
    val subject = extractSubjectFromQuery(rawText)
    val candidateQ = if (subject.isNotEmpty() && !subject.contains("कब") && !subject.contains("सीखा")) {
        if (subject.endsWith("क्या है")) subject else "$subject क्या है"
    } else {
        lastPresentedQaPair?.first ?: lastSavedPair?.first
    }

    if (!candidateQ.isNullOrBlank()) {
        val dateStr = getLearnedDateForQuestion(context, candidateQ)
        if (!dateStr.isNullOrBlank()) {
            return "सर, आपने यह मुझे $dateStr को बताया था और मैं $dateStr को सीखा।"
        }
    }

    val fallbackDate = lastPresentedQaPair?.first?.let { getLearnedDateForQuestion(context, it) }
        ?: lastSavedPair?.first?.let { getLearnedDateForQuestion(context, it) }
    if (!fallbackDate.isNullOrBlank()) {
        return "सर, आपने यह मुझे $fallbackDate को बताया था और मैं $fallbackDate को सीखा।"
    }

    return "सर, अभी इसके सीखे जाने की तारीख़ का रिकॉर्ड मौजूद नहीं है।"
}

private fun prepareGeneralDeletePrompt(): String {
    val pairToDelete = lastPresentedQaPair ?: lastSavedPair
    if (pairToDelete != null) {
        pendingDeleteQuestion = pairToDelete.first
        pendingDeleteAnswer = pairToDelete.second
        awaitingDeleteConfirmation = true
        return "जी सर, क्या मैं '${pairToDelete.first}' वाला रिकॉर्ड मेमोरी से डिलीट कर دूँ?"
    }
    return "जी सर, अभी डिलीट करने के लिए कोई सेव किया हुआ रिकॉर्ड नहीं मिल रहा है।"
}

private fun deleteConfirmedCandidate(context: Context): Boolean {
    val targetQ = pendingDeleteQuestion
    clearDeleteConfirmationState()
    if (targetQ.isNullOrBlank()) return false

    val targetNorm = normalizeMarcoText(targetQ)
    val prefs = marcoPrefs(context)
    val existingEntries = prefs.getStringSet(QA_SET_KEY, emptySet()) ?: emptySet()
    val updatedEntries = existingEntries.filterNot { entry ->
        val sep = entry.indexOf("::")
        if (sep <= 0) false
        else normalizeMarcoText(entry.substring(0, sep).trim()) == targetNorm
    }.toSet()

    val removedFromPrefs = updatedEntries.size < existingEntries.size
    if (removedFromPrefs) {
        prefs.edit().putStringSet(QA_SET_KEY, updatedEntries).apply()
        removeLearnedDateForQuestion(context, targetQ)
        if (lastSavedPair != null && normalizeMarcoText(lastSavedPair!!.first) == targetNorm) {
            lastSavedPair = null
        }
        if (lastPresentedQaPair != null && normalizeMarcoText(lastPresentedQaPair!!.first) == targetNorm) {
            lastPresentedQaPair = null
        }
    }
    return removedFromPrefs
}

private fun clearDeleteConfirmationState() {
    awaitingDeleteConfirmation = false
    pendingDeleteQuestion = null
    pendingDeleteAnswer = null
}
import android.content.Context

private const val MARCO_LANG_PREFS = "marco_language_prefs"
private const val KEY_ACTIVE_LANG = "marco_active_language"

enum class MarcoLanguage(
    val code: String,
    val assetFolder: String,
    val labelHindi: String
) {
    HINDI("hi", "model-hi", "हिंदी"),
    ENGLISH("en", "model-en-us", "इंग्लिश"),
    URDU("ur", "model-ur", "उर्दू")
}

private fun marcoLangPrefs(context: Context) =
    context.applicationContext.getSharedPreferences(MARCO_LANG_PREFS, Context.MODE_PRIVATE)

fun getActiveMarcoLanguage(context: Context): MarcoLanguage {
    val savedCode = marcoLangPrefs(context).getString(KEY_ACTIVE_LANG, MarcoLanguage.HINDI.code)
    return MarcoLanguage.entries.firstOrNull { it.code == savedCode } ?: MarcoLanguage.HINDI
}

fun setActiveMarcoLanguage(context: Context, language: MarcoLanguage) {
    marcoLangPrefs(context).edit().putString(KEY_ACTIVE_LANG, language.code).apply()
}

fun getMarcoModelAssetPath(context: Context): String {
    return getActiveMarcoLanguage(context).assetFolder
}

fun isAssetFolderPresent(context: Context, folderName: String): Boolean {
    return try {
        val list = context.assets.list(folderName)
        list != null && list.isNotEmpty()
    } catch (_: Exception) {
        false
    }
}

fun handleLanguageSwitchCommand(context: Context, rawText: String): String? {
    val norm = normalizeMarcoText(rawText)

    val wantsHindi = listOf(
        "हिंदी में बताओ", "हिंदी में बात करो", "हिंदी में बोलो", "हिंदी भाषा",
        "hindi mein batao", "hindi me batao", "hindi mein baat karo", "hindi"
    ).any { it in norm }

    val wantsEnglish = listOf(
        "इंग्लिश में बताओ", "इंग्लिश में बात करो", "इंग्लिश में बोलो", "अंग्रेजी में बताओ",
        "english mein batao", "english me batao", "english mein baat karo", "english"
    ).any { it in norm }

    val wantsUrdu = listOf(
        "उर्दू में बताओ", "उर्दू में बात करो", "उर्दू में बोलो", "उर्दू भाषा",
        "urdu mein batao", "urdu me batao", "urdu mein baat karo", "urdu"
    ).any { it in norm }

    val targetLang = when {
        wantsHindi -> MarcoLanguage.HINDI
        wantsEnglish -> MarcoLanguage.ENGLISH
        wantsUrdu -> MarcoLanguage.URDU
        else -> null
    } ?: return null

    if (!isAssetFolderPresent(context, targetLang.assetFolder)) {
        return "सर, अभी ${targetLang.labelHindi} (${targetLang.assetFolder}) की फाइल मौजूद नहीं है।"
    }

    setActiveMarcoLanguage(context, targetLang)
    return when (targetLang) {
        MarcoLanguage.HINDI -> "जी सर, अब मैं हिंदी में बात करूँगा।"
        MarcoLanguage.ENGLISH -> "Yes sir, I will speak in English now."
        MarcoLanguage.URDU -> "جی سر، اب میں اردو میں بات کروں گا۔"
    }
}
