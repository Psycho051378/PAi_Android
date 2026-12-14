package com.pai.android.agent.skills.home.mqtt

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.pai.android.agent.skills.home.identity.DeviceState

/**
 * Разбор состояния из MQTT state-топика.
 *
 * Поддерживает:
 * - payload, совпадающий с on/off payload привязки;
 * - ON/OFF, true/false, 1/0, open/closed;
 * - JSON с ключами state/status/power/switch/on и brightness/brightness_pct/level.
 *
 * Яркость в JSON 0–255 (Home Assistant) переводится в проценты.
 * Gson, а не org.json: парсер должен работать и в JVM-тестах.
 */
object MqttStateParser {

    private val POWER_KEYS = listOf("state", "status", "power", "switch", "on")
    private val BRIGHTNESS_KEYS = listOf("brightness_pct", "brightness", "level", "dimmer")

    fun parse(payload: String?, binding: MqttDeviceBinding): DeviceState? {
        val text = payload?.trim()?.takeIf { it.isNotEmpty() } ?: return null

        val json = runCatching { JsonParser.parseString(text) }
            .getOrNull()
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
        if (json != null) {
            val power = POWER_KEYS.firstNotNullOfOrNull { key ->
                val element = json.get(key) ?: return@firstNotNullOfOrNull null
                if (element.isJsonPrimitive) power(element.asString, binding) else null
            }
            val brightness = BRIGHTNESS_KEYS.firstNotNullOfOrNull { key ->
                brightness(json, key)
            }
            if (power != null || brightness != null) {
                return DeviceState(power = power, brightness = brightness)
            }
        }

        power(text, binding)?.let { return DeviceState(power = it) }
        text.toIntOrNull()?.takeIf { it in 0..100 }?.let {
            return DeviceState(brightness = it)
        }
        return null
    }

    private fun power(raw: String?, binding: MqttDeviceBinding): Boolean? {
        val value = raw?.trim()?.lowercase() ?: return null
        if (binding.onPayload.isNotBlank() && value == binding.onPayload.trim().lowercase()) {
            return true
        }
        if (binding.offPayload.isNotBlank() && value == binding.offPayload.trim().lowercase()) {
            return false
        }
        return when (value) {
            "on", "true", "1", "open" -> true
            "off", "false", "0", "closed" -> false
            else -> null
        }
    }

    private fun brightness(json: JsonObject, key: String): Int? {
        val element = json.get(key) ?: return null
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) return null
        val raw = runCatching { element.asInt }.getOrNull() ?: return null
        return when (key) {
            "brightness" -> when (raw) {
                in 0..100 -> raw
                in 101..255 -> raw * 100 / 255
                else -> null
            }
            else -> raw.takeIf { it in 0..100 }
        }
    }
}
