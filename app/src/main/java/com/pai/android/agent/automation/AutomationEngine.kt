package com.pai.android.agent.automation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.pai.android.agent.TaskScheduler
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Исполнитель событийных правил.
 *
 * Событие приходит от NotificationListener, SMS/батарейных receiver'ов или
 * других источников. Правило либо запускает промпт через тот же supervised-
 * рантайм, что и фоновая задача, либо показывает уведомление.
 */
@Singleton
class AutomationEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: AutomationStore,
    private val scheduler: TaskScheduler
) {
    suspend fun onEvent(trigger: String, source: String, text: String) {
        val now = System.currentTimeMillis()
        store.rules()
            .filter { it.enabled && it.trigger == trigger }
            .forEach { rule ->
                if (!AutomationMatcher.matches(rule, source, text)) return@forEach
                val cooldown = rule.cooldownMinutes.coerceAtLeast(0) * 60_000L
                if (now - rule.lastRunAt < cooldown) return@forEach
                runRule(rule.copy(lastRunAt = now), source, text)
            }
    }

    /** Ручной запуск из навыка/UI. Cooldown игнорируется. */
    suspend fun runRule(
        rule: AutomationRule,
        source: String = "",
        text: String = ""
    ): String? {
        val result = try {
            val agentResult = if (rule.prompt.isNotBlank()) {
                scheduler.runPromptNow(rule.name, rule.prompt)
            } else {
                null
            }
            if (rule.notificationText.isNotBlank()) {
                postNotification(rule, source, text)
            }
            agentResult ?: "ok"
        } catch (e: Exception) {
            "error: ${e.message ?: e.javaClass.simpleName}"
        }
        store.upsert(
            rule.copy(
                lastRunAt = System.currentTimeMillis(),
                lastResult = result.take(600)
            )
        )
        return result
    }

    private fun postNotification(rule: AutomationRule, source: String, text: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            manager.getNotificationChannel(CHANNEL_ID) == null
        ) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Automation",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }
        val body = rule.notificationText
            .replace("{source}", source)
            .replace("{text}", text)
            .take(4_000)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(rule.name.ifBlank { "Automation" })
            .setContentText(body.take(200))
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(rule.id.hashCode(), notification)
        } catch (_: SecurityException) {
            // Android 13+ without POST_NOTIFICATIONS: rule still ran.
        }
    }

    companion object {
        private const val CHANNEL_ID = "automation_events"
    }
}
