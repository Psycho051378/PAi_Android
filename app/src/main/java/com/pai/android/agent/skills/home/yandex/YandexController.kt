package com.pai.android.agent.skills.home.yandex

import com.pai.android.agent.skills.home.device.ControlResult
import com.pai.android.agent.skills.home.device.DeviceController
import com.pai.android.agent.skills.home.device.StatefulController
import com.pai.android.agent.skills.home.identity.DeviceState
import com.pai.android.data.model.SmartHomeDevice
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Управление Yandex Smart Home через официальный IoT API.
 *
 * Устройства не имеют локального IP: диспетчер передаёт синтетический ключ
 * `yandex:device:<id>` / `yandex:scenario:<id>`. [attach] кеширует
 * capabilities, чтобы не делать лишний GET перед каждой командой.
 */
@Singleton
class YandexController @Inject constructor(
    private val client: YandexSmartHomeClient
) : StatefulController {

    override val protocol: String = "YANDEX"

    private data class Target(
        val kind: String,
        val id: String,
        val capabilities: JSONArray
    )

    private val targets = ConcurrentHashMap<String, Target>()

    fun attach(device: SmartHomeDevice) {
        val kind = YandexDeviceMapper.kindOf(device) ?: YandexDeviceMapper.KIND_DEVICE
        val id = YandexDeviceMapper.yandexIdOf(device) ?: return
        val caps = runCatching {
            JSONObject(device.metadata).optJSONArray("capabilities") ?: JSONArray()
        }.getOrDefault(JSONArray())
        targets[device.ip] = Target(kind, id, caps)
    }

    override suspend fun turnOn(ip: String, port: Int): ControlResult =
        turn(ip, true)

    override suspend fun turnOff(ip: String, port: Int): ControlResult =
        turn(ip, false)

    private suspend fun turn(ip: String, on: Boolean): ControlResult {
        val target = target(ip)
        return try {
            when (target.kind) {
                YandexDeviceMapper.KIND_SCENARIO -> {
                    client.runScenario(target.id)
                    ControlResult(true, "сценарий запущен")
                }
                YandexDeviceMapper.KIND_GROUP -> {
                    val action = action("devices.capabilities.on_off", "on", on)
                    client.executeGroupActions(target.id, JSONArray().put(action))
                    ControlResult(true, if (on) "группа включена" else "группа выключена")
                }
                else -> {
                    val action = action("devices.capabilities.on_off", "on", on)
                    client.executeDeviceActions(target.id, JSONArray().put(action))
                    ControlResult(true, if (on) "включено" else "выключено")
                }
            }
        } catch (e: Exception) {
            ControlResult(false, error = e.message ?: "Ошибка Yandex")
        }
    }

    override suspend fun setBrightness(ip: String, port: Int, level: Int): ControlResult {
        val target = target(ip)
        val value = level.coerceIn(0, 100)
        val brightness = findCapability(target, "devices.capabilities.range", "brightness")
            ?: findCapability(target, "devices.capabilities.screen_brightness", null)
            ?: return ControlResult(false, error = "Устройство не поддерживает яркость")
        return execute(
            target,
            action(
                brightness.optString("type", "devices.capabilities.range"),
                "brightness",
                value
            ),
            "яркость изменена"
        )
    }

    override suspend fun setColorTemp(ip: String, port: Int, temp: Int): ControlResult {
        val target = target(ip)
        if (findCapability(target, "devices.capabilities.color_setting", "temperature_k") == null &&
            findCapability(target, "devices.capabilities.color_setting", null) == null
        ) {
            return ControlResult(false, error = "Устройство не поддерживает цветовую температуру")
        }
        return execute(
            target,
            action("devices.capabilities.color_setting", "temperature_k", temp),
            "цветовая температура изменена"
        )
    }

    override suspend fun setRGB(ip: String, port: Int, r: Int, g: Int, b: Int): ControlResult {
        val target = target(ip)
        val color = findCapability(target, "devices.capabilities.color_setting", null)
            ?: return ControlResult(false, error = "Устройство не поддерживает цвет")
        val model = color.optJSONObject("parameters")?.opt("color_model")?.toString().orEmpty().lowercase()
        if (!model.contains("rgb")) {
            return ControlResult(false, error = "Yandex-устройство не поддерживает RGB (только HSV/температура)")
        }
        val packed = (r.coerceIn(0, 255) shl 16) or
            (g.coerceIn(0, 255) shl 8) or
            b.coerceIn(0, 255)
        return execute(
            target,
            action("devices.capabilities.color_setting", "rgb", packed),
            "цвет изменён"
        )
    }

    override suspend fun ping(ip: String, port: Int): Boolean {
        val target = target(ip)
        return try {
            when (target.kind) {
                YandexDeviceMapper.KIND_DEVICE -> client.device(target.id)
                else -> client.userInfo()
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    override suspend fun customCommand(
        ip: String,
        port: Int,
        command: String,
        params: Map<String, Any>
    ): ControlResult {
        val target = target(ip)
        return when (command.lowercase()) {
            "set_mode", "mode" -> {
                val cap = findCapability(target, "devices.capabilities.mode", null)
                    ?: return ControlResult(false, error = "Устройство не поддерживает режимы")
                val state = cap.optJSONObject("state")
                val instance = (params["instance"] as? String)
                    ?: state?.optString("instance").orEmpty().ifBlank { "mode" }
                val desired = (params["mode"] ?: params["value"] ?: "").toString()
                val value = resolveModeValue(cap, desired)
                execute(
                    target,
                    action("devices.capabilities.mode", instance, value),
                    "режим изменён"
                )
            }
            "set_fan_speed", "fan_speed" -> {
                val cap = findCapability(target, "devices.capabilities.mode", "fan_speed")
                    ?: findCapability(target, "devices.capabilities.mode", null)
                    ?: return ControlResult(false, error = "Скорость вентилятора не поддерживается")
                val instance = cap.optJSONObject("state")?.optString("instance").orEmpty()
                    .ifBlank { "fan_speed" }
                val desired = (params["speed"] ?: params["mode"] ?: "medium").toString()
                val value = resolveModeValue(cap, desired)
                execute(
                    target,
                    action("devices.capabilities.mode", instance, value),
                    "скорость изменена"
                )
            }
            "set_humidity", "set_target_humidity" -> {
                findCapability(target, "devices.capabilities.range", "humidity")
                    ?: return ControlResult(false, error = "Целевая влажность не поддерживается")
                val level = (params["level"] as? Number)?.toInt()
                    ?: (params["level"] as? String)?.toIntOrNull()
                    ?: 50
                execute(
                    target,
                    action("devices.capabilities.range", "humidity", level),
                    "целевая влажность изменена"
                )
            }
            "set_temperature", "temperature" -> {
                findCapability(target, "devices.capabilities.range", "temperature")
                    ?: return ControlResult(false, error = "Целевая температура не поддерживается")
                val level = (params["level"] as? Number)?.toInt()
                    ?: (params["level"] as? String)?.toIntOrNull()
                    ?: 22
                execute(
                    target,
                    action("devices.capabilities.range", "temperature", level),
                    "температура изменена"
                )
            }
            "set_volume", "volume" -> {
                findCapability(target, "devices.capabilities.range", "volume")
                    ?: return ControlResult(false, error = "Громкость не поддерживается")
                val level = (params["level"] as? Number)?.toInt()
                    ?: (params["level"] as? String)?.toIntOrNull()
                    ?: 50
                execute(
                    target,
                    action("devices.capabilities.range", "volume", level),
                    "громкость изменена"
                )
            }
            "toggle" -> {
                val cap = findCapability(target, "devices.capabilities.toggle", null)
                    ?: return ControlResult(false, error = "Переключатель не поддерживается")
                val instance = (params["instance"] as? String)
                    ?: cap.optJSONObject("state")?.optString("instance").orEmpty().ifBlank { "toggle" }
                val value = when (val raw = params["value"] ?: params["on"] ?: true) {
                    is Boolean -> raw
                    is String -> raw.equals("true", true) || raw == "1" || raw.equals("on", true)
                    is Number -> raw.toInt() != 0
                    else -> true
                }
                execute(
                    target,
                    action("devices.capabilities.toggle", instance, value),
                    "переключатель изменён"
                )
            }
            "run_scenario", "scenario" -> {
                if (target.kind == YandexDeviceMapper.KIND_SCENARIO) {
                    try {
                        client.runScenario(target.id)
                        ControlResult(true, "сценарий запущен")
                    } catch (e: Exception) {
                        ControlResult(false, error = e.message ?: "Ошибка сценария")
                    }
                } else {
                    ControlResult(false, error = "Это не сценарий Yandex")
                }
            }
            "status", "get_status" -> {
                val state = readState(ip, port)
                ControlResult(
                    true,
                    state?.describe() ?: when (target.kind) {
                        YandexDeviceMapper.KIND_SCENARIO -> "сценарий готов к запуску"
                        YandexDeviceMapper.KIND_GROUP -> "группа доступна"
                        else -> "нет данных"
                    }
                )
            }
            else -> ControlResult(false, error = "Неизвестная команда Yandex: $command")
        }
    }

    override suspend fun readState(ip: String, port: Int): DeviceState? {
        val target = target(ip)
        if (target.kind != YandexDeviceMapper.KIND_DEVICE) return null
        return try {
            parseState(client.device(target.id))
        } catch (e: Exception) {
            null
        }
    }

    private fun parseState(device: JSONObject): DeviceState {
        var power: Boolean? = null
        var brightness: Int? = null
        var colorTemp: Int? = null
        var rgb: Triple<Int, Int, Int>? = null
        var battery: Int? = null
        val extra = linkedMapOf<String, String>()

        device.optJSONArray("capabilities")?.forEachObject { cap ->
            val type = cap.optString("type", "")
            val state = cap.optJSONObject("state") ?: return@forEachObject
            val instance = state.optString("instance", "")
            val value = state.opt("value")
            when (type) {
                "devices.capabilities.on_off" -> power = asBool(value)
                "devices.capabilities.range" -> {
                    val number = asInt(value)
                    when (instance) {
                        "brightness" -> brightness = number
                        else -> if (number != null) extra[instance] = number.toString()
                    }
                }
                "devices.capabilities.screen_brightness" -> brightness = asInt(value)
                "devices.capabilities.color_setting" -> {
                    when (instance) {
                        "rgb" -> asInt(value)?.let { packed ->
                            rgb = Triple((packed shr 16) and 0xFF, (packed shr 8) and 0xFF, packed and 0xFF)
                        }
                        "temperature_k" -> colorTemp = asInt(value)
                        else -> value?.let { extra[instance] = it.toString() }
                    }
                }
                "devices.capabilities.mode",
                "devices.capabilities.toggle" -> value?.let { extra[instance] = it.toString() }
            }
        }

        device.optJSONArray("properties")?.forEachObject { prop ->
            val state = prop.optJSONObject("state") ?: return@forEachObject
            val instance = state.optString("instance", "")
            val value = state.opt("value") ?: return@forEachObject
            when (instance) {
                "battery_level" -> battery = asInt(value)
                "temperature", "humidity", "water_level", "illumination", "pressure" ->
                    extra[instance] = value.toString()
            }
        }

        return DeviceState(
            power = power,
            brightness = brightness,
            colorTempKelvin = colorTemp,
            rgb = rgb,
            battery = battery,
            extra = extra
        )
    }

    private fun target(ip: String): Target {
        targets[ip]?.let { return it }
        val key = ip.removePrefix(YandexDeviceMapper.KEY_PREFIX)
        val parts = key.split(":", limit = 2)
        val kind = when (parts.firstOrNull()) {
            YandexDeviceMapper.KIND_SCENARIO -> YandexDeviceMapper.KIND_SCENARIO
            YandexDeviceMapper.KIND_GROUP -> YandexDeviceMapper.KIND_GROUP
            else -> YandexDeviceMapper.KIND_DEVICE
        }
        val target = Target(kind, parts.getOrElse(1) { key }, JSONArray())
        targets[ip] = target
        return target
    }

    private fun findCapability(target: Target, type: String, instance: String?): JSONObject? {
        var fallback: JSONObject? = null
        target.capabilities.forEachObject { cap ->
            if (cap.optString("type") == type) {
                if (instance == null) return@forEachObject
                val stateInstance = cap.optJSONObject("state")?.optString("instance").orEmpty()
                val paramInstance = cap.optJSONObject("parameters")?.optString("instance").orEmpty()
                if (stateInstance == instance || paramInstance == instance) {
                    fallback = cap
                    return@forEachObject
                }
                if (fallback == null) fallback = cap
            }
        }
        return fallback
    }

    private fun action(type: String, instance: String, value: Any): JSONObject =
        JSONObject()
            .put("type", type)
            .put(
                "state",
                JSONObject()
                    .put("instance", instance)
                    .put("value", value)
            )

    private suspend fun execute(target: Target, action: JSONObject, message: String): ControlResult {
        return try {
            client.executeDeviceActions(target.id, JSONArray().put(action))
            ControlResult(true, message)
        } catch (e: Exception) {
            ControlResult(false, error = e.message ?: "Ошибка Yandex")
        }
    }

    private fun resolveModeValue(cap: JSONObject, desired: String): String {
        val wanted = desired.trim().lowercase()
        val modes = cap.optJSONObject("parameters")?.optJSONArray("modes")
        if (modes != null) {
            var match: String? = null
            modes.forEachObject { mode ->
                val value = mode.optString("value")
                val name = mode.optString("name").lowercase()
                if (match == null && (value.equals(wanted, true) || name == wanted)) {
                    match = value
                }
            }
            match?.let { return it }
        }
        return when (wanted) {
            "night", "ночь", "sleep" -> "night"
            "favorite", "fav", "избранное" -> "favorite"
            "auto", "авто" -> "auto"
            "low", "мин" -> "low"
            "medium", "mid", "средний" -> "medium"
            "high", "max", "турбо" -> "high"
            "quiet", "silent", "тихий" -> "quiet"
            else -> desired
        }
    }

    private fun asBool(value: Any?): Boolean? = when (value) {
        is Boolean -> value
        is Number -> value.toInt() != 0
        is String -> when (value.lowercase()) {
            "true", "on", "1" -> true
            "false", "off", "0" -> false
            else -> null
        }
        else -> null
    }

    private fun asInt(value: Any?): Int? = when (value) {
        is Number -> value.toInt()
        is String -> value.toIntOrNull()
        else -> null
    }
}
