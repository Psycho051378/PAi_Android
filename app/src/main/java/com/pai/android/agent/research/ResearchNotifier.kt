package com.pai.android.agent.research

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.pai.android.MainActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Уведомление о завершении фонового исследования. */
@Singleton
class ResearchNotifier @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val CHANNEL_ID = "research_results"
    }

    fun post(session: ResearchSession) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        createChannel()
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            session.id.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = if (session.status == ResearchStatus.COMPLETED) {
            "Готово: ${session.sources.size} источников, ${session.evidence.size} доказательств"
        } else {
            "Ошибка: ${session.error ?: session.message}"
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("PAI • Исследование")
            .setContentText(session.brief.question.take(120))
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "${session.brief.question}\n\n$text"
                )
            )
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(session.id.hashCode(), notification)
        }
    }

    private fun createChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Research",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Deep research results"
            }
        )
    }
}
