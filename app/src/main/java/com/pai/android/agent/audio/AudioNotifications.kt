package com.pai.android.agent.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.pai.android.MainActivity

/**
 * Одно место для уведомлений аудиосессии.
 *
 * Те же notification id использует foreground service: он держит процесс
 * живым во время записи/встречи, а обновления приходят из AudioRecorder и
 * AudioSkill. Без общего билдера сервис и навык показывали бы две разные
 * карточки на одну сессию.
 */
object AudioNotifications {

    const val RECORDING_CHANNEL_ID = "audio_recording_v2"
    const val MEETING_CHANNEL_ID = "audio_meeting_v1"
    const val RECORDING_NOTIFICATION_ID = 7201
    const val MEETING_NOTIFICATION_ID = 7202

    fun ensureRecordingChannel(context: Context): Boolean =
        ensureChannel(
            context = context,
            id = RECORDING_CHANNEL_ID,
            name = "Запись звука",
            description = "Показывает активную запись микрофона и кнопку «Стоп»"
        )

    fun ensureMeetingChannel(context: Context): Boolean =
        ensureChannel(
            context = context,
            id = MEETING_CHANNEL_ID,
            name = "Транскрипция встречи",
            description = "Показывает активную транскрипцию встречи и кнопку остановки"
        )

    fun recording(context: Context, fileName: String, startedAt: Long): Notification {
        val open = openIntent(context, RECORDING_NOTIFICATION_ID)
        val stop = PendingIntent.getBroadcast(
            context,
            RECORDING_NOTIFICATION_ID + 1,
            Intent(context, AudioStopReceiver::class.java).apply {
                action = AudioStopReceiver.ACTION_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(context, RECORDING_CHANNEL_ID)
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
    }

    fun meeting(context: Context, language: String, startedAt: Long): Notification {
        val open = openIntent(context, MEETING_NOTIFICATION_ID)
        val stop = PendingIntent.getBroadcast(
            context,
            MEETING_NOTIFICATION_ID + 1,
            Intent(context, AudioStopReceiver::class.java).apply {
                action = AudioStopReceiver.ACTION_MEETING_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(context, MEETING_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("PAi транскрибирует встречу")
            .setContentText("Язык: $language")
            .setSubText("Нажмите «Стоп», чтобы сохранить заметки")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Транскрипция встречи ($language).\n" +
                        "Нажмите «Стоп», чтобы остановить и сохранить заметки."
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
    }

    private fun openIntent(context: Context, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun ensureChannel(
        context: Context,
        id: String,
        name: String,
        description: String
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val manager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val existing = manager.getNotificationChannel(id)
        if (existing != null) {
            return existing.importance != NotificationManager.IMPORTANCE_NONE
        }
        manager.createNotificationChannel(
            NotificationChannel(id, name, NotificationManager.IMPORTANCE_DEFAULT).apply {
                this.description = description
                setShowBadge(true)
                setSound(null, null)
            }
        )
        return true
    }
}
