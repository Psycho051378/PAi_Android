package com.pai.android.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.pai.android.MainActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Единая точка доставки проактивных сообщений в системный трей.
 *
 * Раньше push-уведомление отправлял только планировщик, а низкий заряд и
 * разбор уведомлений просто ждали, пока пользователь откроет чат. Теперь
 * любое проактивное сообщение из [com.pai.android.agent.DecisionEngine]
 * уходит в трей, если приложение не на переднем плане.
 */
@Singleton
class ProactiveNotifier @Inject constructor(
    @ApplicationContext private val context: Context
) {

    companion object {
        private const val CHANNEL_ID = "proactive_alerts"
        private const val NOTIFICATION_ID = 1003
        private const val DEDUP_WINDOW_MS = 30 * 60_000L
    }

    @Volatile
    private var lastText: String? = null

    @Volatile
    private var lastAt: Long = 0L

    fun postIfBackground(raw: String, category: String = "system") {
        if (com.pai.android.PaiApplication.isForeground) return
        post(raw, category)
    }

    fun post(raw: String, category: String = "system") {
        val text = extractText(raw)
        if (text.isBlank()) return
        val now = System.currentTimeMillis()
        if (text == lastText && now - lastAt < DEDUP_WINDOW_MS) return
        lastText = text
        lastAt = now

        createChannel()
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val useful = actionIntent(category, ProactiveActionReceiver.ACTION_USEFUL, 1)
        val snooze = actionIntent(category, ProactiveActionReceiver.ACTION_SNOOZE, 2)
        val mute = actionIntent(category, ProactiveActionReceiver.ACTION_MUTE, 3)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("PAi")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .addAction(0, "Полезно", useful)
            .addAction(0, "Не сейчас", snooze)
            .addAction(0, "Больше не предлагать", mute)
            .build()
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            android.util.Log.w("ProactiveNotifier", "notify error", e)
        }
    }

    private fun actionIntent(
        category: String,
        action: String,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(context, ProactiveActionReceiver::class.java).apply {
            this.action = action
            putExtra(ProactiveActionReceiver.EXTRA_CATEGORY, category)
            putExtra(ProactiveActionReceiver.EXTRA_NOTIFICATION_ID, NOTIFICATION_ID)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode + category.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** Старые источники иногда клали в поток JSON; в трее показываем текст. */
    private fun extractText(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{")) return trimmed
        return runCatching {
            JSONObject(trimmed).optString("text").ifBlank { trimmed }
        }.getOrDefault(trimmed)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "PAi proactive suggestions",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Proactive suggestions from the AI assistant"
            setShowBadge(true)
        }
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(channel)
    }
}
