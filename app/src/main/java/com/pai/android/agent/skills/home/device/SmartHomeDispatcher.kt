package com.pai.android.agent.skills.home.device

import com.pai.android.data.model.DeviceProtocol
import com.pai.android.data.model.DeviceType
import com.pai.android.data.model.SmartHomeDevice
import com.pai.android.agent.skills.home.security.SecretCipher
import com.pai.android.data.repository.SmartHomeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import org.json.JSONObject
import org.json.JSONArray
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Диспетчер управления умным домом.
 *
 * Два режима:
 * 1. LLM-driven: принимает список DeviceCommand (сгенерированных LLM).
 * 2. Fallback: принимает текстовую команду, парсит через ControlIntentParser.
 *
 * LLM-режим предпочтительнее — он понимает естественный язык,
 * а не только заскриптованные фразы.
 */
@Singleton
class SmartHomeDispatcher @Inject constructor(
    private val repository: SmartHomeRepository,
    private val router: DeviceControllerRouter,
    private val secretCipher: SecretCipher
) {

    companion object {
        /** Пауза между командой и перечитыванием состояния. */
        private const val VERIFY_DELAY_MS = 400L

        /** Действия, после которых имеет смысл проверять состояние. */
        private val WRITE_ACTIONS = setOf(
            "turn_on", "turn_off", "start", "stop",
            "set_brightness", "set_color_temp", "set_rgb",
            "set_mode", "set_fan_speed", "set_humidity", "set_target_humidity",
            "set_temperature", "set_volume", "toggle", "run_scenario", "charge"
        )
    }

    /**
     * Выполнить команды управления от LLM.
     * Предпочтительный метод — LLM сада разобрала запрос в структурированные команды.
     *
     * @param commands список команд от LLM
     * @return человекочитаемый результат
     */
    suspend fun dispatchCommands(commands: List<DeviceCommand>): String {
        if (commands.isEmpty()) {
            return "❌ LLM не сгенерировала команд для выполнения."
        }

        // Команды независимы — выполняем параллельно, порядок ответов сохраняем.
        return coroutineScope {
            val results = commands.map { command ->
                async(Dispatchers.IO) { executeOne(command) }
            }.awaitAll()
            results.joinToString("\n")
        }
    }

    /**
     * Выполнить одну команду с идемпотентностью и верификацией.
     *
     * Логика:
     * 1. Если устройство умеет читать состояние — сначала читаем.
     * 2. Уже в целевом состоянии → ничего не отправляем.
     * 3. Отправили → ждём [VERIFY_DELAY_MS] → читаем снова.
     * 4. Ответ честно говорит, подтвердилось ли изменение.
     */
    private suspend fun executeOne(command: DeviceCommand): String {
        val found = repository.getDeviceByMac(command.deviceId)
            ?: return "❌ Устройство с ID '${command.deviceId}' не найдено в БД."

        // Сканер иногда хранит одно устройство двумя записями (реальный MAC и
        // случайный). Токен/протокол могли остаться на соседней записи.
        val device = resolveMiioTarget(found)

        val viaMqtt = router.hasMqttBinding(device.ip)
        val controller = router.getController(device.protocol, device.ip)
            ?: return "⚠️ ${device.displayName}: протокол ${device.protocol} не поддерживается"

        // Явная MQTT-привязка задаёт контракт устройства: не отсекаем
        // яркость/другие действия по паспорту сканера.
        if (!viaMqtt && !CapabilityRegistry.supportsAction(device, command.action)) {
            return "⚠️ ${device.displayName}: не поддерживает действие ${actionLabel(command.action)}"
        }

        val controlPort = device.port.let { if (it > 0) it else 0 }

        // Для MiIO-устройств — подкладываем токен и профиль (legacy/MIoT)
        if (controller is MiioController) {
            val token = resolveMiioToken(device)
            if (token.isNullOrBlank()) {
                return "❌ ${device.displayName}: не получен token. Введи токен в настройках."
            }
            controller.setToken(device.ip, token)
            controller.setDeviceProfile(device.ip, resolveMiioProfile(device))
            controller.setDeviceModel(device.ip, resolveMiioModel(device))
        }
        if (controller is com.pai.android.agent.skills.home.yandex.YandexController) {
            controller.attach(device)
        }

        val stateful = controller as? StatefulController

        // 1. Идемпотентность: не дёргаем устройство, если оно уже в нужном состоянии
        if (stateful != null && command.action in WRITE_ACTIONS) {
            val before = runCatching { stateful.readState(device.ip, controlPort) }.getOrNull()
            if (before?.matches(command.action, command.params) == true) {
                return "ℹ️ ${device.displayName}: уже ${actionLabel(command.action)} — команда не отправлена"
            }
        }

        // 2. Сама команда
        val result = executeCommand(controller, device.ip, controlPort, command)
        if (!result.success) {
            return "❌ ${device.displayName}: ${result.error ?: "ошибка"}"
        }

        val base = "✅ ${device.displayName}: ${result.message.ifBlank { actionLabel(command.action) }}"
        if (stateful == null || command.action !in WRITE_ACTIONS) return base

        // 3. Верификация: перечитываем состояние
        delay(VERIFY_DELAY_MS)
        val after = runCatching { stateful.readState(device.ip, controlPort) }.getOrNull()
        return when (after?.matches(command.action, command.params)) {
            true -> "$base (подтверждено)"
            false -> "⚠️ ${device.displayName}: команда отправлена, но состояние не изменилось (сейчас: ${after?.describe() ?: "?"})"
            null -> "$base (состояние проверить не удалось)"
        }
    }

    /**
     * Выполнить одну команду контроллера.
     */
    private suspend fun executeCommand(
        controller: DeviceController,
        ip: String,
        port: Int,
        command: DeviceCommand
    ): ControlResult {
        return when (command.action) {
            "turn_on" -> controller.turnOn(ip, port)
            "turn_off" -> controller.turnOff(ip, port)
            "start" -> controller.turnOn(ip, port)
            "stop" -> controller.turnOff(ip, port)
            "set_brightness" -> {
                val level = extractIntParam(command.params, "level", 50)
                controller.setBrightness(ip, port, level)
            }
            "set_color_temp" -> {
                val temp = extractIntParam(command.params, "temp", 3500)
                controller.setColorTemp(ip, port, temp)
            }
            "set_rgb" -> {
                // Поддержка имени цвета или RGB
                val colorName = command.params["color"] as? String
                if (colorName != null) {
                    val rgb = ColorNameMapper.toRgb(colorName)
                    if (rgb != null) {
                        controller.setRGB(ip, port, rgb.first, rgb.second, rgb.third)
                    } else {
                        ControlResult(false, error = "Неизвестный цвет: $colorName")
                    }
                } else {
                    val r = extractIntParam(command.params, "r", 255)
                    val g = extractIntParam(command.params, "g", 255)
                    val b = extractIntParam(command.params, "b", 255)
                    controller.setRGB(ip, port, r, g, b)
                }
            }
            "set_mode" -> {
                val mode = command.params["mode"] as? String ?: "auto"
                val params = mutableMapOf<String, Any>("mode" to mode)
                (command.params["instance"] as? String)?.let { params["instance"] = it }
                controller.customCommand(ip, port, "set_mode", params)
            }
            "set_fan_speed" -> {
                val speed = command.params["speed"] as? String ?: "balanced"
                controller.customCommand(ip, port, "fan_speed", mapOf("speed" to speed))
            }
            "set_humidity", "set_target_humidity" -> {
                val level = extractIntParam(command.params, "level", 50)
                controller.customCommand(ip, port, "set_humidity", mapOf("level" to level))
            }
            "set_temperature" -> {
                val temp = extractIntParam(command.params, "level", 22)
                controller.customCommand(ip, port, "set_temperature", mapOf("level" to temp))
            }
            "set_volume" -> {
                val level = extractIntParam(command.params, "level", 50)
                controller.customCommand(ip, port, "set_volume", mapOf("level" to level))
            }
            "toggle" -> {
                val params = mutableMapOf<String, Any>()
                (command.params["instance"] as? String)?.let { params["instance"] = it }
                (command.params["value"] as? Boolean)?.let { params["value"] = it }
                    ?: runCatching {
                        (command.params["value"] as? String)?.toBooleanStrictOrNull()
                    }.getOrNull()?.let { params["value"] = it }
                controller.customCommand(ip, port, "toggle", params)
            }
            "run_scenario" -> {
                controller.customCommand(ip, port, "run_scenario", emptyMap())
            }
            "get_status" -> {
                // У протоколов с чтением состояния спрашиваем их самих,
                // иначе «status» уходил невалидным запросом (Yeelight/WiZ/WLED).
                val stateful = controller as? StatefulController
                val state = if (stateful != null) {
                    runCatching { stateful.readState(ip, port) }.getOrNull()
                } else null
                if (state != null) {
                    ControlResult(success = true, message = state.describe())
                } else {
                    val online = controller.ping(ip, port)
                    if (online) {
                        controller.customCommand(ip, port, "status", emptyMap())
                    } else {
                        ControlResult(false, error = "Устройство недоступно")
                    }
                }
            }
            "charge" -> {
                controller.customCommand(ip, port, "charge", emptyMap())
            }
            "set_name" -> {
                val newName = command.params["name"] as? String
                if (newName != null && newName.isNotBlank()) {
                    val device = repository.getDeviceByMac(command.deviceId)
                    if (device != null) {
                        repository.renameDevice(device.id, newName)
                        ControlResult(true, message = "Переименовано в «$newName»")
                    } else {
                        ControlResult(false, error = "Устройство не найдено")
                    }
                } else {
                    ControlResult(false, error = "Не указано новое имя")
                }
            }
            else -> ControlResult(false, error = "Неизвестное действие: ${command.action}")
        }
    }

    /**
     * Разобрать JSON-строку со списком команд от LLM в DeviceCommand[].
     * Поддерживает как массив JSON, так и одиночный объект.
     */
    fun parseCommandsFromJson(json: String): List<DeviceCommand> {
        val trimmed = json.trim()
        return try {
            if (trimmed.startsWith("[")) {
                // Массив команд
                val arr = JSONArray(trimmed)
                (0 until arr.length()).map { i ->
                    parseSingleCommand(arr.getJSONObject(i))
                }
            } else if (trimmed.startsWith("{")) {
                // Одиночная команда
                listOf(parseSingleCommand(JSONObject(trimmed)))
            } else {
                // Попытка найти JSON внутри текста
                val jsonStart = trimmed.indexOf('[')
                val jsonEnd = trimmed.lastIndexOf(']')
                if (jsonStart >= 0 && jsonEnd > jsonStart) {
                    parseCommandsFromJson(trimmed.substring(jsonStart, jsonEnd + 1))
                } else {
                    val objStart = trimmed.indexOf('{')
                    val objEnd = trimmed.lastIndexOf('}')
                    if (objStart >= 0 && objEnd > objStart) {
                        parseCommandsFromJson(trimmed.substring(objStart, objEnd + 1))
                    } else {
                        println("SmartHomeDispatcher: не удалось найти JSON в ответе LLM: $trimmed")
                        emptyList()
                    }
                }
            }
        } catch (e: Exception) {
            println("SmartHomeDispatcher: parseCommandsFromJson error: ${e.message}")
            println("SmartHomeDispatcher: raw json: $json")
            emptyList()
        }
    }

    // ========== Fallback: старый dispatch через ControlIntentParser ==========

    /**
     * Выполнить команду управления по тексту (fallback-режим).
     *
     * @param query текст запроса пользователя
     * @param networkId ID сети
     * @return человекочитаемый результат
     */
    suspend fun dispatch(query: String, networkId: String): String {
        val intent = ControlIntentParser.parse(query) ?: return controlParseError()
        val devices = repository.resolveIntent(networkId, intent.targetType, intent.targetName)
        val targets = filterByRoom(intent, devices)
        if (!intent.targetRoom.isNullOrBlank() && targets.isEmpty()) {
            return roomNotFound(intent)
        }
        return dispatchIntent(intent, targets)
    }

    /**
     * То же, но по готовому списку устройств: так HomeSkill может объединить
     * локальную сеть и Yandex Smart Home в один запрос.
     */
    suspend fun dispatch(query: String, devices: List<SmartHomeDevice>): String {
        val intent = ControlIntentParser.parse(query) ?: return controlParseError()
        val candidates = intent.targetType?.let { type ->
            devices.filter { it.deviceType == type }
        } ?: devices
        val named = if (intent.targetName.isNullOrBlank()) {
            candidates
        } else {
            candidates.filter {
                it.displayName.contains(intent.targetName, ignoreCase = true) ||
                    it.hostname.contains(intent.targetName, ignoreCase = true)
            }
        }
        val targets = filterByRoom(intent, named)
        if (!intent.targetRoom.isNullOrBlank() && targets.isEmpty()) {
            return roomNotFound(intent)
        }
        return dispatchIntent(intent, targets)
    }

    /**
     * «Включи свет в коридоре» не должно включать весь дом. Если комната
     * указана, оставляем только устройства с совпадающей комнатой.
     */
    private fun filterByRoom(
        intent: ControlIntent,
        devices: List<SmartHomeDevice>
    ): List<SmartHomeDevice> {
        val requested = RoomNameNormalizer.normalize(intent.targetRoom)
        if (requested.isBlank()) return devices
        return devices.filter { device ->
            val group = RoomNameNormalizer.normalize(repository.deviceGroup(device))
            if (group.isNotBlank()) {
                group == requested
            } else {
                // Если комната не назначена, допускаем имя вроде
                // «Лампа в коридоре» или «Лампа коридор».
                val name = RoomNameNormalizer.normalize(
                    "${device.displayName} ${device.hostname}"
                )
                name.contains(requested)
            }
        }
    }

    private fun roomNotFound(intent: ControlIntent): String {
        val room = intent.targetRoom.orEmpty()
        val typeMsg = when (intent.targetType) {
            "LIGHT" -> "света"
            "VACUUM" -> "пылесоса"
            "HUMIDIFIER" -> "увлажнителя"
            else -> "устройств"
        }
        return "❌ В комнате «$room» не найдено $typeMsg."
    }

    private fun controlParseError(): String =
        "❌ Не могу понять, что нужно сделать. Попробуй:\n" +
            "• «включи свет»\n" +
            "• «выключи лампу 2»\n" +
            "• «поставь яркость 50%»\n" +
            "• «включи пылесос»\n" +
            "• «turn on vacuum»\n" +
            "• «set brightness to 75%»"

    private suspend fun dispatchIntent(
        intent: ControlIntent,
        devices: List<SmartHomeDevice>
    ): String {
        if (devices.isEmpty()) {
            val typeMsg = intent.targetType?.let { " типа $it" } ?: ""
            val nameMsg = intent.targetName?.let { " с именем '$it'" } ?: ""
            return "❌ Не найдено устройств$typeMsg$nameMsg."
        }

        val manageable = devices.filter { it.protocol != "UNKNOWN" }
        if (manageable.isEmpty()) {
            return "⚠️ Найденные устройства не поддерживают управление (нет протокола)."
        }
        val actionable = manageable.filter {
            router.hasMqttBinding(it.ip) || CapabilityRegistry.supportsAction(it, intent.action)
        }
        if (actionable.isEmpty()) {
            return "⚠️ Ни одно устройство не поддерживает действие ${actionLabel(intent.action)}."
        }

        val results = mutableListOf<String>()
        for (found in actionable) {
            val device = resolveMiioTarget(found)
            val controller = router.getController(device.protocol, device.ip)
            if (controller == null) {
                results.add("⚠️ ${device.displayName}: протокол ${device.protocol} не поддерживается")
                continue
            }

            val controlPort = device.port.let { if (it > 0) it else 0 }

            if (controller is MiioController) {
                val token = resolveMiioToken(device)
                if (token.isNullOrBlank()) {
                    results.add("❌ ${device.displayName}: не получен token. Введи токен в настройках.")
                    continue
                }
                controller.setToken(device.ip, token)
                controller.setDeviceProfile(device.ip, resolveMiioProfile(device))
                controller.setDeviceModel(device.ip, resolveMiioModel(device))
            }
            if (controller is com.pai.android.agent.skills.home.yandex.YandexController) {
                controller.attach(device)
            }

            val result = when (intent.action) {
                "turn_on" -> controller.turnOn(device.ip, controlPort)
                "turn_off" -> controller.turnOff(device.ip, controlPort)
                "start" -> controller.turnOn(device.ip, controlPort)
                "stop" -> controller.turnOff(device.ip, controlPort)
                "set_brightness" -> {
                    val level = (intent.params["level"] as? Int) ?: 50
                    controller.setBrightness(device.ip, controlPort, level)
                }
                "set_color_temp" -> {
                    val temp = (intent.params["temp"] as? Int) ?: 50
                    controller.setColorTemp(device.ip, controlPort, temp)
                }
                "set_rgb" -> {
                    val r = (intent.params["r"] as? Int) ?: 255
                    val g = (intent.params["g"] as? Int) ?: 255
                    val b = (intent.params["b"] as? Int) ?: 255
                    controller.setRGB(device.ip, controlPort, r, g, b)
                }
                "set_mode" -> {
                    val mode = intent.params["mode"] as? String ?: "auto"
                    controller.customCommand(device.ip, controlPort, "set_mode", mapOf("mode" to mode))
                }
                "set_fan_speed" -> {
                    val speed = intent.params["speed"] as? String ?: "medium"
                    controller.customCommand(device.ip, controlPort, "fan_speed", mapOf("speed" to speed))
                }
                "set_humidity", "set_target_humidity" -> {
                    val level = (intent.params["level"] as? Int) ?: 50
                    controller.customCommand(device.ip, controlPort, "set_humidity", mapOf("level" to level))
                }
                "set_temperature" -> {
                    val temp = (intent.params["level"] as? Int) ?: 22
                    controller.customCommand(device.ip, controlPort, "set_temperature", mapOf("level" to temp))
                }
                "set_volume" -> {
                    val level = (intent.params["level"] as? Int) ?: 50
                    controller.customCommand(device.ip, controlPort, "set_volume", mapOf("level" to level))
                }
                "toggle" -> {
                    controller.customCommand(
                        device.ip,
                        controlPort,
                        "toggle",
                        intent.params.filterKeys { it == "instance" || it == "value" }
                    )
                }
                "run_scenario" -> {
                    controller.customCommand(device.ip, controlPort, "run_scenario", emptyMap())
                }
                "charge" -> {
                    controller.customCommand(device.ip, controlPort, "charge", emptyMap())
                }
                "get_status" -> {
                    val stateful = controller as? StatefulController
                    val state = if (stateful != null) {
                        runCatching { stateful.readState(device.ip, controlPort) }.getOrNull()
                    } else null
                    if (state != null) {
                        ControlResult(success = true, message = state.describe())
                    } else {
                        val online = controller.ping(device.ip, controlPort)
                        if (online) {
                            controller.customCommand(device.ip, controlPort, "status", emptyMap())
                        } else {
                            ControlResult(false, error = "Устройство недоступно")
                        }
                    }
                }
                else -> ControlResult(false, error = "Неизвестное действие: ${intent.action}")
            }

            if (result.success) {
                results.add("✅ ${device.displayName}: ${actionLabel(intent.action)}")
            } else {
                results.add("❌ ${device.displayName}: ${result.error ?: "ошибка"}")
            }
        }

        return results.joinToString("\n")
    }

    // ========== Утилиты ==========

    private fun parseSingleCommand(obj: JSONObject): DeviceCommand {
        val deviceId = obj.getString("deviceId")
        val action = obj.getString("action")
        val params = mutableMapOf<String, Any>()

        if (obj.has("params")) {
            val p = obj.getJSONObject("params")
            for (key in p.keys()) {
                val value = p.get(key)
                params[key] = when (value) {
                    is Int -> value
                    is Long -> value.toInt()
                    is Double -> value.toInt()
                    is Boolean -> value
                    is String -> value
                    else -> value.toString()
                }
            }
        }

        return DeviceCommand(deviceId = deviceId, action = action, params = params)
    }

    private fun extractIntParam(params: Map<String, Any>, key: String, default: Int): Int {
        val raw = params[key] ?: return default
        return when (raw) {
            is Number -> raw.toInt()
            is String -> raw.toIntOrNull() ?: default
            else -> default
        }
    }

    /**
     * Если запись-дубликат «спрятала» MiIO-протокол или токен, берём их
     * у соседней записи того же устройства. Это лечит старые БД, где токен
     * вводили до того, как сохранение научилось обновлять все дубликаты.
     */
    private suspend fun resolveMiioTarget(device: SmartHomeDevice): SmartHomeDevice {
        val protocol = device.protocol.uppercase()
        if (protocol == DeviceProtocol.MIIO.name || protocol == DeviceProtocol.ROBOROCK.name) {
            return device
        }

        val model = try {
            JSONObject(device.metadata).optString("model", "")
        } catch (e: Exception) { "" }
        val looksLikeMiioModel = listOf("humidifier", "vacuum", "roborock", "dreame", "zhimi")
            .any { model.contains(it, ignoreCase = true) }
        val isMiioType = device.deviceType == DeviceType.HUMIDIFIER.name ||
            device.deviceType == DeviceType.VACUUM.name ||
            looksLikeMiioModel

        // Уже известный чужой протокол не перебиваем.
        if (!isMiioType && router.getController(device.protocol) != null) {
            return device
        }

        val siblings = repository.getDevicesSharingIdentity(device)
        val miioSibling = siblings.firstOrNull {
            it.protocol.equals(DeviceProtocol.MIIO.name, ignoreCase = true) ||
                it.protocol.equals(DeviceProtocol.ROBOROCK.name, ignoreCase = true)
        }

        if (miioSibling != null) {
            val token = parseMiioToken(miioSibling.deviceConfig)
            // Заимствуем протокол, если это MiIO-тип или у соседа есть токен.
            if (isMiioType || !token.isNullOrBlank()) {
                val config = try {
                    JSONObject(device.deviceConfig)
                } catch (e: Exception) { JSONObject() }
                if (!token.isNullOrBlank()) config.put("miio_token", token)
                return device.copy(
                    protocol = miioSibling.protocol,
                    deviceConfig = config.toString()
                )
            }
        }

        // Пылесос/увлажнитель без токена всё равно пробуем через MiIO,
        // чтобы честно сказать «введи токен», а не «протокол не поддерживается».
        if (isMiioType && protocol == DeviceProtocol.UNKNOWN.name) {
            return device.copy(protocol = DeviceProtocol.MIIO.name)
        }
        return device
    }

    private suspend fun resolveMiioToken(device: SmartHomeDevice): String? {
        parseMiioToken(device.deviceConfig)?.takeIf { it.isNotBlank() }?.let { return it }
        return repository.getDevicesSharingIdentity(device)
            .asSequence()
            .mapNotNull { parseMiioToken(it.deviceConfig) }
            .firstOrNull { it.isNotBlank() }
    }

    /** Модель из метаданных сканирования; пусто — Python спросит miIO.info. */
    private fun resolveMiioModel(device: SmartHomeDevice): String {
        return try {
            val meta = JSONObject(device.metadata)
            meta.optString("model", "")
                .ifBlank { meta.optString("udpModel", "") }
        } catch (e: Exception) { "" }
    }

    /** Профиль для Python-модуля: увлажнитель → MIoT, пылесос → legacy. */
    private fun resolveMiioProfile(device: SmartHomeDevice): String {
        if (device.protocol.equals(DeviceProtocol.ROBOROCK.name, ignoreCase = true) ||
            device.deviceType == DeviceType.VACUUM.name
        ) {
            return "VACUUM"
        }
        if (device.deviceType == DeviceType.HUMIDIFIER.name) {
            return "HUMIDIFIER"
        }

        val model = try {
            JSONObject(device.metadata).optString("model", "")
        } catch (e: Exception) { "" }
        val haystack = "$model ${device.hostname} ${device.displayName}".lowercase()
        return when {
            haystack.contains("humidifier") -> "HUMIDIFIER"
            haystack.contains("vacuum") ||
                haystack.contains("roborock") ||
                haystack.contains("dreame") -> "VACUUM"
            else -> device.deviceType
        }
    }

    private fun parseMiioToken(deviceConfig: String): String? {
        return try {
            val json = JSONObject(deviceConfig)
            json.optString("miio_token", null)
                ?.takeIf { it.isNotBlank() }
                ?.let { secretCipher.decrypt(it) }
        } catch (e: Exception) {
            null
        }
    }

    private fun actionLabel(action: String): String = when (action) {
        "turn_on", "start" -> "включен(а)"
        "turn_off", "stop" -> "выключен(а)"
        "set_brightness" -> "яркость изменена"
        "set_color_temp" -> "температура изменена"
        "set_rgb" -> "цвет изменён"
        "set_mode" -> "режим изменён"
        "set_fan_speed" -> "скорость изменена"
        "get_status" -> "статус получен"
        "charge" -> "отправлен(а) на зарядку"
        "set_name" -> "переименовано"
        else -> action
    }
}
