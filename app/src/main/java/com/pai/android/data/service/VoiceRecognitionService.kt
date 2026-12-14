package com.pai.android.data.service

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.io.File
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Сервис для распознавания речи через Android SpeechRecognizer API.
 * Поддерживает русский язык и возвращает результаты через Flow.
 */
@Singleton
class VoiceRecognitionService @Inject constructor(
    private val context: Context,
    private val voiceSession: com.pai.android.agent.audio.VoiceSessionCoordinator
) {
    private var speechRecognizer: SpeechRecognizer? = null
    
    /**
     * Запускает распознавание речи с микрофона и возвращает Flow с результатами.
     * @param language Язык распознавания (по умолчанию русский)
     * @return Flow с результатами распознавания или ошибками
     */
    fun startListening(language: String = "ru-RU"): Flow<RecognitionResult> =
        recognize(language, audioFile = null)

    /**
     * Распознаёт уже записанный PCM-файл (16 кГц, моно, 16 бит) через
     * RecognizerIntent.EXTRA_AUDIO_SOURCE. Это API 33+; на более старых
     * версиях системный распознаватель файловый источник не принимает.
     */
    fun startListeningFromFile(file: File, language: String = "ru-RU"): Flow<RecognitionResult> =
        recognize(language, audioFile = file)

    private fun recognize(
        language: String,
        audioFile: File?
    ): Flow<RecognitionResult> = callbackFlow {
        if (audioFile != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            trySend(
                RecognitionResult.Error(
                    "Распознавание записанного файла требует Android 13 или новее"
                )
            )
            close()
            return@callbackFlow
        }

        var audioSource: ParcelFileDescriptor? = null
        if (audioFile != null) {
            audioSource = runCatching {
                ParcelFileDescriptor.open(audioFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }.getOrNull()
            if (audioSource == null) {
                trySend(RecognitionResult.Error("Не удалось открыть аудиофайл для распознавания"))
                close()
                return@callbackFlow
            }
        }

        // Проверяем доступность SpeechRecognizer
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            runCatching { audioSource?.close() }
            trySend(RecognitionResult.Error("Распознавание речи недоступно на этом устройстве"))
            close()
            return@callbackFlow
        }

        val usesMicrophone = audioFile == null
        if (usesMicrophone) voiceSession.acquire("stt")

        // Создаём SpeechRecognizer. Держим собственную ссылку: awaitClose
        // старого потока не должен уничтожить распознаватель следующего
        // фрагмента длинной записи.
        speechRecognizer?.destroy()
        val createdRecognizer = SpeechRecognizer.createSpeechRecognizer(context)
        speechRecognizer = createdRecognizer
        createdRecognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: android.os.Bundle?) {
                    trySend(RecognitionResult.Ready)
                }

                override fun onBeginningOfSpeech() {
                    trySend(RecognitionResult.SpeechStarted)
                }

                override fun onRmsChanged(rmsdB: Float) {
                    trySend(RecognitionResult.RmsChanged(rmsdB))
                }

                override fun onBufferReceived(buffer: ByteArray?) {
                    // Не используется
                }

                override fun onEndOfSpeech() {
                    trySend(RecognitionResult.SpeechEnded)
                }

                override fun onError(error: Int) {
                    val errorMessage = when (error) {
                        SpeechRecognizer.ERROR_AUDIO -> "Ошибка аудио"
                        SpeechRecognizer.ERROR_CLIENT -> "Ошибка клиента"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Недостаточно разрешений"
                        SpeechRecognizer.ERROR_NETWORK -> "Ошибка сети"
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Таймаут сети"
                        SpeechRecognizer.ERROR_NO_MATCH -> "Речь не распознана"
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Распознаватель занят"
                        SpeechRecognizer.ERROR_SERVER -> "Ошибка сервера"
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Таймаут речи"
                        else -> "Неизвестная ошибка: $error"
                    }
                    trySend(RecognitionResult.Error(errorMessage))
                    close()
                }

                override fun onResults(results: android.os.Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val bestMatch = matches?.firstOrNull()
                    if (bestMatch != null) {
                        trySend(RecognitionResult.Success(bestMatch))
                    } else {
                        trySend(RecognitionResult.Error("Речь не распознана"))
                    }
                    close()
                }

                override fun onPartialResults(partialResults: android.os.Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val partialMatch = matches?.firstOrNull()
                    if (partialMatch != null) {
                        trySend(RecognitionResult.PartialResult(partialMatch))
                    }
                }

                override fun onEvent(eventType: Int, params: android.os.Bundle?) {
                    // Не используется
                }
            })

        // Настраиваем Intent для распознавания
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Говорите...")
            audioSource?.let { source ->
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, source)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(
                    RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                putExtra(
                    RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE,
                    com.pai.android.agent.audio.AudioPcmDecoder.TARGET_SAMPLE_RATE
                )
            }
        }

        // Запускаем распознавание
        createdRecognizer.startListening(intent)

        // Очистка при завершении Flow
        awaitClose {
            createdRecognizer.destroy()
            if (speechRecognizer === createdRecognizer) {
                speechRecognizer = null
            }
            runCatching { audioSource?.close() }
            if (usesMicrophone) voiceSession.release("stt")
        }
    }
    
    /**
     * Останавливает текущее распознавание.
     */
    fun stopListening() {
        speechRecognizer?.stopListening()
    }
    
    /**
     * Отменяет текущее распознавание.
     */
    fun cancelListening() {
        speechRecognizer?.cancel()
    }
    
    /**
     * Освобождает ресурсы SpeechRecognizer.
     */
    fun destroy() {
        speechRecognizer?.destroy()
        speechRecognizer = null
    }
}

/**
 * Результаты распознавания речи.
 */
sealed class RecognitionResult {
    /** Распознаватель готов к приёму речи */
    object Ready : RecognitionResult()
    
    /** Начало речи обнаружено */
    object SpeechStarted : RecognitionResult()
    
    /** Изменение уровня громкости (в dB) */
    data class RmsChanged(val rmsdB: Float) : RecognitionResult()
    
    /** Речь завершилась */
    object SpeechEnded : RecognitionResult()
    
    /** Частичный результат распознавания */
    data class PartialResult(val text: String) : RecognitionResult()
    
    /** Финальный результат распознавания */
    data class Success(val text: String) : RecognitionResult()
    
    /** Ошибка распознавания */
    data class Error(val message: String) : RecognitionResult()
}