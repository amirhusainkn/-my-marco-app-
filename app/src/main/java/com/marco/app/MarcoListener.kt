package com.marco.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import org.json.JSONObject

class MarcoListener(
    private val context: Context,
    private val onStatus: (String) -> Unit,
    private val onResult: (String) -> Unit
) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private var isListeningActive = false
    private var isPaused = false
    private var isDestroyed = false
    private var errorRetryCount = 0
    private var lastDispatchedText: String = ""
    private var lastDispatchedAt: Long = 0L

    private var voskModel: Any? = null
    private var voskService: Any? = null
    private var voskAvailable = false

    init {
        initVoskIfAvailable()
        postStatus(if (voskAvailable) "Ready (Offline EN-US)" else "Offline model not found")
    }

    private fun postStatus(status: String) {
        if (!isDestroyed) {
            mainHandler.post { onStatus(status) }
        }
    }

    private fun postResult(text: String) {
        if (isDestroyed) return
        val clean = text.trim()
        if (clean.isEmpty()) return

        val now = System.currentTimeMillis()
        if (clean.equals(lastDispatchedText, ignoreCase = true) && (now - lastDispatchedAt) < 1800L) {
            return
        }
        lastDispatchedText = clean
        lastDispatchedAt = now

        mainHandler.post { onResult(clean) }
    }

    private fun findModelEntryInAssets(basePath: String): String? {
        return try {
            val entries = appContext.assets.list(basePath) ?: return null
            if (isValidModelFolder(basePath)) {
                return basePath
            }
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

    private fun resolveModelAssetEntry(): String? {
        val candidates = listOf(
            "model-en-us",
            "vosk_models/model-en-us"
        )

        for (candidate in candidates) {
            if (isValidModelFolder(candidate)) {
                return candidate
            }
            val found = findModelEntryInAssets(candidate)
            if (found != null) return found
        }
        return null
    }

    private fun copyAssetDirRecursively(assetPath: String, targetDir: File) {
        val children = appContext.assets.list(assetPath)
        if (children == null || children.isEmpty()) {
            val parent = targetDir.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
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

    private fun locateModelRootDir(extractedOrCopiedDir: File): File {
        val directMarkers = listOf("am", "conf", "graph", "ivector")
        val hasDirectMarkers = extractedOrCopiedDir.listFiles()?.any { it.name in directMarkers } == true
        if (hasDirectMarkers) return extractedOrCopiedDir

        val subDirs = extractedOrCopiedDir.listFiles()?.filter { it.isDirectory }.orEmpty()
        for (sub in subDirs) {
            val hasSubMarkers = sub.listFiles()?.any { it.name in directMarkers } == true
            if (hasSubMarkers) return sub
        }
        return extractedOrCopiedDir
    }

    private fun prepareLocalModelPath(): String? {
        val assetEntry = resolveModelAssetEntry() ?: return null
        val safeName = assetEntry.replace("/", "_").replace("\\", "_")
        val modelsRoot = File(appContext.filesDir, "vosk_model_dir")
        if (!modelsRoot.exists()) modelsRoot.mkdirs()

        return try {
            if (assetEntry.endsWith(".zip", ignoreCase = true)) {
                val targetFolder = File(modelsRoot, "extracted_$safeName")
                if (!targetFolder.exists() || targetFolder.listFiles().isNullOrEmpty()) {
                    appContext.assets.open(assetEntry).use { zipInput ->
                        unzipArchive(zipInput, targetFolder)
                    }
                }
                locateModelRootDir(targetFolder).absolutePath
            } else {
                val targetFolder = File(modelsRoot, safeName)
                if (!targetFolder.exists() || targetFolder.listFiles().isNullOrEmpty()) {
                    copyAssetDirRecursively(assetEntry, targetFolder)
                }
                locateModelRootDir(targetFolder).absolutePath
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

    private fun scheduleRetryAfterError() {
        if (isPaused || isDestroyed) return
        errorRetryCount = (errorRetryCount + 1).coerceAtMost(5)
        val delayMs = (1200L * errorRetryCount).coerceIn(1200L, 4500L)
        postStatus(if (voskAvailable) "Listening (Offline EN-US)..." else "Offline model not found")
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
            stopVoskService()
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
                        if (text.isNotEmpty() && !isPaused && !isDestroyed) {
                            postStatus("Hearing you (Offline EN-US)...")
                        }
                    }
                    "onResult", "onFinalResult" -> {
                        val text = extractVoskText(args?.firstOrNull() as? String, "text")
                        if (text.isNotEmpty() && !isPaused && !isDestroyed) {
                            isListeningActive = false
                            stopVoskService()
                            errorRetryCount = 0
                            postStatus("Thinking...")
                            postResult(text)
                        }
                    }
                    "onError" -> {
                        isListeningActive = false
                        stopVoskService()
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
            postStatus("Listening (Offline EN-US)...")
            true
        } catch (_: Throwable) {
            voskService = null
            isListeningActive = false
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

        if (startVoskListening()) return

        postStatus(if (!voskAvailable) "Offline model not found" else "Ready (Offline EN-US)")
        scheduleRetryAfterError()
    }

    fun pauseListening() {
        isPaused = true
        isListeningActive = false
        mainHandler.removeCallbacksAndMessages(RETRY_TOKEN)
        stopVoskService()
        postStatus("Paused")
    }

    fun destroy() {
        isDestroyed = true
        isListeningActive = false
        mainHandler.removeCallbacksAndMessages(null)
        stopVoskService()
    }

    companion object {
        private const val RETRY_TOKEN = "marco_listener_retry_token"
    }
}
