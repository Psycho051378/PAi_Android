package com.pai.android.agent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.pai.android.MainActivity
import com.pai.android.agent.runtime.PendingBackgroundApproval
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Системное уведомление о результате фоновой задачи.
 * Текст на lock screen скрыт, полный результат доступен после разблокировки.
 */
@Singleton
class SchedulerNotifier @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val CHANNEL_ID = "scheduler_tasks"
        private const val APPROVAL_CHANNEL_ID = "scheduler_approvals"
        const val ACTION_APPROVE = "com.pai.android.action.APPROVAL_APPROVE"
        const val ACTION_APPROVE_ALWAYS = "com.pai.android.action.APPROVAL_APPROVE_ALWAYS"
        const val ACTION_REJECT = "com.pai.android.action.APPROVAL_REJECT"
        const val EXTRA_REQUEST_ID = "approval_request_id"
    }

    fun post(taskId: String, taskName: String, text: String) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        createChannel()

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            taskId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val publicVersion = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("PAI")
            .setContentText("Задача «$taskName» выполнена")
            .build()

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("PAI • $taskName")
            .setContentText(text.take(200))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(8000)))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(taskId.hashCode(), notification)
        }
    }

    fun postApproval(pending: PendingBackgroundApproval) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        createApprovalChannel()

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            pending.requestId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        fun actionIntent(action: String): PendingIntent {
            val intent = Intent(context, ApprovalActionReceiver::class.java).apply {
                this.action = action
                putExtra(EXTRA_REQUEST_ID, pending.requestId)
            }
            return PendingIntent.getBroadcast(
                context,
                (pending.requestId + action).hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val builder = NotificationCompat.Builder(context, APPROVAL_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("PAI • нужно подтверждение")
            .setContentText("${pending.taskName}: ${pending.title}".take(200))
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "${pending.description}\n\nЗадача: ${pending.taskName}\n" +
                        "Действие: ${pending.title} (${pending.effect}, ${pending.risk})"
                )
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openPending)
            .setAutoCancel(false)
            .addAction(android.R.drawable.checkbox_on_background, "Разрешить", actionIntent(ACTION_APPROVE))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Отклонить", actionIntent(ACTION_REJECT))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        if (!pending.suggestionResource.isNullOrBlank()) {
            builder.addAction(
                android.R.drawable.ic_menu_save,
                "Разрешить всегда",
                actionIntent(ACTION_APPROVE_ALWAYS)
            )
        }
        val notification = builder.build()

        runCatching {
            NotificationManagerCompat.from(context).notify(pending.requestId.hashCode(), notification)
        }
    }

    fun cancelApproval(requestId: String) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(requestId.hashCode())
        }
    }

    private fun createApprovalChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(APPROVAL_CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                APPROVAL_CHANNEL_ID,
                "Подтверждения задач",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Фоновые задачи, которым нужно разрешение"
            }
        )
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Запланированные задачи",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Результаты и напоминания запланированных задач"
            }
        )
    }
}
