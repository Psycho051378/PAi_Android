package com.pai.android.agent.automation

import com.pai.android.agent.Intent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Событийные автоматизации: «когда X, сделай Y».
 *
 * Время и cron остаются у task_scheduler. Здесь — уведомления, SMS, батарея,
 * Wi-Fi и запуск приложений. Правило хранит фильтр события и действие:
 * промпт агенту и/или текст уведомления.
 */
@Singleton
class AutomationSkill @Inject constructor(
    private val store: AutomationStore,
    private val engine: AutomationEngine,
    private val wifiTriggerMonitor: WifiTriggerMonitor,
    private val geofenceMonitor: GeofenceMonitor
) : Skill {

    override val name: String = "automation"
    override val description: String =
        "Event-driven automations: when a notification/SMS/battery/Wi-Fi/app/geofence event " +
            "matches, run an agent prompt and/or show a notification. Geofence rules match active " +
            "geo tasks by label/address and fire on enter/exit. Time-based schedules stay in " +
            "task_scheduler. Commands: list, add, remove, enable, disable, run, status, check_geofence."

    override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean {
        val command = (params["command"] ?: params["action"])?.toString()?.lowercase()
        return command == name || command in COMMANDS
    }

    override fun getToolSchema(): String = """
        {
          "type": "object",
          "properties": {
            "command": {"enum": ["list", "add", "remove", "enable", "disable", "run", "status", "check_geofence"]},
            "rule_id": {"type": "string", "description": "Rule id for remove/enable/disable/run."},
            "name": {"type": "string", "description": "Human-readable rule name."},
            "trigger": {"enum": ["notification", "sms", "battery", "wifi", "app", "geofence"]},
            "filter": {"type": "string", "description": "Package name, SMS sender, SSID, battery state (charging|discharging|low|okay), or geo task label/address substring. Empty = any."},
            "contains": {"type": "string", "description": "Optional substring in the event text."},
            "prompt": {"type": "string", "description": "Agent prompt to run when the event matches."},
            "notification_text": {"type": "string", "description": "Notification body; supports {source} and {text}."},
            "cooldown_minutes": {"type": "integer", "description": "Minimum minutes between runs, default 5."}
          },
          "required": ["command"]
        }
    """.trimIndent()

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val command = (params["command"] ?: params["action"])?.toString()?.trim()?.lowercase()
            ?: "list"
        return when (command) {
            name, "list" -> list()
            "add" -> add(params)
            "remove", "delete" -> remove(params)
            "enable" -> setEnabled(params, true)
            "disable" -> setEnabled(params, false)
            "run", "test" -> run(params)
            "status" -> status()
            "check_geofence", "geofence" -> checkGeofence()
            else -> SkillResult.Error("Неизвестное действие automation: $command")
        }
    }

    private fun list(): SkillResult {
        val rules = store.rules()
        if (rules.isEmpty()) {
            return SkillResult.Success(
                "Автоматизаций пока нет. Добавьте правило: trigger=notification|sms|battery|wifi|app|geofence, filter, prompt или notification_text.",
                mapOf("count" to 0),
                ResponseType.TEXT
            )
        }
        val date = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        val text = rules.joinToString("\n\n") { rule ->
            buildString {
                appendLine("${if (rule.enabled) "🟢" else "⚪"} ${rule.name.ifBlank { rule.id }}")
                appendLine("   id: ${rule.id}")
                append("   ${rule.trigger}")
                if (rule.filter.isNotBlank()) append(" · filter=${rule.filter}")
                if (rule.contains.isNotBlank()) append(" · contains=${rule.contains}")
                appendLine()
                if (rule.prompt.isNotBlank()) appendLine("   prompt: ${rule.prompt.take(160)}")
                if (rule.notificationText.isNotBlank()) {
                    appendLine("   notify: ${rule.notificationText.take(160)}")
                }
                append("   cooldown: ${rule.cooldownMinutes} мин")
                if (rule.lastRunAt > 0) {
                    append(" · последний запуск: ${date.format(Date(rule.lastRunAt))}")
                }
                if (rule.lastResult.isNotBlank()) {
                    appendLine().append("   результат: ${rule.lastResult.take(200)}")
                }
            }
        }
        return SkillResult.Success(
            "Автоматизации (${rules.size}):\n\n$text",
            mapOf("count" to rules.size),
            ResponseType.TEXT
        )
    }

    private fun add(params: Map<String, Any>): SkillResult {
        val trigger = params["trigger"]?.toString()?.trim()?.lowercase()
            ?: return SkillResult.Error(
                "Укажите trigger: notification, sms, battery, wifi, app или geofence"
            )
        if (trigger !in AutomationRule.TRIGGERS) {
            return SkillResult.Error("Неизвестный trigger: $trigger")
        }
        val prompt = params["prompt"]?.toString()?.trim().orEmpty()
        val notificationText = params["notification_text"]?.toString()?.trim().orEmpty()
            .ifBlank { params["notificationText"]?.toString()?.trim().orEmpty() }
        if (prompt.isBlank() && notificationText.isBlank()) {
            return SkillResult.Error("Укажите prompt или notification_text — что делать при событии")
        }
        val name = params["name"]?.toString()?.trim().orEmpty().ifBlank {
            "Automation: $trigger"
        }
        val rule = AutomationRule(
            name = name,
            trigger = trigger,
            filter = params["filter"]?.toString()?.trim().orEmpty(),
            contains = params["contains"]?.toString()?.trim().orEmpty(),
            prompt = prompt,
            notificationText = notificationText,
            cooldownMinutes = intParam(params, "cooldown_minutes") ?: 5
        )
        store.upsert(rule)
        wifiTriggerMonitor.refresh()
        return SkillResult.Success(
            "✅ Автоматизация создана: ${rule.name}\nID: ${rule.id}\n" +
                "Триггер: ${rule.trigger}${if (rule.filter.isNotBlank()) " · ${rule.filter}" else ""}",
            mapOf("rule_id" to rule.id, "trigger" to rule.trigger),
            ResponseType.TEXT
        )
    }

    private fun remove(params: Map<String, Any>): SkillResult {
        val rule = findRule(params) ?: return SkillResult.Error(ruleNotFound(params))
        return if (store.remove(rule.id)) {
            wifiTriggerMonitor.refresh()
            SkillResult.Success(
                "Удалено: ${rule.name.ifBlank { rule.id }}",
                mapOf("rule_id" to rule.id, "removed" to true),
                ResponseType.TEXT
            )
        } else {
            SkillResult.Error("Не удалось удалить правило")
        }
    }

    private fun setEnabled(params: Map<String, Any>, enabled: Boolean): SkillResult {
        val rule = findRule(params) ?: return SkillResult.Error(ruleNotFound(params))
        store.upsert(rule.copy(enabled = enabled))
        wifiTriggerMonitor.refresh()
        return SkillResult.Success(
            "${if (enabled) "Включено" else "Выключено"}: ${rule.name.ifBlank { rule.id }}",
            mapOf("rule_id" to rule.id, "enabled" to enabled),
            ResponseType.TEXT
        )
    }

    private suspend fun run(params: Map<String, Any>): SkillResult {
        val rule = findRule(params) ?: return SkillResult.Error(ruleNotFound(params))
        val result = engine.runRule(rule, source = "manual", text = "")
            ?: return SkillResult.Error("Правило не вернуло результат")
        return SkillResult.Success(
            "▶️ ${rule.name.ifBlank { rule.id }}: ${result.take(1_200)}",
            mapOf("rule_id" to rule.id, "result" to result.take(1_200)),
            ResponseType.TEXT
        )
    }

    private suspend fun checkGeofence(): SkillResult {
        val result = geofenceMonitor.checkOnce()
        return when {
            !result.available -> SkillResult.Error(
                "Нет свежей геолокации. Включите GPS и повторите.",
                details = "Геозона проверяется только при доступной локации."
            )
            result.error != null -> SkillResult.Error(
                "Ошибка проверки геозон: ${result.error}"
            )
            else -> SkillResult.Success(
                "📍 Геозоны проверены: ${result.evaluated}, " +
                    "входов: ${result.entered}, выходов: ${result.exited}",
                mapOf(
                    "evaluated" to result.evaluated,
                    "entered" to result.entered,
                    "exited" to result.exited
                ),
                ResponseType.TEXT
            )
        }
    }

    private fun status(): SkillResult {
        val rules = store.rules()
        val enabled = rules.count { it.enabled }
        val last = rules.maxByOrNull { it.lastRunAt }
        return SkillResult.Success(
            "Автоматизации: ${rules.size}, включено: $enabled" +
                if (last != null && last.lastRunAt > 0) {
                    ", последний запуск: ${last.name.ifBlank { last.id }}"
                } else {
                    ""
                },
            mapOf("count" to rules.size, "enabled" to enabled),
            ResponseType.TEXT
        )
    }

    private fun findRule(params: Map<String, Any>): AutomationRule? {
        val id = params["rule_id"]?.toString()?.trim().orEmpty()
            .ifBlank { params["id"]?.toString()?.trim().orEmpty() }
        if (id.isNotBlank()) return store.rule(id)
        val name = params["name"]?.toString()?.trim().orEmpty()
        if (name.isBlank()) return null
        return store.rules().firstOrNull {
            it.name.equals(name, ignoreCase = true) || it.id == name
        }
    }

    private fun ruleNotFound(params: Map<String, Any>): String {
        val id = params["rule_id"]?.toString()?.trim()
            ?: params["id"]?.toString()?.trim()
        return if (id.isNullOrBlank()) {
            "Укажите rule_id или name. Список: automation command=list"
        } else {
            "Правило не найдено: $id"
        }
    }

    private fun intParam(params: Map<String, Any>, key: String): Int? = when (val value = params[key]) {
        is Number -> value.toInt()
        is String -> value.toIntOrNull()
        else -> null
    }

    companion object {
        private val COMMANDS = setOf(
            "list", "add", "remove", "delete", "enable", "disable", "run", "test",
            "status", "check_geofence", "geofence"
        )
    }
}
