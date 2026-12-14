package com.pai.android.agent.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Запись звука в workspace/audio и постоянное уведомление с кнопкой «Стоп».
 * Микрофон используется только пока запись активна; файл создаётся сразу,
 * чтобы сбой процесса не оставлял скрытую запись.
 */
@Singleton
class AudioRecorder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val voiceSession: VoiceSessionCoordinator
) {

    data class Recording(
        val filePath: String,
        val startedAt: Long
    )

    private val lock = Any()
    private var recorder: MediaRecorder? = null
    private var recording: Recording? = null

    private val _recordingState = MutableStateFlow<Recording?>(null)
    val recordingState: StateFlow<Recording?> = _recordingState.asStateFlow()

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun start(name: String?): Result<Recording> = synchronized(lock) {
        if (recording != null) {
            return Result.failure(IllegalStateException("Запись уже идёт"))
        }
        if (!hasPermission()) {
            return Result.failure(SecurityException("Нет разрешения на микрофон"))
        }
        // Запись без видимого индикатора недопустима: пользователь должен
        // видеть, что микрофон активен, и иметь кнопку «Стоп».
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return Result.failure(
                IllegalStateException(
                    "Включите уведомления приложения, чтобы видеть индикатор записи"
                )
            )
        }
        if (!AudioNotifications.ensureRecordingChannel(context)) {
            return Result.failure(
                IllegalStateException(
                    "Канал уведомлений «Запись звука» заблокирован. " +
                        "Разрешите его в настройках приложения."
                )
            )
        }
        voiceSession.acquire("recording")
        val file = File(audioDir(), fileName(name))
        val mediaRecorder = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
        } catch (e: Exception) {
            voiceSession.release("recording")
            return Result.failure(e)
        }
        return try {
            mediaRecorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(128_000)
                setAudioSamplingRate(44_100)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = mediaRecorder
            val state = Recording(file.absolutePath, System.currentTimeMillis())
            recording = state
            _recordingState.value = state
            postNotification(file.name, state.startedAt)
            AudioSessionService.startRecording(context, file.name, state.startedAt)
            Result.success(state)
        } catch (e: Exception) {
            runCatching { mediaRecorder.release() }
            file.delete()
            voiceSession.release("recording")
            Result.failure(e)
        }
    }

    fun stop(): Recording? = synchronized(lock) {
        val current = recording ?: return null
        val mediaRecorder = recorder
        recorder = null
        recording = null
        _recordingState.value = null
        runCatching { mediaRecorder?.stop() }
        runCatching { mediaRecorder?.release() }
        cancelNotification()
        AudioSessionService.stop(context)
        voiceSession.release("recording")
        current
    }

    fun cancel(): Boolean = synchronized(lock) {
        val current = recording ?: return false
        val mediaRecorder = recorder
        recorder = null
        recording = null
        _recordingState.value = null
        runCatching { mediaRecorder?.stop() }
        runCatching { mediaRecorder?.release() }
        runCatching { File(current.filePath).delete() }
        cancelNotification()
        AudioSessionService.stop(context)
        voiceSession.release("recording")
        true
    }

    fun status(): Recording? = synchronized(lock) { recording }

    fun audioDir(): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(base, "workspace/audio").apply { mkdirs() }
    }

    private fun fileName(name: String?): String {
        val prefix = name?.trim()
            ?.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
            ?.take(80)
            ?.ifBlank { null }
            ?: "audio-${System.currentTimeMillis()}"
        return if (prefix.endsWith(".m4a", ignoreCase = true)) prefix else "$prefix.m4a"
    }

    private fun postNotification(fileName: String, startedAt: Long) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        AudioNotifications.ensureRecordingChannel(context)
        runCatching {
            NotificationManagerCompat.from(context).notify(
                AudioNotifications.RECORDING_NOTIFICATION_ID,
                AudioNotifications.recording(context, fileName, startedAt)
            )
        }
    }

    private fun cancelNotification() {
        runCatching {
            NotificationManagerCompat.from(context)
                .cancel(AudioNotifications.RECORDING_NOTIFICATION_ID)
        }
    }
}
