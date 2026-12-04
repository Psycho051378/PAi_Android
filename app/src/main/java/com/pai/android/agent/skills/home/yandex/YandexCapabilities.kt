package com.pai.android.agent.skills.home.yandex

import com.pai.android.agent.skills.home.device.Capability
import com.pai.android.agent.skills.home.device.CapabilityType
import com.pai.android.data.model.SmartHomeDevice
import org.json.JSONArray
import org.json.JSONObject

/**
 * Динамические возможности Yandex-устройства по его же capabilities.
 *
 * Нужны LLM и Home-экрану: один и тот же protocol=YANDEX может быть лампой,
 * телевизором, станцией, кондиционером или сценарием.
 */
object YandexCapabilityMapper {

    fun forDevice(device: SmartHomeDevice): List<Capability> {
        val kind = YandexDeviceMapper.kindOf(device)
        if (kind == YandexDeviceMapper.KIND_SCENARIO) {
            return listOf(
                Capability(CapabilityType.SCENARIO, "Запустить сценарий"),
                Capability(CapabilityType.NAME, "Переименовать сценарий")
            )
        }
        if (kind == YandexDeviceMapper.KIND_GROUP) {
            return listOf(
                Capability(CapabilityType.POWER, "Включить/выключить группу"),
                Capability(CapabilityType.NAME, "Переименовать группу")
            )
        }

        val root = runCatching { JSONObject(device.metadata) }.getOrNull()
        val caps = root?.optJSONArray("capabilities") ?: JSONArray()
        val result = mutableListOf<Capability>()
        addIfMissing(result, Capability(CapabilityType.STATUS, "Статус и показания"))
        addIfMissing(result, Capability(CapabilityType.NAME, "Переименовать устройство"))

        caps.forEachObject { cap ->
            val type = cap.optString("type", "")
            val params = cap.optJSONObject("parameters") ?: JSONObject()
            val state = cap.optJSONObject("state")
            val instance = state?.optString("instance").orEmpty().ifBlank {
                params.optString("instance")
            }
            when {
                type == "devices.capabilities.on_off" -> {
                    addIfMissing(result, Capability(CapabilityType.POWER, "Включить/выключить"))
                }
                type == "devices.capabilities.screen_brightness" -> {
                    addIfMissing(result, Capability(CapabilityType.BRIGHTNESS, "Яркость экрана", mapOf("min" to 0, "max" to 100)))
                }
                type == "devices.capabilities.range" -> {
                    when (instance) {
                        "brightness" -> addIfMissing(
                            result,
                            Capability(CapabilityType.BRIGHTNESS, "Яркость 0-100", rangeParams(params))
                        )
                        "volume" -> addIfMissing(
                            result,
                            Capability(CapabilityType.VOLUME, "Громкость", rangeParams(params))
                        )
                        "humidity" -> addIfMissing(
                            result,
                            Capability(CapabilityType.TARGET_HUMIDITY, "Целевая влажность", rangeParams(params))
                        )
                        "temperature" -> addIfMissing(
                            result,
                            Capability(CapabilityType.TEMPERATURE, "Целевая температура", rangeParams(params))
                        )
                        else -> Unit
                    }
                }
                type == "devices.capabilities.color_setting" -> {
                    val models = params.opt("color_model")
                    val text = models?.toString().orEmpty().lowercase()
                    if (text.contains("rgb")) {
                        addIfMissing(result, Capability(CapabilityType.RGB, "Цвет"))
                    }
                    if (text.contains("temperature_k") || params.has("temperature_k")) {
                        addIfMissing(
                            result,
                            Capability(
                                CapabilityType.COLOR_TEMP,
                                "Цветовая температура",
                                mapOf("min" to 2000, "max" to 6500)
                            )
                        )
                    }
                }
                type == "devices.capabilities.mode" -> {
                    val modes = modeValues(params)
                    addIfMissing(
                        result,
                        Capability(
                            CapabilityType.MODE,
                            "Режим${if (instance.isBlank()) "" else " $instance"}",
                            mapOf(
                                "instance" to instance,
                                "modes" to modes
                            )
                        )
                    )
                }
                type == "devices.capabilities.toggle" -> {
                    addIfMissing(
                        result,
                        Capability(
                            CapabilityType.TOGGLE,
                            "Переключатель${if (instance.isBlank()) "" else " $instance"}",
                            mapOf("instance" to instance)
                        )
                    )
                }
            }
        }

        return result
    }

    fun supportsAction(device: SmartHomeDevice, action: String): Boolean {
        val caps = forDevice(device)
        return when (action) {
            "turn_on", "turn_off", "start", "stop" ->
                caps.any { it.type == CapabilityType.POWER || it.type == CapabilityType.SCENARIO }
            "set_brightness" -> caps.any { it.type == CapabilityType.BRIGHTNESS }
            "set_rgb" -> caps.any { it.type == CapabilityType.RGB }
            "set_color_temp" -> caps.any { it.type == CapabilityType.COLOR_TEMP }
            "set_mode" -> caps.any { it.type == CapabilityType.MODE }
            "set_fan_speed" -> caps.any { it.type == CapabilityType.MODE }
            "set_humidity", "set_target_humidity" -> caps.any { it.type == CapabilityType.TARGET_HUMIDITY }
            "set_volume" -> caps.any { it.type == CapabilityType.VOLUME }
            "toggle" -> caps.any { it.type == CapabilityType.TOGGLE }
            "run_scenario" -> caps.any { it.type == CapabilityType.SCENARIO }
            else -> true
        }
    }

    private fun addIfMissing(target: MutableList<Capability>, capability: Capability) {
        if (target.none { it.type == capability.type && it.params == capability.params }) {
            target.add(capability)
        }
    }

    private fun rangeParams(params: JSONObject): Map<String, Any> {
        val range = params.optJSONObject("range") ?: return emptyMap()
        val result = mutableMapOf<String, Any>()
        range.opt("min")?.let { result["min"] = it }
        range.opt("max")?.let { result["max"] = it }
        range.opt("precision")?.let { result["precision"] = it }
        return result
    }

    private fun modeValues(params: JSONObject): List<String> {
        val modes = params.optJSONArray("modes") ?: return emptyList()
        return modes.mapObjects { mode ->
            mode.optString("value").ifBlank { mode.optString("name") }
        }.filter { it.isNotBlank() }
    }
}
