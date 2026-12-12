package com.pai.android.agent.audio

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Держит процесс живым, пока идёт запись звука или транскрипция встречи.
 *
 * Сам микрофон остаётся в AudioRecorder/AudioSkill, но без foreground
 * service Android мог убить процесс при уходе в фон, и запись обрывалась
 * без сохранения файла. Сервис использует те же notification id, что и
 * аудио-навык, поэтому в шторке остаётся одна карточка с кнопкой «Стоп».
 */
class AudioSessionService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val notificationId = when (intent.action) {
            ACTION_START_RECORDING -> AudioNotifications.RECORDING_NOTIFICATION_ID
            ACTION_START_MEETING -> AudioNotifications.MEETING_NOTIFICATION_ID
            else -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        val startedAt = intent.getLongExtra(EXTRA_STARTED_AT, System.currentTimeMillis())
        val notification = try {
            when (intent.action) {
                ACTION_START_RECORDING -> {
                    if (!AudioNotifications.ensureRecordingChannel(this)) {
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    AudioNotifications.recording(
                        this,
                        intent.getStringExtra(EXTRA_FILE_NAME) ?: "audio",
                        startedAt
                    )
                }
                else -> {
                    if (!AudioNotifications.ensureMeetingChannel(this)) {
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    AudioNotifications.meeting(
                        this,
                        intent.getStringExtra(EXTRA_LANGUAGE) ?: "ru-RU",
                        startedAt
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Cannot build audio notification", e)
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
            ServiceCompat.startForeground(this, notificationId, notification, type)
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed", e)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "AudioSessionService"
        private const val ACTION_START_RECORDING =
            "com.pai.android.action.AUDIO_SESSION_RECORDING"
        private const val ACTION_START_MEETING =
            "com.pai.android.action.AUDIO_SESSION_MEETING"
        private const val EXTRA_FILE_NAME = "file_name"
        private const val EXTRA_LANGUAGE = "language"
        private const val EXTRA_STARTED_AT = "started_at"

        fun startRecording(context: Context, fileName: String, startedAt: Long) {
            start(
                context,
                Intent(context, AudioSessionService::class.java).apply {
                    action = ACTION_START_RECORDING
                    putExtra(EXTRA_FILE_NAME, fileName)
                    putExtra(EXTRA_STARTED_AT, startedAt)
                }
            )
        }

        fun startMeeting(context: Context, language: String, startedAt: Long) {
            start(
                context,
                Intent(context, AudioSessionService::class.java).apply {
                    action = ACTION_START_MEETING
                    putExtra(EXTRA_LANGUAGE, language)
                    putExtra(EXTRA_STARTED_AT, startedAt)
                }
            )
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, AudioSessionService::class.java))
            }
        }

        private fun start(context: Context, intent: Intent) {
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                // Android 12+ может запретить старт из фона. Запись уже идёт
                // и показывает уведомление; просто теряем защиту от kill.
                Log.w(TAG, "Cannot start audio foreground service", e)
            }
        }
    }
}
