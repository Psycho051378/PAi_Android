package com.pai.android.agent.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.googlecode.tesseract.android.TessBaseAPI
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Локальный OCR через Tesseract. Изображение не покидает телефон.
 *
 * Модели rus/eng лежат в assets/tessdata и один раз копируются в
 * filesDir/tesseract/tessdata, как ожидает TessBaseAPI.
 */
@Singleton
class LocalOcr @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val mutex = Mutex()

    suspend fun recognize(file: File, language: String): String? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val model = modelFor(language)
            val dataDir = ensureModels() ?: return@withLock null
            var original: Bitmap? = null
            var scaled: Bitmap? = null
            var api: TessBaseAPI? = null
            try {
                original = BitmapFactory.decodeFile(file.absolutePath) ?: return@withLock null
                scaled = scaleDown(original)
                api = TessBaseAPI()
                if (!api.init(dataDir.absolutePath, model)) {
                    Log.e(TAG, "Tesseract init failed for $model")
                    return@withLock null
                }
                api.setImage(scaled)
                api.getUTF8Text().trim().ifBlank { null }
            } catch (e: Exception) {
                Log.e(TAG, "Local OCR failed", e)
                null
            } finally {
                runCatching { api?.recycle() }
                if (scaled !== original) runCatching { scaled?.recycle() }
                runCatching { original?.recycle() }
            }
        }
    }

    private fun scaleDown(source: Bitmap): Bitmap {
        val maxSide = maxOf(source.width, source.height)
        if (maxSide <= MAX_SIDE) return source
        val ratio = MAX_SIDE.toFloat() / maxSide
        return Bitmap.createScaledBitmap(
            source,
            (source.width * ratio).toInt().coerceAtLeast(1),
            (source.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun ensureModels(): File? {
        val root = File(context.filesDir, "tesseract")
        val tessdata = File(root, "tessdata").apply { mkdirs() }
        for (model in MODELS) {
            val target = File(tessdata, "$model.traineddata")
            if (target.isFile && target.length() > 500_000) continue
            val copied = runCatching {
                context.assets.open("tessdata/$model.traineddata").use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                target.length() > 500_000
            }.getOrDefault(false)
            if (!copied) {
                Log.e(TAG, "Cannot install Tesseract model $model")
                return null
            }
        }
        return root
    }

    private fun modelFor(language: String): String {
        val lang = language.trim().lowercase()
        return when {
            lang.startsWith("ru") || lang.startsWith("rus") -> "rus"
            else -> "eng"
        }
    }

    companion object {
        private const val TAG = "LocalOcr"
        private const val MAX_SIDE = 2400
        private val MODELS = listOf("rus", "eng")
    }
}
