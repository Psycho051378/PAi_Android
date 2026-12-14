package com.pai.android.data.service

import android.util.Log
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/**
 * Офлайн-транскрипция PCM 16 кГц/моно через Vosk.
 *
 * Это запасной путь: основной — системный SpeechRecognizer с
 * EXTRA_AUDIO_SOURCE. Vosk не отправляет звук в облако и работает на
 * телефоне; модель скачивается один раз (~40 МБ).
 */
@Singleton
class VoskTranscriber @Inject constructor(
    private val modelStore: VoskModelStore
) {

    sealed class Result {
        data class Success(val text: String) : Result()
        data class Failure(val reason: String) : Result()
    }

    private val mutex = Mutex()

    suspend fun transcribe(pcm: File, language: String): Result =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val modelDir = modelStore.ensureModelDir(language)
                    ?: return@withLock Result.Failure(
                        "модель Vosk не загружена: нет сети или загрузка не удалась"
                    )
                var model: Model? = null
                var recognizer: Recognizer? = null
                try {
                    model = Model(modelDir.absolutePath)
                    recognizer = Recognizer(model, SAMPLE_RATE)
                    val parts = mutableListOf<String>()
                    pcm.inputStream().buffered().use { input ->
                        val buffer = ByteArray(BUFFER_BYTES)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            if (recognizer.acceptWaveForm(buffer, read)) {
                                val text = textFromJson(recognizer.result)
                                if (text.isNotBlank()) parts.add(text)
                            }
                        }
                    }
                    val tail = textFromJson(recognizer.finalResult)
                    if (tail.isNotBlank()) parts.add(tail)
                    val text = parts.joinToString(" ").trim()
                    if (text.isBlank()) {
                        Result.Failure("речь не распознана")
                    } else {
                        Result.Success(text)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Vosk transcription failed", e)
                    Result.Failure("ошибка Vosk: ${e.message ?: e.javaClass.simpleName}")
                } finally {
                    runCatching { recognizer?.close() }
                    runCatching { model?.close() }
                }
            }
        }

    private fun textFromJson(json: String): String =
        runCatching { JSONObject(json).optString("text").trim() }
            .getOrDefault("")

    companion object {
        private const val TAG = "VoskTranscriber"
        private const val SAMPLE_RATE = 16_000.0f
        private const val BUFFER_BYTES = 32_000 // 1 секунда PCM 16 кГц/моно
    }
}
