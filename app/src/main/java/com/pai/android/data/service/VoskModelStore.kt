package com.pai.android.data.service

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Локальные модели Vosk для офлайн-распознавания.
 *
 * Модель уже используется детектором wake word; тот же каталог служит
 * запасным распознавателем для сохранённых аудиозаписей, когда системный
 * SpeechRecognizer не принимает файловый источник.
 */
@Singleton
class VoskModelStore @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val mutex = Mutex()

    fun existingModelDir(language: String): File? {
        val name = modelName(language) ?: return null
        val dir = File(context.filesDir, "vosk_models/$name")
        return dir.takeIf { it.isDirectory && it.listFiles()?.isNotEmpty() == true }
    }

    suspend fun ensureModelDir(language: String): File? = withContext(Dispatchers.IO) {
        val name = modelName(language) ?: return@withContext null
        mutex.withLock {
            val dir = File(context.filesDir, "vosk_models/$name")
            if (dir.isDirectory && dir.listFiles()?.isNotEmpty() == true) {
                return@withLock dir
            }
            downloadAndExtract(name, dir)
        }
    }

    private suspend fun downloadAndExtract(name: String, dir: File): File? {
        val parent = dir.parentFile ?: return null
        parent.mkdirs()
        val zip = File(parent, "$name.zip")
        return try {
            var downloaded = false
            for (source in listOf("$MODEL_BASE/$name.zip", "$MODEL_MIRROR/$name.zip")) {
                if (downloadZip(source, zip)) {
                    downloaded = true
                    break
                }
            }
            if (!downloaded) {
                return null
            }
            unzip(zip, parent)
            dir.takeIf { it.isDirectory && it.listFiles()?.isNotEmpty() == true }
        } catch (e: Exception) {
            Log.e(TAG, "Vosk model download failed", e)
            null
        } finally {
            runCatching { zip.delete() }
        }
    }

    private fun downloadZip(url: String, target: File): Boolean {
        Log.i(TAG, "Downloading Vosk model from $url")
        return try {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 120_000
                instanceFollowRedirects = true
            }
            try {
                if (connection.responseCode !in 200..299) {
                    Log.e(TAG, "HTTP ${connection.responseCode} for $url")
                    return false
                }
                connection.inputStream.use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
                target.length() > 1_000_000
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Download failed from $url: ${e.message}")
            false
        }
    }

    private fun unzip(zip: File, outputDir: File) {
        val root = outputDir.canonicalFile
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            var entry = input.nextEntry
            while (entry != null) {
                val target = File(root, entry.name).canonicalFile
                val inside = target.path == root.path ||
                    target.path.startsWith(root.path + File.separator)
                if (inside) {
                    if (entry.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { output -> input.copyTo(output) }
                    }
                }
                input.closeEntry()
                entry = input.nextEntry
            }
        }
    }

    companion object {
        private const val TAG = "VoskModelStore"
        private const val MODEL_BASE = "https://alphacephei.com/vosk/models"
        private const val MODEL_MIRROR =
            "https://github.com/kercre123/vosk-models/raw/main"
        const val MODEL_RU = "vosk-model-small-ru-0.22"
        const val MODEL_EN = "vosk-model-small-en-us-0.15"

        /** null — для этого языка офлайн-модели нет. */
        fun modelName(language: String?): String? {
            val lang = language?.trim()?.lowercase().orEmpty()
            return when {
                lang.startsWith("en") -> MODEL_EN
                lang.startsWith("ru") || lang.isBlank() -> MODEL_RU
                else -> null
            }
        }
    }
}
