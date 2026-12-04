package com.pai.android.service

import android.app.Activity
import android.app.NotificationChannel
import android.app.PendingIntent
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pai.android.MainActivity
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * Результат отправки/доставки SMS. SmsSkill не врёт «отправлено» сразу:
 * он говорит «передано», а фактический статус приходит сюда.
 */
class SmsStatusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val number = intent.getStringExtra(EXTRA_NUMBER).orEmpty()
        val messageId = intent.getStringExtra(EXTRA_MESSAGE_ID).orEmpty()
        val part = intent.getIntExtra(EXTRA_PART, 0)
        val total = intent.getIntExtra(EXTRA_TOTAL, 1)
        val success = resultCode == Activity.RESULT_OK
        val delivered = intent.action == ACTION_DELIVERED

        val title = when {
            delivered && success -> "SMS доставлено"
            delivered -> "SMS не доставлено"
            success -> "SMS отправлено"
            else -> "SMS не отправлено"
        }
        val body = buildString {
            append(number)
            if (total > 1) append(" · часть ${part + 1}/$total")
            if (!success) append(" · код $resultCode")
        }

        println("SmsStatusReceiver: $title $body")
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        createChannel(context)
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(open)
            .setPriority(if (success) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        runCatching {
            NotificationManagerCompat.from(context)
                .notify((messageId.hashCode() * 31 + part), notification)
        }
    }

    companion object {
        const val ACTION_SENT = "com.pai.android.SMS_SENT"
        const val ACTION_DELIVERED = "com.pai.android.SMS_DELIVERED"
        const val EXTRA_NUMBER = "number"
        const val EXTRA_MESSAGE_ID = "message_id"
        const val EXTRA_PART = "part"
        const val EXTRA_TOTAL = "total"
        private const val CHANNEL_ID = "sms_status"

        private fun createChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Статус SMS",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply { description = "Отправка и доставка SMS" }
            )
        }
    }
}
