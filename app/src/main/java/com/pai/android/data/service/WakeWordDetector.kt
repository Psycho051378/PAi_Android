package com.pai.android.data.service

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/**
 * Wake word на Vosk: офлайн, без ключей, модель из общего [VoskModelStore].
 *
 * Грамматика ограничена фразами пользователя, поэтому детектор почти не
 * нагружает CPU. Поддерживаются несколько фраз через запятую и базовый
 * confidence-порог, чтобы уменьшить ложные срабатывания.
 */
@Singleton
class WakeWordDetector @Inject constructor(
    @ApplicationContext private val context: Context,
    private val modelStore: VoskModelStore
) {
    companion object {
        private const val TAG = "WakeWordDetector"
        private const val SAMPLE_RATE = 16_000
        private const val MIN_CONFIDENCE = 0.55f
    }

    @Volatile private var isRunning = false
    private var detectionJob: Job? = null
    private var recognizer: Recognizer? = null
    private var audioRecord: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var model: Model? = null
    private var modelLanguage: String = ""

    @Volatile var onWakeWordDetected: (() -> Unit)? = null
    @Volatile var onError: ((String) -> Unit)? = null

    @Volatile
    var wakeWord: String = "компьютер"
        set(value) {
            field = value
            wakeWords = parseWakeWords(value)
        }

    @Volatile
    var wakeWords: List<String> = listOf("компьютер")
        private set

    @Volatile
    var language: String = "ru-RU"
        private set

    @Volatile
    var isModelReady: Boolean = false
        private set

    /** Инициализирует Vosk и загружает модель выбранного языка. */
    suspend fun initialize(language: String = this.language): Boolean {
        return try {
            // Офлайн-модели есть только для ru/en. Для остальных языков
            // wake word слушаем английской моделью, а распознавание команд
            // и озвучку сервис ведёт на языке пользователя.
            val modelLanguageRequest = if (VoskModelStore.modelName(language) != null) {
                language
            } else {
                "en-US"
            }
            val dir = modelStore.ensureModelDir(modelLanguageRequest)
            if (dir == null) {
                Log.e(TAG, "Vosk model unavailable for $modelLanguageRequest")
                onError?.invoke("Модель Vosk для $modelLanguageRequest не скачана")
                return false
            }
            if (modelLanguage != modelLanguageRequest) {
                releaseModel()
                modelLanguage = modelLanguageRequest
            }
            this.language = modelLanguageRequest
            isModelReady = true
            Log.i(
                TAG,
                "Vosk ready: requested=$language, model=$modelLanguageRequest, " +
                    "path=${dir.absolutePath}"
            )
            true
        } catch (e: Exception) {
            Log.e(TAG, "Vosk initialization error", e)
            onError?.invoke("Ошибка инициализации Vosk: ${e.message}")
            false
        }
    }

    fun start() {
        if (!isModelReady) {
            Log.w(TAG, "Vosk model not ready, call initialize() first")
            return
        }
        if (isRunning) return
        isRunning = true
        detectionJob = CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try {
                startVoskRecognition()
            } catch (e: Exception) {
                Log.e(TAG, "Wake word detection failed", e)
                onError?.invoke("Ошибка детекции: ${e.message}")
                isRunning = false
            }
        }
    }

    fun stop() {
        isRunning = false
        detectionJob?.cancel()
        detectionJob = null
        releaseAudioCapture()
        releaseRecognizer()
    }

    fun restartWithWakeWord(newWord: String) {
        wakeWord = newWord
        if (isRunning) {
            stop()
            start()
        }
    }

    fun isActive(): Boolean = isRunning

    private suspend fun startVoskRecognition() {
        val dir = modelStore.existingModelDir(language)
            ?: throw IllegalStateException("Model directory not found for $language")
        if (model == null || modelLanguage != language) {
            releaseModel()
            model = Model(dir.absolutePath)
            modelLanguage = language
        }
        val voskModel = model ?: throw IllegalStateException("Vosk model not loaded")

        val phrases = wakeWords.ifEmpty { listOf("компьютер") }
        val grammar = org.json.JSONArray().apply {
            phrases.forEach { put(it.lowercase()) }
        }.toString()
        recognizer = Recognizer(voskModel, SAMPLE_RATE.toFloat(), grammar)

        val bufferSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)
        audioRecord = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize
        )
        if (audioRecord?.state != AudioRecord.STATE_INITIALIZED) {
            throw IllegalStateException("AudioRecord failed to initialize")
        }
        audioRecord?.audioSessionId?.let { session ->
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(session)?.apply { enabled = true }
            }
        }
        audioRecord?.startRecording()
        Log.i(TAG, "🎤 Vosk listening for ${phrases.joinToString(" / ")}")

        val buffer = ByteArray(bufferSize)
        val r = recognizer ?: return
        while (isRunning) {
            val bytesRead = audioRecord?.read(buffer, 0, buffer.size) ?: -1
            if (bytesRead > 0) {
                if (r.acceptWaveForm(buffer, bytesRead)) {
                    handleResult(r.result, phrases)
                }
            } else if (bytesRead < 0) {
                Log.w(TAG, "AudioRecord read error: $bytesRead")
                delay(100)
            }
        }
    }

    private fun handleResult(raw: String, phrases: List<String>) {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val text = json.optString("text").lowercase().trim()
        if (text.isBlank()) return
        val matched = phrases.any { text.contains(it.lowercase()) }
        if (!matched) return
        val confidence = bestConfidence(json)
        if (confidence < MIN_CONFIDENCE) {
            Log.d(TAG, "Wake word below confidence: $confidence ($text)")
            return
        }
        Log.i(TAG, "🎤 Wake word detected: '$text' conf=$confidence")
        onWakeWordDetected?.invoke()
    }

    private fun bestConfidence(json: JSONObject): Float {
        val array = json.optJSONArray("result") ?: return 1f
        var best = 0f
        for (index in 0 until array.length()) {
            val word = array.optJSONObject(index) ?: continue
            val conf = word.optDouble("conf", 0.0).toFloat()
            if (conf > best) best = conf
        }
        return best
    }

    private fun parseWakeWords(raw: String): List<String> =
        raw.split(',', ';')
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()
            .ifEmpty { listOf("компьютер") }

    private fun releaseRecognizer() {
        runCatching { recognizer?.close() }
        recognizer = null
    }

    private fun releaseAudioCapture() {
        runCatching {
            audioRecord?.let {
                if (it.state == AudioRecord.STATE_INITIALIZED) it.stop()
                it.release()
            }
        }
        audioRecord = null
        runCatching { echoCanceler?.release() }
        echoCanceler = null
    }

    private fun releaseModel() {
        runCatching { model?.close() }
        model = null
    }

    override fun toString(): String =
        "WakeWordDetector(wakeWord='$wakeWord', running=$isRunning, modelReady=$isModelReady)"
}
