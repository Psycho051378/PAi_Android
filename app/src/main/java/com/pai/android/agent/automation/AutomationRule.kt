package com.pai.android.agent.automation

import java.util.UUID

/**
 * Правило событийной автоматизации.
 *
 * trigger: notification | sms | battery | wifi | app | geofence
 * filter:  пакет, отправитель SMS, SSID, имя пакета или метка гео-зоны
 * contains: необязательная подстрока в тексте события
 * prompt:  что выполнить агенту
 * notificationText: текст уведомления, если действие не требует агента
 */
data class AutomationRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val trigger: String = TRIGGER_NOTIFICATION,
    val filter: String = "",
    val contains: String = "",
    val prompt: String = "",
    val notificationText: String = "",
    val enabled: Boolean = true,
    val cooldownMinutes: Int = 5,
    val lastRunAt: Long = 0L,
    val lastResult: String = ""
) {
    companion object {
        const val TRIGGER_NOTIFICATION = "notification"
        const val TRIGGER_SMS = "sms"
        const val TRIGGER_BATTERY = "battery"
        const val TRIGGER_WIFI = "wifi"
        const val TRIGGER_APP = "app"
        const val TRIGGER_GEOFENCE = "geofence"

        val TRIGGERS = setOf(
            TRIGGER_NOTIFICATION,
            TRIGGER_SMS,
            TRIGGER_BATTERY,
            TRIGGER_WIFI,
            TRIGGER_APP,
            TRIGGER_GEOFENCE
        )
    }
}

/** Чистая проверка события, вынесена для unit-тестов. */
object AutomationMatcher {
    fun matches(rule: AutomationRule, source: String, text: String): Boolean {
        if (rule.filter.isNotBlank()) {
            val filter = rule.filter.trim()
            val sourceMatches = when (rule.trigger) {
                AutomationRule.TRIGGER_BATTERY ->
                    filter.split(',', ';')
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .any { it.equals(source, ignoreCase = true) }
                AutomationRule.TRIGGER_WIFI, AutomationRule.TRIGGER_GEOFENCE ->
                    source.contains(filter, ignoreCase = true) ||
                        text.contains(filter, ignoreCase = true)
                else -> source.contains(filter, ignoreCase = true)
            }
            if (!sourceMatches) return false
        }
        if (rule.contains.isNotBlank()) {
            return text.contains(rule.contains.trim(), ignoreCase = true)
        }
        return true
    }
}
