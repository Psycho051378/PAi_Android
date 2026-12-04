package com.pai.android.agent.skills

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.pai.android.PaiApplication
import com.pai.android.agent.Intent as AgentIntent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CallSkill @Inject constructor(
    @ApplicationContext private val context: Context,
    private val contactResolver: ContactResolver
) : Skill {

    companion object {
        @Volatile var enabled: Boolean = true
        private const val CHANNEL_ID = "call_skill"
        private const val NOTIFICATION_ID = 2001
    }

    override val name: String = "call"
    override val description: String = "Make phone calls and open dialer"

    override fun canHandle(intent: AgentIntent, query: String, params: Map<String, Any>): Boolean {
        if (!enabled) return false
        if (intent == AgentIntent.TOOL_OPERATION &&
            params["command"]?.toString()?.startsWith("call_") == true
        ) return true
        val lower = query.lowercase()
        return lower.contains("позвони") || lower.contains("звонить") ||
            lower.contains("набери") || lower.contains("набрать") || lower.contains("call")
    }

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val command = params["command"]?.toString() ?: "call_call"
        return when {
            command.startsWith("call_call") -> makeCall(params, direct = true)
            command.startsWith("call_dial") -> makeCall(params, direct = false)
            else -> SkillResult.Error(message = "Unknown call command: $command")
        }
    }

    private fun makeCall(params: Map<String, Any>, direct: Boolean): SkillResult {
        val raw = params["number"]?.toString()
            ?: params["phone"]?.toString()
            ?: params["contact_name"]?.toString()
            ?: params["name"]?.toString()
            ?: return SkillResult.Error(message = "Укажите номер или имя контакта")

        val resolved = when (val resolution = contactResolver.resolve(raw)) {
            is ContactResolution.Single -> resolution.number.number
            is ContactResolution.Multiple -> return SkillResult.Error(
                message = "Найдено несколько контактов. Уточните:\n" +
                    contactResolver.formatMatches(resolution.contacts)
            )
            ContactResolution.None -> return SkillResult.Error(
                message = "Контакт или номер «$raw» не найден"
            )
            ContactResolution.PermissionDenied -> return SkillResult.Error(
                message = "Нет доступа к контактам. Разрешите READ_CONTACTS."
            )
            is ContactResolution.Error -> return SkillResult.Error(
                message = "Ошибка поиска контакта: ${resolution.message}"
            )
        }

        val number = contactResolver.normalizePhone(resolved).ifBlank { resolved.trim() }
        if (number.count { it.isDigit() } < 3) {
            return SkillResult.Error(message = "Некорректный номер: $number")
        }

        val hasCallPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED
        val foreground = PaiApplication.isForeground

        try {
            if (foreground) {
                val action = if (direct && hasCallPermission) Intent.ACTION_CALL else Intent.ACTION_DIAL
                context.startActivity(Intent(action).apply {
                    data = Uri.parse("tel:$number")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                })
                val verb = if (action == Intent.ACTION_CALL) "Звоню на" else "Открываю набор"
                return SkillResult.Success(
                    message = "📞 $verb $number",
                    responseType = ResponseType.TEXT
                )
            }

            // Фон: Activity запускать нельзя без уведомления.
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                return SkillResult.Error(
                    message = "Для фонового звонка нужно разрешение на уведомления"
                )
            }
            val action = if (direct && hasCallPermission) Intent.ACTION_CALL else Intent.ACTION_DIAL
            val title = if (action == Intent.ACTION_CALL) "📞 Звонок" else "📞 Набор"
            showNotificationWithIntent(
                number = number,
                action = action,
                title = title,
                text = "Нажмите, чтобы ${if (action == Intent.ACTION_CALL) "позвонить" else "набрать"} $number"
            )
            return SkillResult.Success(
                message = "📞 Уведомление для звонка: $number",
                responseType = ResponseType.TEXT
            )
        } catch (e: Exception) {
            return SkillResult.Error(message = "Не удалось совершить звонок: ${e.message}")
        }
    }

    /**
     * Показывает уведомление, при нажатии на которое выполняется intent.
     * Единственный способ запустить Activity из сервиса на Android 12+.
     */
    private fun showNotificationWithIntent(number: String, action: String, title: String, text: String) {
        createCallChannel()

        val intent = Intent(action).apply {
            data = Uri.parse("tel:$number")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            number.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_call)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }

    private fun createCallChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Звонки",
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "Уведомления для звонков и набора" }
        )
    }
}
