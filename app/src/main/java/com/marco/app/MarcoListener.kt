package com.marco.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.zip.ZipInputStream

class MarcoListener(
    private val context: Context,
    private val onStatus: (String) -> Unit,
    private val onResult: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var isPaused = false

    private var voskModel: Any? = null
    private var voskSpeechService: Any? = null
    private var voskReady = false

    init {
        initVoskIfAvailable()
        if (!voskReady) {
            initSystemRecognizer()
        }
    }

    private fun findModelEntryInAssets(): String? {
        return try {
            val entries = context.assets.list("") ?: return null
            entries.firstOrNull { name ->
                name.startsWith("model", ignoreCase = true) ||
                    name.contains("vosk", ignoreCase = true)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun copyAssetDirRecursively(assetPath: String, targetDir: File) {
        val children = context.assets.list(assetPath) ?: return
        if (children.isEmpty()) {
            targetDir.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input ->
                FileOutputStream(targetDir).use { output ->
                    input.copyTo(output)
                }
            }
            return
        }
        targetDir.mkdirs()
        for (child in children) {
            val childAssetPath = if (assetPath.isEmpty()) child else "$assetPath/$child"
            copyAssetDirRecursively(childAssetPath, File(targetDir, child))
        }
    }

    private fun unzipArchive(zipFile: File, targetDir: File) {
        targetDir.mkdirs()
        ZipInputStream(zipFile.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = File(targetDir, entry.name)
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

    private fun isValidModelFolder(dir: File): Boolean {
        return dir.isDirectory && (File(dir, "am").exists() || File(dir, "conf").exists())
    }

    private fun prepareLocalModelPath(): String? {
        val modelsRoot = File(context.filesDir, "vosk_models")
        if (modelsRoot.exists()) {
            modelsRoot.walkTopDown().firstOrNull { isValidModelFolder(it) }?.let {
                return it.absolutePath
            }
        }

        val assetName = findModelEntryInAssets() ?: return null
        val targetBase = File(modelsRoot, assetName.removeSuffix(".zip"))

        try {
            if (assetName.endsWith(".zip", ignoreCase = true)) {
                val tempZip = File(context.cacheDir, assetName)
                context.assets.open(assetName).use { input ->
                    FileOutputStream(tempZip).use { output -> input.copyTo(output) }
                }
                unzipArchive(tempZip, targetBase)
                tempZip.delete()
            } else {
                copyAssetDirRecursively(assetName, targetBase)
            }
        } catch (e: IOException) {
            Log.e("MarcoListener", "Failed to prepare Vosk model", e)
            return null
        }

        val resolvedDir = targetBase.walkTopDown().firstOrNull { isValidModelFolder(it) } ?: targetBase
        return resolvedDir.absolutePath
    }

    private fun initVoskIfAvailable() {
        try {
            val modelPath = prepareLocalModelPath() ?: return
            val modelClass = Class.forName("org.vosk.Model")
            val constructor = modelClass.getConstructor(String::class.java)
            voskModel = constructor.newInstance(modelPath)
            voskReady = true
            Log.d("MarcoListener", "Vosk model loaded: $modelPath")
        } catch (t: Throwable) {
            voskReady = false
            voskModel = null
            Log.w("MarcoListener", "Vosk not active yet, using system fallback: ${t.message}")
        }
    }

    private fun initSystemRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onStatus("Voice recognizer unavailable")
            return
        }
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    onStatus("Listening to you...")
                }

                override fun onBeginningOfSpeech() {
                    onStatus("Hearing you...")
                }

                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    isListening = false
                    onStatus("Thinking...")
                }

                override fun onError(error: Int) {
                    isListening = false
                    if (!isPaused) {
                        mainHandler.postDelayed({ startListening() }, 650)
                    }
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val heard = matches?.firstOrNull()?.trim().orEmpty()
                    if (heard.isNotEmpty() && !isPaused) {
                        onResult(heard)
                    } else if (!isPaused) {
                        startListening()
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun startVoskListening(): Boolean {
        val model = voskModel ?: return false
        return try {
            stopVoskService()
            val recClass = Class.forName("org.vosk.Recognizer")
            val recCtor = recClass.getConstructor(model.javaClass, Float::class.javaPrimitiveType)
            val recognizer = recCtor.newInstance(model, 16000.0f)

            val serviceClass = Class.forName("org.vosk.android.SpeechService")
            val listenerInterface = Class.forName("org.vosk.android.RecognitionListener")

            val proxyListener = Proxy.newProxyInstance(
                listenerInterface.classLoader,
                arrayOf(listenerInterface)
            ) { _, method, args ->
                when (method.name) {
                    "onResult", "onFinalResult" -> {
                        val jsonText = args?.firstOrNull()?.toString().orEmpty()
                        val text = extractVoskText(jsonText, "text")
                        if (text.isNotEmpty() && !isPaused) {
                            stopVoskService()
                            isListening = false
                            mainHandler.post { onResult(text) }
                        }
                    }
                    "onError" -> {
                        isListening = false
                        if (!isPaused) {
                            mainHandler.postDelayed({ startListening() }, 700)
                        }
                    }
                }
                null
            }

            val serviceCtor = serviceClass.getConstructor(recognizer.javaClass, Float::class.javaPrimitiveType)
            val service = serviceCtor.newInstance(recognizer, 16000.0f)
            val startMethod = serviceClass.getMethod("startListening", listenerInterface)
            startMethod.invoke(service, proxyListener)

            voskSpeechService = service
            isListening = true
            onStatus("Listening (Offline Vosk)...")
            true
        } catch (t: Throwable) {
            Log.w("MarcoListener", "Vosk start failed: ${t.message}")
            false
        }
    }

    private fun extractVoskText(json: String, key: String): String {
        val pattern = Regex("\"$key\"\\s*:\\s*\"([^\"]*)\"")
        return pattern.find(json)?.groupValues?.getOrNull(1)?.trim().orEmpty()
    }

    private fun stopVoskService() {
        val service = voskSpeechService ?: return
        try {
            service.javaClass.getMethod("stop").invoke(service)
        } catch (_: Throwable) {
        }
        try {
            service.javaClass.getMethod("shutdown").invoke(service)
        } catch (_: Throwable) {
        }
        voskSpeechService = null
    }

    fun startListening() {
        isPaused = false
        if (isListening) return

        if (voskReady && startVoskListening()) {
            return
        }

        if (speechRecognizer == null) {
            initSystemRecognizer()
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        try {
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            onStatus("Ready")
        }
    }

    fun pauseListening() {
        isPaused = true
        isListening = false
        stopVoskService()
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
        } catch (_: Exception) {
        }
    }

    fun destroy() {
        pauseListening()
        speechRecognizer?.destroy()
        speechRecognizer = null
    }
}
