package com.pai.android.agent.skills

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.pai.android.agent.Intent as AgentIntent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.service.SmsStatusReceiver
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SmsSkill @Inject constructor(
    @ApplicationContext private val context: Context,
    private val contactResolver: ContactResolver
) : Skill {

    companion object {
        @Volatile var enabled: Boolean = true
        private const val MAX_PARTS = 10
    }

    override val name: String = "sms"
    override val description: String = "Send SMS messages"

    override fun canHandle(intent: AgentIntent, query: String, params: Map<String, Any>): Boolean {
        if (!enabled) return false
        if (intent == AgentIntent.TOOL_OPERATION &&
            params["command"]?.toString()?.startsWith("sms_") == true
        ) return true
        val lower = query.lowercase()
        return lower.contains("смс") || lower.contains("сообщени") || lower.contains("sms") ||
            (lower.contains("напиши") && (lower.contains("номер") || lower.contains("телефон")))
    }

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val command = params["command"]?.toString() ?: "sms_send"
        return when {
            command.startsWith("sms_send") -> sendSms(params)
            else -> SkillResult.Error(message = "Unknown sms command: $command")
        }
    }

    private fun sendSms(params: Map<String, Any>): SkillResult {
        val raw = params["number"]?.toString()
            ?: params["phone"]?.toString()
            ?: params["to"]?.toString()
            ?: params["contact_name"]?.toString()
            ?: params["name"]?.toString()
            ?: return SkillResult.Error(message = "Укажите номер или имя контакта")
        val text = params["text"]?.toString()
            ?: params["message"]?.toString()
            ?: params["body"]?.toString()
            ?: return SkillResult.Error(message = "Укажите текст сообщения (text)")
        if (text.isBlank()) return SkillResult.Error(message = "Текст SMS не может быть пустым")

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

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            try {
                val subscriptionId = (params["subscription_id"] as? Number)?.toInt() ?: -1
                val smsManager = if (subscriptionId >= 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                    SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
                } else {
                    SmsManager.getDefault()
                }
                val parts = smsManager.divideMessage(text)
                if (parts.size > MAX_PARTS) {
                    return SkillResult.Error(
                        message = "Слишком длинное SMS: ${parts.size} частей (максимум $MAX_PARTS)"
                    )
                }
                val messageId = UUID.randomUUID().toString()
                val sentIntents = ArrayList<PendingIntent>(parts.size)
                val deliveryIntents = ArrayList<PendingIntent>(parts.size)
                for (index in parts.indices) {
                    sentIntents.add(statusIntent(messageId, number, index, parts.size, SmsStatusReceiver.ACTION_SENT))
                    deliveryIntents.add(
                        statusIntent(messageId, number, index, parts.size, SmsStatusReceiver.ACTION_DELIVERED)
                    )
                }
                if (parts.size == 1) {
                    smsManager.sendTextMessage(
                        number,
                        null,
                        parts[0],
                        sentIntents[0],
                        deliveryIntents[0]
                    )
                } else {
                    smsManager.sendMultipartTextMessage(
                        number,
                        null,
                        parts,
                        sentIntents,
                        deliveryIntents
                    )
                }
                return SkillResult.Success(
                    message = "✉️ SMS передано на отправку: $number" +
                        if (parts.size > 1) " (${parts.size} части)" else "",
                    responseType = ResponseType.TEXT,
                    data = mapOf(
                        "sms_status" to "queued",
                        "message_id" to messageId,
                        "phone" to number,
                        "parts" to parts.size
                    )
                )
            } catch (e: Exception) {
                // Ниже — честный fallback в SMS-приложение.
                println("SmsSkill: direct send failed: ${e.message}")
            }
        }

        try {
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("smsto:$number")
                putExtra("sms_body", text)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
            val permNote = if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                " (нет разрешения на отправку)"
            } else ""
            return SkillResult.Success(
                message = "✉️ Открыто SMS для $number$permNote",
                responseType = ResponseType.TEXT,
                data = mapOf("sms_status" to "opened_app", "phone" to number)
            )
        } catch (e: Exception) {
            return SkillResult.Error(message = "Не удалось отправить SMS: ${e.message}")
        }
    }

    private fun statusIntent(
        messageId: String,
        number: String,
        part: Int,
        total: Int,
        action: String
    ): PendingIntent {
        val intent = Intent(context, SmsStatusReceiver::class.java).apply {
            this.action = action
            putExtra(SmsStatusReceiver.EXTRA_NUMBER, number)
            putExtra(SmsStatusReceiver.EXTRA_MESSAGE_ID, messageId)
            putExtra(SmsStatusReceiver.EXTRA_PART, part)
            putExtra(SmsStatusReceiver.EXTRA_TOTAL, total)
        }
        val requestCode = (messageId.hashCode() * 31 + part) * 2 + if (action == SmsStatusReceiver.ACTION_SENT) 0 else 1
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
