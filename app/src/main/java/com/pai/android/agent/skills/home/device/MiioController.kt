package com.pai.android.agent.skills.home.device

import com.chaquo.python.Python
import com.pai.android.agent.skills.home.identity.DeviceState
import com.pai.android.data.model.DeviceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Контроллер для Xiaomi MiIO устройств (пылесос, увлажнитель и т.д.).
 *
 * Вызывает Python-скрипт [miio_control] через Chaquopy для локального
 * управления по UDP протоколу MiIO. Требует device token, который
 * получается через Mi Cloud API из настроек.
 *
 * Token'ы кешируются по IP: [tokenCache]. При смене IP устройства
 * токен обновляется из deviceConfig в SmartHomeDispatcher.
 *
 * Профиль устройства тоже кешируется по IP: от него зависит диалект
 * команд — legacy miIO (пылесос) или MIoT (увлажнитель ca7).
 */
@Singleton
class MiioController @Inject constructor() : StatefulController {

    override val protocol: String = "MIIO"

    /** Кеш токенов: IP -> token */
    private val tokenCache = ConcurrentHashMap<String, String>()

    /** Кеш профиля устройства: IP -> HUMIDIFIER / VACUUM / LIGHT / OTHER. */
    private val profileCache = ConcurrentHashMap<String, String>()

    /** Кеш модели: IP -> zhimi.humidifier.ca7 и т.п. */
    private val modelCache = ConcurrentHashMap<String, String>()

    companion object {
        private const val MODULE = "miio_control"
        private const val FUNCTION = "control"

        /** Состояния пылесоса, означающие «едет/убирает». */
        private val ACTIVE_STATES = setOf(
            "cleaning", "returning", "spot", "zoned_clean", "segment_clean", "paused"
        )
        private val IDLE_STATES = setOf("docked", "charging", "idle", "unknown")
    }

    fun setToken(ip: String, token: String) {
        if (token.isNotBlank()) {
            tokenCache[ip] = token
        }
    }

    /**
     * Подсказать Python-модулю профиль устройства.
     * Для увлажнителя включается MIoT-диалект (set_properties/get_properties),
     * для пылесоса — legacy app_start/app_stop.
     */
    fun setDeviceProfile(ip: String, deviceType: String) {
        profileCache[ip] = deviceType.uppercase()
    }

    /**
     * Модель нужна, чтобы выбрать правильную карту MIoT-свойств.
     * Пустая строка означает «пусть Python спросит miIO.info».
     */
    fun setDeviceModel(ip: String, model: String) {
        val value = model.trim()
        if (value.isBlank()) {
            modelCache.remove(ip)
        } else {
            modelCache[ip] = value
        }
    }

    fun clearCache() {
        tokenCache.clear()
        profileCache.clear()
        modelCache.clear()
    }

    override suspend fun turnOn(ip: String, port: Int): ControlResult =
        callPython(ip, "turn_on")

    override suspend fun turnOff(ip: String, port: Int): ControlResult =
        callPython(ip, "turn_off")

    override suspend fun setBrightness(ip: String, port: Int, level: Int): ControlResult =
        callPython(ip, "set_brightness", JSONObject(mapOf("level" to level)).toString())

    override suspend fun setColorTemp(ip: String, port: Int, temp: Int): ControlResult =
        ControlResult(success = false, error = "Цвет. температура не поддерживается для MiIO")

    override suspend fun setRGB(ip: String, port: Int, r: Int, g: Int, b: Int): ControlResult =
        ControlResult(success = false, error = "RGB не поддерживается для MiIO")

    override suspend fun ping(ip: String, port: Int): Boolean {
        val result = callPython(ip, "status")
        return result.success
    }

    override suspend fun customCommand(ip: String, port: Int, command: String, params: Map<String, Any>): ControlResult {
        val jsonParams = try {
            JSONObject(params).toString()
        } catch (e: Exception) { "{}" }
        return callPython(ip, command, jsonParams)
    }

