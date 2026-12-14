package com.pai.android.agent.skills

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import com.pai.android.agent.Intent as AgentIntent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Calendar
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Системные будильники и таймеры через AlarmClock intents.
 *
 * Android не даёт тихо удалять/менять чужие будильники: для этого
 * открывается системное приложение часов. Создание будильника и таймера
 * поддерживается напрямую (на большинстве прошивок — без открытия UI).
 */
@Singleton
class AlarmSkill @Inject constructor(
    @ApplicationContext private val context: Context
) : Skill {

    override val name: String = "alarm"

    override val description: String =
        "Системные будильники и таймеры: поставить будильник на время, " +
            "создать таймер, открыть список будильников. Команды: set, timer, show."

    override fun getToolSchema(): String = """
{
  "type": "object",
  "properties": {
    "command": {
      "type": "string",
      "enum": ["set", "timer", "show"],
      "description": "set — поставить будильник; timer — таймер; show — открыть часы."
    },
    "hour": {"type": "integer", "description": "Час будильника 0-23"},
    "minute": {"type": "integer", "description": "Минута будильника 0-59"},
    "message": {"type": "string", "description": "Подпись будильника"},
    "days": {
      "type": "array",
      "items": {"type": "integer"},
      "description": "Дни недели для повтора: 1=воскресенье, 2=понедельник, ... 7=суббота"
    },
    "minutes": {"type": "integer", "description": "Длительность таймера в минутах"},
    "seconds": {"type": "integer", "description": "Длительность таймера в секундах"},
    "skip_ui": {"type": "boolean", "description": "Не открывать приложение часов, если прошивка поддерживает"}
  },
  "required": ["command"]
}
""".trimIndent()

    override fun canHandle(intent: AgentIntent, query: String, params: Map<String, Any>): Boolean {
        if (params["command"]?.toString() in COMMANDS) return true
        val q = query.lowercase()
        return (q.contains("будильник") || q.contains("alarm")) ||
            (q.contains("таймер") || q.contains("timer"))
    }

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        return when (val command = params["command"]?.toString()?.lowercase()) {
            "set" -> setAlarm(params)
            "timer" -> setTimer(params)
            "show" -> openClock()
            else -> SkillResult.Error("Неизвестная команда будильника: $command")
        }
    }

    private fun setAlarm(params: Map<String, Any>): SkillResult {
        val hour = intParam(params, "hour", "hour_of_day")
            ?: return SkillResult.Error("Укажи час будильника, например 07:30.")
        val minute = intParam(params, "minute", "minutes")
            ?: 0
        if (hour !in 0..23 || minute !in 0..59) {
            return SkillResult.Error("Время будильника должно быть в диапазоне 00:00–23:59.")
        }

        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, boolParam(params, "skip_ui", true))
            params["message"]?.toString()?.takeIf { it.isNotBlank() }?.let {
                putExtra(AlarmClock.EXTRA_MESSAGE, it)
            }
            daysParam(params)?.let { putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, it) }
        }
        return launch(intent, "⏰ Будильник поставлен на %02d:%02d".format(hour, minute))
    }

    private fun setTimer(params: Map<String, Any>): SkillResult {
        val seconds = intParam(params, "seconds")
            ?: intParam(params, "minutes", "duration_minutes")?.let { it * 60 }
            ?: return SkillResult.Error("Укажи длительность таймера в минутах или секундах.")
        if (seconds <= 0) return SkillResult.Error("Длительность таймера должна быть больше нуля.")
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, boolParam(params, "skip_ui", true))
            params["message"]?.toString()?.takeIf { it.isNotBlank() }?.let {
                putExtra(AlarmClock.EXTRA_MESSAGE, it)
            }
        }
        val label = if (seconds % 60 == 0) "${seconds / 60} мин" else "$seconds сек"
        return launch(intent, "⏱️ Таймер поставлен на $label")
    }

    private fun openClock(): SkillResult {
        val intent = Intent(AlarmClock.ACTION_SHOW_ALARMS)
        return launch(intent, "Открываю часы и будильники.")
    }

    private fun launch(intent: Intent, successMessage: String): SkillResult {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            SkillResult.Success(successMessage, responseType = ResponseType.TEXT)
        } catch (e: ActivityNotFoundException) {
            SkillResult.Error("На устройстве нет приложения часов, поддерживающего будильники.")
        } catch (e: Exception) {
            SkillResult.Error("Не удалось открыть будильник: ${e.message ?: "ошибка"}")
        }
    }

    private fun intParam(params: Map<String, Any>, vararg keys: String): Int? {
        for (key in keys) {
            when (val value = params[key]) {
                is Number -> return value.toInt()
                is String -> value.trim().toIntOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun boolParam(params: Map<String, Any>, key: String, default: Boolean): Boolean =
        when (val value = params[key]) {
            is Boolean -> value
            is String -> value.equals("true", ignoreCase = true)
            is Number -> value.toInt() != 0
            else -> default
        }

    private fun daysParam(params: Map<String, Any>): ArrayList<Int>? {
        val raw = params["days"] ?: params["weekdays"] ?: return null
        val values = when (raw) {
            is Collection<*> -> raw.mapNotNull { (it as? Number)?.toInt() ?: it.toString().toIntOrNull() }
            is Array<*> -> raw.mapNotNull { (it as? Number)?.toInt() ?: it.toString().toIntOrNull() }
            is String -> raw.split(",", " ").mapNotNull { it.trim().toIntOrNull() }
            else -> emptyList()
        }.filter { it in Calendar.SUNDAY..Calendar.SATURDAY }
        return if (values.isEmpty()) null else ArrayList(values.distinct())
    }

    private companion object {
        val COMMANDS = setOf("set", "timer", "show")
    }
}
