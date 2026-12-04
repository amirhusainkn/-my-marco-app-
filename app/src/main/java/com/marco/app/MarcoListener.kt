package com.marco.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.Proxy
import java.util.zip.ZipInputStream
import org.json.JSONObject

class MarcoListener(
    private val context: Context,
    private val onStatus: (String) -> Unit,
    private val onResult: (String) -> Unit
) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListeningActive = false
    private var isPaused = false
    private var isDestroyed = false
    private var errorRetryCount = 0

    private var voskModel: Any? = null
    private var voskService: Any? = null
    private var voskAvailable = false

    init {
        initVoskIfAvailable()
        initSystemRecognizer()
        postStatus("Ready")
    }

    private fun postStatus(status: String) {
        if (!isDestroyed) {
            mainHandler.post { onStatus(status) }
        }
    }

    private fun postResult(text: String) {
        if (!isDestroyed) {
            mainHandler.post { onResult(text) }
        }
    }

    private fun findModelEntryInAssets(basePath: String = "vosk_models"): String? {
        return try {
            val entries = appContext.assets.list(basePath) ?: return null
            for (entry in entries) {
                val fullPath = if (basePath.isEmpty()) entry else "$basePath/$entry"
                if (isValidModelFolder(fullPath) || entry.endsWith(".zip", ignoreCase = true)) {
                    return fullPath
                }
                val nested = findModelEntryInAssets(fullPath)
                if (nested != null) return nested
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun copyAssetDirRecursively(assetPath: String, targetDir: File) {
        val children = appContext.assets.list(assetPath)
        if (children == null || children.isEmpty()) {
            if (!targetDir.parentFile?.exists()!!) {
                targetDir.parentFile?.mkdirs()
            }
            appContext.assets.open(assetPath).use { input ->
                FileOutputStream(targetDir).use { output ->
                    input.copyTo(output)
                }
            }
        } else {
            if (!targetDir.exists()) targetDir.mkdirs()
            for (child in children) {
                copyAssetDirRecursively("$assetPath/$child", File(targetDir, child))
            }
        }
    }

    private fun unzipArchive(zipStream: InputStream, destDir: File) {
        if (!destDir.exists()) destDir.mkdirs()
        val canonicalDest = destDir.canonicalPath
        ZipInputStream(zipStream).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = File(destDir, entry.name)
                if (!outFile.canonicalPath.startsWith(canonicalDest + File.separator)) {
                    entry = zis.nextEntry
                    continue
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos ->
                        zis.copyTo(fos)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    private fun isValidModelFolder(path: String): Boolean {
        return try {
            val files = appContext.assets.list(path) ?: return false
            files.any { it == "am" || it == "conf" || it == "graph" || it == "ivector" }
        } catch (_: Exception) {
            false
        }
    }

    private fun prepareLocalModelPath(): String? {
        val assetEntry = findModelEntryInAssets() ?: return null
        val modelsRoot = File(appContext.filesDir, "vosk_model_dir")
        if (!modelsRoot.exists()) modelsRoot.mkdirs()

        return try {
            if (assetEntry.endsWith(".zip", ignoreCase = true)) {
                val targetFolder = File(modelsRoot, "extracted_model")
                if (!targetFolder.exists() || targetFolder.listFiles().isNullOrEmpty()) {
                    appContext.assets.open(assetEntry).use { zipInput ->
                        unzipArchive(zipInput, targetFolder)
                    }
                }
                targetFolder.absolutePath
            } else {
                val targetFolder = File(modelsRoot, File(assetEntry).name)
                if (!targetFolder.exists() || targetFolder.listFiles().isNullOrEmpty()) {
                    copyAssetDirRecursively(assetEntry, targetFolder)
                }
                targetFolder.absolutePath
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun initVoskIfAvailable() {
        try {
            val modelPath = prepareLocalModelPath() ?: return
            val modelClass = Class.forName("org.vosk.Model")
            val ctor = modelClass.getConstructor(String::class.java)
            voskModel = ctor.newInstance(modelPath)
            voskAvailable = voskModel != null
        } catch (_: Throwable) {
            voskModel = null
            voskAvailable = false
        }
    }

    private fun initSystemRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) return
        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(appContext).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    errorRetryCount = 0
                    postStatus("Listening to you...")
                }

                override fun onBeginningOfSpeech() {
                    postStatus("Hearing you...")
                }

                override fun onRmsChanged(rmsdB: Float) {}

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    postStatus("Thinking...")
                }

                override fun onError(error: Int) {
                    isListeningActive = false
                    if (isPaused || isDestroyed) {
                        postStatus("Paused")
                        return
                    }
                    scheduleRetryAfterError()
                }

                override fun onResults(results: Bundle?) {
                    isListeningActive = false
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val bestMatch = matches?.firstOrNull()?.trim().orEmpty()
                    if (bestMatch.isNotEmpty()) {
                        errorRetryCount = 0
                        postStatus("Thinking...")
                        postResult(bestMatch)
                    } else if (!isPaused && !isDestroyed) {
                        scheduleRetryAfterError()
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val partial = matches?.firstOrNull()?.trim().orEmpty()
                    if (partial.isNotEmpty()) {
                        postStatus("Hearing you...")
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun scheduleRetryAfterError() {
        if (isPaused || isDestroyed) return
        errorRetryCount = (errorRetryCount + 1).coerceAtMost(5)
        val delayMs = (1200L * errorRetryCount).coerceIn(1200L, 4500L)
        postStatus("Listening to you...")
        mainHandler.removeCallbacksAndMessages(RETRY_TOKEN)
        mainHandler.postDelayed({
            if (!isPaused && !isDestroyed && !isListeningActive) {
                startListening()
            }
        }, RETRY_TOKEN, delayMs)
    }

    private fun startVoskListening(): Boolean {
        if (!voskAvailable || voskModel == null) return false
        return try {
            val recClass = Class.forName("org.vosk.Recognizer")
            val recCtor = recClass.getConstructor(voskModel!!.javaClass, Float::class.javaPrimitiveType)
            val recognizer = recCtor.newInstance(voskModel, 16000.0f)

            val serviceClass = Class.forName("org.vosk.android.SpeechService")
            val listenerInterface = Class.forName("org.vosk.android.RecognitionListener")

            val proxyListener = java.lang.reflect.Proxy.newProxyInstance(
                listenerInterface.classLoader,
                arrayOf(listenerInterface)
            ) { _, method, args ->
                when (method.name) {
                    "onPartialResult" -> {
                        val text = extractVoskText(args?.firstOrNull() as? String, "partial")
                        if (text.isNotEmpty()) postStatus("Hearing you...")
                    }
                    "onResult", "onFinalResult" -> {
                        val text = extractVoskText(args?.firstOrNull() as? String, "text")
                        if (text.isNotEmpty()) {
                            errorRetryCount = 0
                            postStatus("Thinking...")
                            postResult(text)
                        }
                    }
                    "onError" -> {
                        if (!isPaused && !isDestroyed) {
                            scheduleRetryAfterError()
                        }
                    }
                }
                null
            }

            val svcCtor = serviceClass.getConstructor(recClass, Float::class.javaPrimitiveType)
            val service = svcCtor.newInstance(recognizer, 16000.0f)
            val startMethod = serviceClass.getMethod("startListening", listenerInterface)
            startMethod.invoke(service, proxyListener)
            voskService = service
            isListeningActive = true
            postStatus("Listening to you...")
            true
        } catch (_: Throwable) {
            voskService = null
            false
        }
    }

    private fun extractVoskText(rawJson: String?, fieldName: String): String {
        if (rawJson.isNullOrBlank()) return ""
        return try {
            val obj = JSONObject(rawJson)
            obj.optString(fieldName, "").trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun stopVoskService() {
        try {
            voskService?.let { svc ->
                svc.javaClass.getMethod("stop").invoke(svc)
                svc.javaClass.getMethod("shutdown").invoke(svc)
            }
        } catch (_: Throwable) {
        } finally {
            voskService = null
        }
    }

    fun startListening() {
        if (isDestroyed) return
        isPaused = false
        mainHandler.removeCallbacksAndMessages(RETRY_TOKEN)

        if (startVoskListening()) {
            return
        }

        if (speechRecognizer == null) {
            initSystemRecognizer()
        }

        val recognizer = speechRecognizer
        if (recognizer == null) {
            postStatus("Ready")
            return
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }

        try {
            recognizer.cancel()
            isListeningActive = true
            postStatus("Listening to you...")
            recognizer.startListening(intent)
        } catch (_: Exception) {
            isListeningActive = false
            scheduleRetryAfterError()
        }
    }

    fun pauseListening() {
        isPaused = true
        isListeningActive = false
        mainHandler.removeCallbacksAndMessages(RETRY_TOKEN)
        stopVoskService()
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
        } catch (_: Exception) {
        }
        postStatus("Paused")
    }

    fun destroy() {
        isDestroyed = true
        isListeningActive = false
        mainHandler.removeCallbacksAndMessages(null)
        stopVoskService()
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        } finally {
            speechRecognizer = null
        }
    }

    companion object {
        private const val RETRY_TOKEN = "marco_listener_retry_token"
    }
}