    /**
     * Состояние устройства.
     *
     * Увлажнитель (MIoT) возвращает объект с power/humidity/temperature/mode;
     * пылесос (legacy) — массив get_prop (state, battery, ...).
     */
    override suspend fun readState(ip: String, port: Int): DeviceState? = withContext(Dispatchers.IO) {
        val json = invokePython(ip, "status") ?: return@withContext null

        val objectResult = json.optJSONObject("result")
        if (objectResult != null) {
            return@withContext parseMiotState(objectResult)
        }

        val result = json.optJSONArray("result") ?: return@withContext null

        val state = result.optString(0, "").lowercase()
        val batteryRaw = result.optString(1, "")
        val battery = batteryRaw.toIntOrNull() ?: result.optInt(1, -1).takeIf { it in 0..100 }

        val power = when {
            state.isBlank() -> null
            state in ACTIVE_STATES -> true
            state in IDLE_STATES -> false
            else -> null
        }

        DeviceState(
            power = power,
            battery = battery,
            extra = mapOf("miio_state" to state)
        )
    }

    private fun parseMiotState(result: JSONObject): DeviceState {
        val power = if (result.has("power") && !result.isNull("power")) {
            result.optBoolean("power")
        } else null

        val extra = linkedMapOf<String, String>()

        result.optString("status", "")
            .takeIf { it.isNotBlank() }
            ?.let { extra["status"] = it }

        result.optString("mode", "")
            .takeIf { it.isNotBlank() }
            ?.let { extra["mode"] = it }

        if (result.has("humidity") && !result.isNull("humidity")) {
            extra["humidity"] = result.optInt("humidity").toString()
        }

        if (result.has("temperature") && !result.isNull("temperature")) {
            extra["temperature"] = formatNumber(result.optDouble("temperature"))
        }

        if (result.has("target_humidity") && !result.isNull("target_humidity")) {
            extra["target_humidity"] = result.optInt("target_humidity").toString()
        }

        if (result.has("water_level") && !result.isNull("water_level")) {
            extra["water_level"] = result.optInt("water_level").toString()
        }

        if (result.has("water_level_max") && !result.isNull("water_level_max")) {
            extra["water_level_max"] = result.optInt("water_level_max").toString()
        }

        if (result.optBoolean("water_tank_detached", false)) {
            extra["water_tank_detached"] = "true"
        }

        if (result.optBoolean("limited", false)) {
            extra["limited"] = "true"
        }

        if (result.has("fault") && result.optInt("fault", 0) != 0) {
            extra["fault"] = result.optString("fault")
        }

        return DeviceState(power = power, extra = extra)
    }

    private fun formatNumber(value: Double): String {
        return if (value == value.toInt().toDouble()) {
            value.toInt().toString()
        } else {
            String.format(java.util.Locale.US, "%.1f", value)
        }
    }

    // ═══════════════════ Внутренняя реализация ═══════════════════

    private fun callPython(ip: String, command: String, paramsJson: String = "{}"): ControlResult {
        if (tokenCache[ip] == null) {
            return ControlResult(
                success = false,
                error = "Токен не найден для $ip. Авторизуй Xiaomi в настройках."
            )
        }

        val json = invokePython(ip, command, paramsJson)
            ?: return ControlResult(success = false, error = "MiIO: устройство не ответило")

        return if (json.optString("status") == "ok") {
            val message = when (val result = json.opt("result")) {
                null -> "OK"
                is String -> result
                is JSONObject, is org.json.JSONArray -> result.toString()
                else -> result.toString()
            }
            ControlResult(success = true, message = "✅ $message")
        } else {
            ControlResult(success = false, error = json.optString("error", "Ошибка MiIO"))
        }
    }

    /** Вызов Python-модуля с разбором JSON-ответа. null — ошибка или отсутствие токена. */
    private fun invokePython(ip: String, command: String, paramsJson: String = "{}"): JSONObject? {
        val token = tokenCache[ip] ?: return null
        return try {
            val python = Python.getInstance()
            val module = python.getModule(MODULE)
            val profile = profileCache[ip] ?: DeviceType.OTHER.name
            val model = modelCache[ip] ?: ""
            val result = module.callAttr(FUNCTION, ip, token, command, paramsJson, profile, model)
            JSONObject(result.toString())
        } catch (e: Exception) {
            println("MiioController: python error — ${e.message}")
            null
        }
    }
}
