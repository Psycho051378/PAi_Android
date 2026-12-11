package com.pai.android.agent.audio

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.pai.android.MainActivity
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
    @ApplicationContext private val context: Context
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
        if (!ensureNotificationChannel()) {
            return Result.failure(
                IllegalStateException(
                    "Канал уведомлений «Запись звука» заблокирован. " +
                        "Разрешите его в настройках приложения."
                )
            )
        }
        val file = File(audioDir(), fileName(name))
        val mediaRecorder = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
        } catch (e: Exception) {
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
            Result.success(state)
        } catch (e: Exception) {
            runCatching { mediaRecorder.release() }
            file.delete()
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

    /**
     * Канал обычной важности: low-importance Android/OEM часто сворачивают
     * так, что кнопка действия не видна. Звук отключаем отдельно.
     */
    private fun ensureNotificationChannel(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) {
            return existing.importance != NotificationManager.IMPORTANCE_NONE
        }
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Запись звука",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Показывает активную запись микрофона и кнопку «Стоп»"
                setShowBadge(true)
                setSound(null, null)
            }
        )
        return true
    }

    private fun postNotification(fileName: String, startedAt: Long) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        ensureNotificationChannel()
        val open = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID + 1,
            Intent(context, AudioStopReceiver::class.java).apply {
                action = AudioStopReceiver.ACTION_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("PAi записывает звук")
            .setContentText(fileName)
            .setSubText("Нажмите «Стоп», чтобы остановить")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "$fileName\nНажмите «Стоп», чтобы остановить запись."
                )
            )
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setWhen(startedAt)
            .setUsesChronometer(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_media_pause, "Стоп", stop)
            .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }
    }

    private fun cancelNotification() {
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }
    }

    companion object {
        private const val CHANNEL_ID = "audio_recording_v2"
        private const val NOTIFICATION_ID = 7201
    }
}
