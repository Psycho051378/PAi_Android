package com.pai.android.data.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import com.pai.android.agent.audio.VoiceSessionCoordinator
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/**
 * Офлайн-распознавание одной голосовой команды через Vosk.
 *
 * Нужно как fallback, когда системный SpeechRecognizer недоступен или не
 * может работать без сети. Слушает микрофон до первой паузы/таймаута,
 * возвращает текст без грамматических ограничений.
 */
@Singleton
class VoskCommandRecognizer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val modelStore: VoskModelStore,
    private val voiceSession: VoiceSessionCoordinator
) {
    private val mutex = Mutex()

    suspend fun listen(language: String, timeoutMs: Long = 15_000L): String? =
        withContext(Dispatchers.IO) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return@withContext null
            }
            mutex.withLock {
                val dir = modelStore.ensureModelDir(language) ?: return@withLock null
                voiceSession.acquire("vosk-command")
                var model: Model? = null
                var recognizer: Recognizer? = null
                var audio: AudioRecord? = null
                var result: String? = null
                try {
                    model = Model(dir.absolutePath)
                    recognizer = Recognizer(model, SAMPLE_RATE.toFloat())
                    val min = AudioRecord.getMinBufferSize(
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT
                    ).coerceAtLeast(4096)
                    audio = AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        min
                    )
                    if (audio.state != AudioRecord.STATE_INITIALIZED) {
                        return@withLock null
                    }
                    audio.startRecording()
                    val buffer = ByteArray(min)
                    val deadline = System.currentTimeMillis() + timeoutMs
                    while (System.currentTimeMillis() < deadline) {
                        val read = audio.read(buffer, 0, buffer.size)
                        if (read <= 0) continue
                        if (recognizer.acceptWaveForm(buffer, read)) {
                            val text = textOf(recognizer.result)
                            if (text.isNotBlank()) {
                                result = text
                                break
                            }
                        }
                    }
                    if (result.isNullOrBlank()) {
                        result = textOf(recognizer.finalResult).ifBlank { null }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Vosk command recognition failed", e)
                } finally {
                    runCatching {
                        audio?.let {
                            if (it.state == AudioRecord.STATE_INITIALIZED) it.stop()
                            it.release()
                        }
                    }
                    runCatching { recognizer?.close() }
                    runCatching { model?.close() }
                    voiceSession.release("vosk-command")
                }
                result
            }
        }

    private fun textOf(json: String): String =
        runCatching { JSONObject(json).optString("text").trim() }.getOrDefault("")

    companion object {
        private const val TAG = "VoskCommandRecognizer"
        private const val SAMPLE_RATE = 16_000
    }
}
