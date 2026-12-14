package com.pai.android.agent.skills

import android.content.Context
import android.net.wifi.WifiManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.pai.android.agent.Intent as AgentIntent
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.agent.ResponseType
import com.pai.android.data.repository.MemoryRepository
import com.pai.android.data.repository.SmartHomeRepository
import com.pai.android.data.model.SmartHomeNetwork
import com.pai.android.data.model.SmartHomeDevice
import com.pai.android.data.model.DeviceType
import com.pai.android.data.model.DeviceProtocol
import com.pai.android.agent.skills.home.detector.DeviceTypeDetector
import com.pai.android.agent.skills.home.detector.DeviceNameGenerator
import com.pai.android.agent.skills.home.device.SmartHomeDispatcher
import com.pai.android.agent.skills.home.device.BlindDispatcher
import com.pai.android.agent.skills.home.device.CapabilityRegistry
import com.pai.android.agent.skills.home.device.ControlIntentParser
import com.pai.android.agent.skills.home.device.DeviceCommand
import com.pai.android.agent.skills.home.device.RoomNameNormalizer
import com.pai.android.data.repository.AiRepository
import com.pai.android.data.model.Message
import com.pai.android.agent.skills.home.TcpScanner
import com.pai.android.agent.skills.home.HttpProber
import com.pai.android.agent.skills.home.MulticastDiscovery
import com.pai.android.agent.skills.home.NsdDiscovery
import com.pai.android.agent.skills.home.UdpProber
import com.pai.android.agent.skills.home.FingerprintDb
import com.pai.android.agent.skills.home.ha.HomeAssistantClient
import com.pai.android.agent.skills.home.HomeApprovalSettings
import com.pai.android.agent.skills.home.HomeRequestResolver
import com.pai.android.agent.skills.home.identity.IdentityHit
import com.pai.android.agent.skills.home.identity.IdentityRegistry
import com.pai.android.agent.skills.home.net.LanNetwork
import com.pai.android.agent.skills.home.net.LocalNetworkTransport
import com.pai.android.agent.skills.home.router.RouterScanner
import com.pai.android.agent.skills.home.router.RouterScannerPython
import com.pai.android.agent.skills.home.yandex.YandexSyncManager
import com.pai.android.agent.skills.home.yandex.YandexDeviceMapper
import com.pai.android.agent.skills.home.security.SecretCipher
import dagger.hilt.android.qualifiers.ApplicationContext
import okhttp3.OkHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.FileReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HomeSkill @Inject constructor(
    @ApplicationContext private val context: Context,
    private val memoryRepository: MemoryRepository,
    private val smartHomeRepository: SmartHomeRepository,
    private val smartHomeDispatcher: SmartHomeDispatcher,
    private val blindDispatcher: BlindDispatcher,
    private val identityRegistry: IdentityRegistry,
    private val lanNetwork: LanNetwork,
    private val transport: LocalNetworkTransport,
    private val nsdDiscovery: NsdDiscovery,
    private val aiRepository: AiRepository,
    private val okHttpClient: OkHttpClient,
    private val secretCipher: SecretCipher,
    private val homeRequestResolver: HomeRequestResolver,
    private val homeAssistantClient: HomeAssistantClient,
    private var routerScanner: RouterScanner? = null,
    private val routerScannerPython: RouterScannerPython? = null
) : Skill {

    init {
        HomeApprovalSettings.load(context)
        loadEnabled(context)
    }

    fun updateRouterScanner(scanner: RouterScanner) {
        this.routerScanner = scanner
    }

    fun isCommandConfirmationRequired(): Boolean = HomeApprovalSettings.requireConfirmation

    fun setCommandConfirmation(enabled: Boolean) {
        HomeApprovalSettings.set(context, enabled)
    }

    override val name: String = "home"
    override val description: String =
        "Умный дом: сканирование Wi-Fi сети, идентификация устройств и управление"

    override fun getToolSchema(): String = """
{
  "type": "object",
  "properties": {
    "command": {
      "type": "string",
      "enum": ["home_scan", "home_status", "home_control", "home_rename_device", "home_forget_device", "home_set_group", "home_clear_group", "home_ha_status", "home_ha_control", "home_ha_test"],
      "description": "home_scan — discover devices on the local Wi-Fi/LAN. home_status — show saved devices and groups. home_control — operate or query a device (on/off, brightness, color, mode, charge, status, room/group-aware commands). home_rename_device — rename a saved device. home_forget_device — remove a device from saved memory (destructive, always confirmed). home_set_group — assign devices to a room/group. home_clear_group — remove a device from its group. home_ha_status/home_ha_test — inspect the configured Home Assistant gateway. home_ha_control — control a Home Assistant entity by meaning."
    },
    "query": {
      "type": "string",
      "description": "Original user request in any language. home_control and home_ha_control interpret it semantically; do not translate it into a fixed phrase."
    },
    "device_name": {
      "type": "string",
      "description": "Device display name, hostname, IP or MAC. May contain several comma-separated names for group operations."
    },
    "device_id": {
      "type": "string",
      "description": "Stable device id (MAC or protocol identity), if known."
    },
    "new_name": {
      "type": "string",
      "description": "New display name for home_rename_device."
    },
    "group": {
      "type": "string",
      "description": "Room/group name for home_set_group, e.g. Кухня, Living Room."
    },
    "deep": {
      "type": "boolean",
      "description": "Only for home_scan: scan an extended port set. The normal scan is fast and usually sufficient; use deep only when the user explicitly asks for a thorough/deep scan."
    }
  },
  "required": ["command"]
}
""".trimIndent()

    companion object {
        @Volatile var enabled: Boolean = true
        private const val PREF_SKILL_ENABLED = "skill_enabled"

        fun loadEnabled(context: Context) {
            enabled = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(PREF_SKILL_ENABLED, true)
        }

        fun setEnabled(context: Context, value: Boolean) {
            enabled = value
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_SKILL_ENABLED, value)
                .apply()
        }

        private val HOME_COMMANDS = setOf(
            "home_scan", "home_status", "home_control",
            "home_rename_device", "home_forget_device",
            "home_set_group", "home_clear_group",
            "home_ha_status", "home_ha_control", "home_ha_test"
        )
        private const val PREFS_NAME = "home_skill"
        private const val PREF_ROUTER_CONFIG = "router_config"
        private const val PREF_ROUTER_CONFIG_PREFIX = "router_config_"
        private const val PREF_HA_CONFIG = "home_assistant_config"

        /** Сколько ждать ответов на broadcast-опрос WiZ/Yeelight. */
        private const val BROADCAST_SCAN_MS = 1200

        /** Таймаут mDNS/SSDP. */
        private const val MDNS_TIMEOUT_MS = 1500L

        /** Бюджет на адресную идентификацию (Shelly/Tasmota/Yeelight по TCP). */
        private const val IDENTITY_BUDGET_MS = 9000L

        /** Бюджет на быструю идентификацию перед командой. */
        private const val QUICK_IDENTITY_BUDGET_MS = 5000L

        /** Параметры ping-sweep: 254 процесса ping одновременно — это перебор. */
        private const val PING_THREADS = 48
        private const val PING_BUDGET_MS = 6000L

        /** Параметры NetBIOS-опроса MAC. */
        private const val NETBIOS_THREADS = 24
        private const val NETBIOS_TIMEOUT_MS = 600
        private const val NETBIOS_BUDGET_MS = 4000L
    }

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /** Ключ профиля роутера для текущей/указанной сети. */
    private fun routerConfigKey(ssid: String?): String {
        val key = ssid?.takeIf { it.isNotBlank() } ?: currentNetworkKey()
        if (key == null) return PREF_ROUTER_CONFIG
        val safe = key.take(24).replace(Regex("[^A-Za-z0-9._-]"), "_")
        return "$PREF_ROUTER_CONFIG_PREFIX${key.hashCode().toUInt().toString(16)}_$safe"
    }

    /**
     * Конфигурация роутера для сети. При первом чтении после обновления
     * допускает старый глобальный ключ как миграцию.
     */
    fun getRouterConfig(ssid: String? = null): RouterConfigData? {
        val key = routerConfigKey(ssid)
        var raw = prefs.getString(key, null)
        if (raw == null && key != PREF_ROUTER_CONFIG) {
            // Одноразовая миграция старого глобального профиля в профиль
            // текущей сети. После первого сохранения legacy-ключ удаляется.
            val legacy = prefs.getString(PREF_ROUTER_CONFIG, null)
            if (legacy != null) {
                prefs.edit().putString(key, legacy).remove(PREF_ROUTER_CONFIG).apply()
                raw = legacy
            }
        }
        if (raw == null) return null
        return try {
            val obj = org.json.JSONObject(raw)
            RouterConfigData(
                enabled = obj.optBoolean("enabled", false),
                ip = obj.optString("ip", "192.168.0.1"),
                port = obj.optInt("port", 80),
                username = obj.optString("username", ""),
                password = secretCipher.decrypt(obj.optString("password", "")),
                community = obj.optString("community", "public"),
                protocol = obj.optString("protocol", "HTTP"),
                vendor = obj.optString("vendor", "AUTO")
            )
        } catch (e: Exception) {
            println("HomeSkill: getRouterConfig error: ${e.message}")
            null
        }
    }

    fun saveRouterConfig(config: RouterConfigData, ssid: String? = null) {
        try {
            val json = org.json.JSONObject().apply {
                put("enabled", config.enabled)
                put("ip", config.ip)
                put("port", config.port)
                put("username", config.username)
                put("password", secretCipher.encrypt(config.password).orEmpty())
                put("community", config.community)
                put("protocol", config.protocol)
                put("vendor", config.vendor)
            }.toString()
            val key = routerConfigKey(ssid)
            val editor = prefs.edit().putString(key, json)
            if (key != PREF_ROUTER_CONFIG) editor.remove(PREF_ROUTER_CONFIG)
            editor.apply()
            println("HomeSkill: router config saved for ssid=${ssid ?: currentNetworkKey()}")
        } catch (e: Exception) {
            println("HomeSkill: saveRouterConfig error: ${e.message}")
        }
    }

    fun clearRouterConfig(ssid: String? = null) {
        prefs.edit().remove(routerConfigKey(ssid)).apply()
    }

    fun isRouterEnabled(ssid: String? = null): Boolean {
        return getRouterConfig(ssid)?.enabled ?: false
    }

    fun getHomeAssistantConfig(): HomeAssistantClient.Config? {
        val raw = prefs.getString(PREF_HA_CONFIG, null) ?: return null
        return runCatching {
            val obj = org.json.JSONObject(raw)
            val url = obj.optString("url").trim()
            val token = secretCipher.decrypt(obj.optString("token"))
            if (url.isBlank()) null else HomeAssistantClient.Config(url, token)
        }.getOrNull()
    }

    fun saveHomeAssistantConfig(url: String, token: String) {
        val obj = org.json.JSONObject().apply {
            put("url", url.trim())
            put("token", secretCipher.encrypt(token).orEmpty())
        }
        prefs.edit().putString(PREF_HA_CONFIG, obj.toString()).apply()
    }

    fun clearHomeAssistantConfig() {
        prefs.edit().remove(PREF_HA_CONFIG).apply()
    }

    suspend fun testHomeAssistant(url: String, token: String): String {
        val stored = getHomeAssistantConfig()
        val effectiveUrl = url.ifBlank { stored?.url.orEmpty() }
        val effectiveToken = token.ifBlank { stored?.token.orEmpty() }
        if (effectiveUrl.isBlank()) return "URL Home Assistant не задан"
        return homeAssistantClient.test(
            HomeAssistantClient.Config(effectiveUrl, effectiveToken)
        ).message
    }

    override fun canHandle(intent: AgentIntent, query: String, params: Map<String, Any>): Boolean {
        if (!enabled) return false
        // Навык выбирается планировщиком по описанию инструмента, а не
        // сопоставлением слов запроса. Здесь остаются только явные вызовы.
        if (intent != AgentIntent.TOOL_OPERATION) return false
        val command = params["command"]?.toString().orEmpty()
        return command == name || command in HOME_COMMANDS
    }

    override suspend fun execute(params: Map<String, Any>): SkillResult = withContext(Dispatchers.IO) {
        if (!enabled) {
            return@withContext SkillResult.Error("Навык «Дом» выключен. Включите его в магазине навыков.")
        }
        try {
            val command = params["command"] as? String ?: ""
            val query = params["query"] as? String ?: params["q"] as? String ?: ""
            val deep = when (val value = params["deep"]) {
                is Boolean -> value
                is String -> value.equals("true", ignoreCase = true)
                else -> false
            }
            val deviceName = params["device_name"] as? String ?: params["name"] as? String ?: ""
            val deviceIp = params["device_ip"] as? String ?: params["ip"] as? String ?: ""
            val localOnly = when (val value = params["local_only"]) {
                is Boolean -> value
                is String -> value.equals("true", ignoreCase = true)
                else -> false
            }

            // Планировщик передаёт типизированную команду. Текст запроса
            // нужен только как содержимое для семантического control-парсера.
            println("HomeSkill: execute command='$command' query='$query' deep=$deep localOnly=$localOnly")
            return@withContext when (command) {
                "home_scan" -> doScan(deep)
                "home_status" -> getStatus()
                "home_control" -> {
                    val controlQuery = query.ifBlank { deviceName.ifBlank { deviceIp } }
                    if (controlQuery.isBlank()) {
                        SkillResult.Error("home_control: не указано устройство или запрос.")
                    } else {
                        doControl(controlQuery, localOnly)
                    }
                }
                "home_rename_device" -> renameDeviceCommand(params)
                "home_forget_device" -> forgetDeviceCommand(params)
                "home_set_group" -> setGroupCommand(params, clear = false)
                "home_clear_group" -> setGroupCommand(params, clear = true)
                "home_ha_test" -> {
                    val result = homeAssistantClient.test(
                        getHomeAssistantConfig() ?: HomeAssistantClient.Config(
                            param(params, "url"),
                            param(params, "token")
                        )
                    )
                    SkillResult.Success(result.message)
                }
                "home_ha_status" -> homeAssistantStatus()
                "home_ha_control" -> homeAssistantControl(query)
                // Совместимость со старыми вызовами: они уже несут действие,
                // поэтому переводим его в control-запрос без разбора фраз.
                "get_status", "turn_on", "turn_off", "charge",
                "set_brightness", "set_rgb" -> doControl(
                    when (command) {
                        "get_status" -> "статус ${deviceName.ifBlank { deviceIp }}"
                        "turn_on" -> "включи ${deviceName.ifBlank { deviceIp }}"
                        "turn_off" -> "выключи ${deviceName.ifBlank { deviceIp }}"
                        "charge" -> "отправь на базу ${deviceName.ifBlank { deviceIp }}"
                        "set_brightness" -> "яркость ${params["level"] ?: 50} ${deviceName.ifBlank { deviceIp }}"
                        else -> "цвет ${params["color"] ?: params["r"] ?: ""} ${deviceName.ifBlank { deviceIp }}"
                    },
                    localOnly
                )
                else -> {
                    if (query.isBlank()) {
                        SkillResult.Error(
                            "HomeSkill: не указана команда. Используйте home_scan, home_status или home_control."
                        )
                    } else {
                        when (homeRequestResolver.resolve(query)) {
                            HomeRequestResolver.Command.SCAN -> doScan(deep)
                            HomeRequestResolver.Command.STATUS -> getStatus()
                            HomeRequestResolver.Command.CONTROL -> doControl(query, localOnly)
                            null -> SkillResult.Error(
                                "Не удалось определить действие Home Network. Уточните: " +
                                    "сканировать сеть, показать сохранённые устройства или управлять устройством."
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            SkillResult.Error(message = "HomeSkill error: ${e.message ?: "Unknown"}")
        }
    }

    // ════════════════ Память устройств: имя, группа, удаление ════════════════

    private fun param(params: Map<String, Any>, vararg keys: String): String {
        for (key in keys) {
            val value = params[key]?.toString()?.trim()
            if (!value.isNullOrBlank()) return value
        }
        return ""
    }

    private suspend fun currentNetworkDevices(): Pair<SmartHomeNetwork, List<SmartHomeDevice>>? {
        val key = currentNetworkKey() ?: return null
        val network = smartHomeRepository.getNetworkBySsid(key) ?: return null
        return network to smartHomeRepository.getDevices(network.id)
    }

    private fun resolveTargets(
        devices: List<SmartHomeDevice>,
        params: Map<String, Any>
    ): List<SmartHomeDevice> {
        val id = param(params, "device_id", "id")
        if (id.isNotBlank()) {
            return devices.filter { it.id == id || it.mac.equals(id, ignoreCase = true) }
        }
        val rawNames = param(params, "device_names", "device_name", "name")
        if (rawNames.isBlank()) return emptyList()
        if (rawNames.equals("all", true) || rawNames.equals("все", true) || rawNames == "*") {
            return devices
        }
        val names = rawNames.split(",", ";").map { it.trim() }.filter { it.isNotBlank() }
        return devices.filter { device ->
            names.any { name ->
                device.displayName.equals(name, ignoreCase = true) ||
                    device.displayName.contains(name, ignoreCase = true) ||
                    device.hostname.equals(name, ignoreCase = true) ||
                    device.ip == name ||
                    device.mac.equals(name, ignoreCase = true)
            }
        }
    }

    /**
     * Если планировщик не передал точное имя, модель выбирает устройства
     * по смыслу из уже сохранённого списка. Это работает для «все лампы»,
     * «устройства на кухне» и формулировок на любом языке.
     */
    private suspend fun resolveTargetsSemantically(
        params: Map<String, Any>,
        devices: List<SmartHomeDevice>
    ): List<SmartHomeDevice> {
        val query = param(params, "query", "request", "device_name", "name")
        if (query.isBlank() || devices.isEmpty()) return emptyList()
        val lines = devices.take(100).joinToString("\n") { device ->
            val group = smartHomeRepository.deviceGroup(device).orEmpty()
            "- ${device.mac} | ${device.displayName.ifBlank { device.hostname.ifBlank { device.ip } }} | " +
                "type=${device.deviceType} | group=${group.ifBlank { "-" }} | ip=${device.ip}"
        }
        val prompt = """
            Select the saved home devices that match the user's request.
            The user may write in any language. "all lamps" means every device of type LIGHT.
            Return ONLY JSON: {"ids":["MAC","MAC"]}
            If nothing matches, return {"ids":[]}.

            Devices:
            $lines

            Request: "$query"
        """.trimIndent()
        val text = runCatching {
            aiRepository.sendMessage(
                messages = listOf(Message.createUserMessage("home_device_targets", prompt)),
                systemPrompt = "Return only valid JSON.",
                memoryContext = ""
            )
        }.getOrNull()?.getOrNull()?.text ?: return emptyList()
        val ids = runCatching {
            val start = text.indexOf('{')
            val end = text.lastIndexOf('}')
            if (start < 0 || end <= start) emptyList() else {
                val array = org.json.JSONObject(text.substring(start, end + 1)).optJSONArray("ids")
                if (array == null) emptyList() else (0 until array.length()).map { array.optString(it) }
            }
        }.getOrDefault(emptyList())
        val wanted = ids.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        return devices.filter { it.mac in wanted }
    }

    private suspend fun renameDeviceCommand(params: Map<String, Any>): SkillResult {
        val newName = param(params, "new_name", "value", "to").ifBlank { "" }
        if (newName.isBlank()) return SkillResult.Error("Укажите новое имя: new_name.")
        val pair = currentNetworkDevices()
            ?: return SkillResult.Error("Сначала просканируйте домашнюю сеть.")
        val targets = (resolveTargets(pair.second, params)
            .ifEmpty { resolveTargetsSemantically(params, pair.second) })
            .distinctBy { it.id }
        if (targets.isEmpty()) {
            return SkillResult.Error("Устройство не найдено. Доступные: ${deviceNames(pair.second)}")
        }
        if (targets.size > 1) {
            return SkillResult.Error(
                "Найдено несколько устройств: ${targets.joinToString { it.displayName.ifBlank { it.ip } }}. " +
                    "Укажите точное имя или device_id."
            )
        }
        val device = targets.first()
        smartHomeRepository.renameDevice(device.id, newName)
        return SkillResult.Success("✅ ${device.displayName.ifBlank { device.ip }} → «$newName»")
    }

    private suspend fun forgetDeviceCommand(params: Map<String, Any>): SkillResult {
        val pair = currentNetworkDevices()
            ?: return SkillResult.Error("Нет сохранённой домашней сети.")
        val targets = (resolveTargets(pair.second, params)
            .ifEmpty { resolveTargetsSemantically(params, pair.second) })
            .distinctBy { it.id }
        if (targets.isEmpty()) {
            return SkillResult.Error("Устройство не найдено. Доступные: ${deviceNames(pair.second)}")
        }
        val names = targets.joinToString { it.displayName.ifBlank { it.ip } }
        targets.forEach { smartHomeRepository.deleteDevice(it.id) }
        return SkillResult.Success("🗑 Удалено из памяти: $names")
    }

    private suspend fun setGroupCommand(params: Map<String, Any>, clear: Boolean): SkillResult {
        val pair = currentNetworkDevices()
            ?: return SkillResult.Error("Сначала просканируйте домашнюю сеть.")
        val targets = (resolveTargets(pair.second, params)
            .ifEmpty { resolveTargetsSemantically(params, pair.second) })
            .distinctBy { it.id }
        if (targets.isEmpty()) {
            return SkillResult.Error("Устройство не найдено. Доступные: ${deviceNames(pair.second)}")
        }
        val group = if (clear) "" else param(params, "group", "room", "value")
        if (!clear && group.isBlank()) {
            return SkillResult.Error("Укажите группу/комнату: group.")
        }
        targets.forEach { smartHomeRepository.setDeviceGroup(it.id, group) }
        val names = targets.joinToString { it.displayName.ifBlank { it.ip } }
        return if (clear) {
            SkillResult.Success("✅ Убрано из группы: $names")
        } else {
            SkillResult.Success("✅ Группа «$group»: $names")
        }
    }

    private fun deviceNames(devices: List<SmartHomeDevice>): String =
        devices.take(20).joinToString(", ") {
            val group = smartHomeRepository.deviceGroup(it)
            val name = it.displayName.ifBlank { it.hostname.ifBlank { it.ip } }
            if (group.isNullOrBlank()) name else "$name [$group]"
        }

    private suspend fun homeAssistantStatus(): SkillResult {
        val config = getHomeAssistantConfig()
            ?: return SkillResult.Error(
                "Home Assistant не настроен. Укажите URL и долгоживущий токен в настройках Home Network."
            )
        val entities = homeAssistantClient.entities(config)
        if (entities.isEmpty()) {
            return SkillResult.Error("Home Assistant: не удалось получить список сущностей. Проверьте URL/токен.")
        }
        val sb = StringBuilder()
        sb.appendLine("🏠 **Home Assistant** — сущностей: ${entities.size}")
        entities.take(80).forEach { entity ->
            sb.appendLine("- ${entity.friendlyName} (`${entity.entityId}`) — ${entity.state}")
        }
        if (entities.size > 80) sb.appendLine("… и ещё ${entities.size - 80}")
        return SkillResult.Success(sb.toString().trim())
    }

    private suspend fun homeAssistantControl(query: String): SkillResult {
        if (query.isBlank()) return SkillResult.Error("home_ha_control: пустой запрос.")
        val config = getHomeAssistantConfig()
            ?: return SkillResult.Error(
                "Home Assistant не настроен. Укажите URL и долгоживущий токен в настройках Home Network."
            )
        val entities = homeAssistantClient.entities(config)
        if (entities.isEmpty()) {
            return SkillResult.Error("Home Assistant: нет доступных сущностей.")
        }

        val entityLines = entities.take(120).joinToString("\n") {
            "- ${it.friendlyName} | ${it.entityId} | state=${it.state}"
        }
        val prompt = """
            You control Home Assistant by meaning. The user may write in any language.
            Choose exactly one existing entity and one service call.
            Common services: light.turn_on/turn_off, switch.turn_on/turn_off,
            climate.set_temperature, cover.open_cover/close_cover,
            media_player.media_play/media_pause, vacuum.start/stop/return_to_base,
            fan.turn_on/turn_off, lock.lock/unlock.
            Return ONLY JSON:
            {"entity_id":"domain.object_id","service":"turn_on","data":{}}

            Entities:
            $entityLines

            User request: "$query"
        """.trimIndent()

        val text = runCatching {
            aiRepository.sendMessage(
                messages = listOf(Message.createUserMessage("home_assistant_control", prompt)),
                systemPrompt = "Return only valid JSON.",
                memoryContext = ""
            )
        }.getOrNull()?.getOrNull()?.text ?: return SkillResult.Error("Home Assistant: модель недоступна.")

        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return SkillResult.Error("Home Assistant: не удалось разобрать команду.")
        val json = runCatching { org.json.JSONObject(text.substring(start, end + 1)) }.getOrNull()
            ?: return SkillResult.Error("Home Assistant: некорректный JSON команды.")
        val entityId = json.optString("entity_id")
        val rawService = json.optString("service")
        if (entityId.isBlank() || rawService.isBlank()) {
            return SkillResult.Error("Home Assistant: команда без entity_id/service.")
        }
        val entity = entities.firstOrNull { it.entityId.equals(entityId, ignoreCase = true) }
            ?: return SkillResult.Error("Home Assistant: сущность «$entityId» не найдена.")
        val service = rawService.substringAfterLast('.')
        val data = mutableMapOf<String, Any>()
        json.optJSONObject("data")?.let { obj ->
            obj.keys().forEach { key -> data[key] = obj.opt(key) ?: "" }
        }
        val result = homeAssistantClient.callService(
            config = config,
            domain = entity.domain,
            service = service,
            entityId = entity.entityId,
            data = data
        )
        return if (result.success) {
            SkillResult.Success("✅ ${entity.friendlyName}: $service")
        } else {
            SkillResult.Error(result.message)
        }
    }

    private suspend fun doScan(deep: Boolean = false): SkillResult {
        println("HomeSkill: doScan started")
        val httpProber = HttpProber(okHttpClient, transport)
        val ssid = currentNetworkKey()
        val gatewayIp = getGatewayIp()
        val gatewayMac = if (gatewayIp != null) getGatewayMac(gatewayIp) else null
        val subnet = getSubnet()
        val myIp = getMyIp()
        println("HomeSkill: ssid=$ssid gateway=$gatewayIp subnet=$subnet myIp=$myIp")

        if (ssid == null) {
            return SkillResult.Success(
                message = "⚠️ Не удалось определить сеть. Проверьте подключение к Wi-Fi и разрешение «Устройства поблизости».",
                responseType = ResponseType.TEXT
            )
        }

        // Сеть Wi-Fi: все сокеты сканирования привязываются к ней, иначе при
        // активном VPN broadcast/multicast уходят в туннель и сеть «пустая».
        val wifiNetwork = lanNetwork.wifiNetwork()
        println("HomeSkill: wifi network = ${wifiNetwork != null}, ip = ${lanNetwork.wifiIpv4()}, bcast = ${lanNetwork.broadcastAddress()}")

        // ── Параллельный сбор сигналов: ping, mDNS/SSDP, broadcast-идентификация ──
        val startedAt = System.currentTimeMillis()
        var stageStart = startedAt
        val (aliveHosts, mdnsDevices, broadcastHits) = coroutineScope {
            val ping = async(Dispatchers.IO) { pingSweep(subnet) }
            val mdns = async(Dispatchers.IO) {
                withMulticastLock { MulticastDiscovery.discover(MDNS_TIMEOUT_MS, transport, wifiNetwork) }
            }
            val nsd = async(Dispatchers.IO) {
                withMulticastLock { nsdDiscovery.discover(MDNS_TIMEOUT_MS) }
            }
            val identity = async(Dispatchers.IO) {
                withMulticastLock {
                    identityRegistry.broadcastScan(BROADCAST_SCAN_MS, subnetHosts(subnet))
                }
            }
            Triple(ping.await(), mergeMdns(mdns.await(), nsd.await()), identity.await())
        }
        val discoveryMs = System.currentTimeMillis() - stageStart
        stageStart = System.currentTimeMillis()
        println(
            "HomeSkill: discovery — ping=${aliveHosts.size} mdns=${mdnsDevices.size} " +
                "identity=${broadcastHits.size} за ${discoveryMs} мс"
        )

        val arpEntries = readArpTable()
        val mdnsByIp = mdnsDevices.associateBy { it.ip }
        // ── TCP: два прохода ──
        // 1) вся подсеть по «показательным» портам — находит хосты, которые
        //    не отвечают на ping и ещё не попали в ARP;
        // 2) найденные хосты — по быстрому или глубокому набору портов.
        val allSubnetIps = subnetHosts(subnet)
        val firstPassPorts = listOf(80, 443, 55443, 8123, 1883)
        val firstPass = TcpScanner.scanPorts(allSubnetIps, firstPassPorts, network = wifiNetwork, transport = transport)
        println("HomeSkill: 1-й проход TCP — ${firstPass.size} хостов из ${allSubnetIps.size}")

        val candidates = (arpEntries.keys + aliveHosts + mdnsDevices.map { it.ip } +
            broadcastHits.map { it.ip } + firstPass.keys)
            .filter { isValidIpv4(it) }
            .toSortedSet()
        println("HomeSkill: кандидатов в сети — ${candidates.size}")

        val openPorts = LinkedHashMap<String, List<Int>>()
        firstPass.forEach { (ip, ports) -> openPorts[ip] = ports }
        val extraPorts = (if (deep) TcpScanner.COMMON_PORTS else TcpScanner.FAST_PORTS)
            .filter { it !in firstPassPorts }
        val deepTargets = candidates.filter { it !in openPorts }
        if (deepTargets.isNotEmpty()) {
            TcpScanner.scanPorts(deepTargets, extraPorts, network = wifiNetwork, transport = transport).forEach { (ip, ports) ->
                openPorts[ip] = ((openPorts[ip] ?: emptyList()) + ports).distinct().sorted()
            }
        }
        val knownTargets = firstPass.keys.filter { it in candidates }
        if (knownTargets.isNotEmpty()) {
            TcpScanner.scanPorts(knownTargets, extraPorts, network = wifiNetwork, transport = transport).forEach { (ip, ports) ->
                openPorts[ip] = ((openPorts[ip] ?: emptyList()) + ports).distinct().sorted()
            }
        }
        val tcpMs = System.currentTimeMillis() - stageStart
        stageStart = System.currentTimeMillis()

        val httpInfo = httpProber.probeAll(openPorts, wifiNetwork)
        val httpHints = httpInfo.mapValues { it.value.fingerprint ?: "" }
        val httpMs = System.currentTimeMillis() - stageStart
        stageStart = System.currentTimeMillis()

        // ── UDP: MiIO-инвентарь и MQTT. WiZ/Yeelight уже опрошены слоем идентичности ──
        val mqttCandidates = openPorts.filterValues { ports ->
            ports.any { it == 1883 || it == 8883 }
        }.keys
        val udpResults = UdpProber.probeAll(
            candidates,
            includeWiz = false,
            includeYeelight = false,
            network = wifiNetwork,
            transport = transport,
            mqttCandidates = mqttCandidates
        )
        val udpMs = System.currentTimeMillis() - stageStart
        stageStart = System.currentTimeMillis()

        // ── NetBIOS только там, где нет ни идентичности, ни ARP-MAC ──
        val netbiosMacs = probeNetbiosMacs(candidates, arpEntries, broadcastHits, wifiNetwork, transport)

        // ── Адресная идентификация (Shelly / Tasmota / Yeelight по TCP) ──
        val hostPorts = candidates.associateWith { openPorts[it] ?: emptyList() }
        val identityMap = try {
            identityRegistry.identify(
                hosts = hostPorts,
                httpFingerprints = httpHints,
                broadcastHits = broadcastHits,
                budgetMs = IDENTITY_BUDGET_MS
            )
        } catch (e: Exception) {
            println("HomeSkill: identity error — ${e.message}")
            emptyMap()
        }
        val identityMs = System.currentTimeMillis() - stageStart
        stageStart = System.currentTimeMillis()
        println("HomeSkill: identity известна для ${identityMap.size} устройств")

        // ── Роутер (если настроен) — только дополняет идентичность, а не заменяет её ──
        var routerArp = emptyMap<String, String>()
        var deviceNames = emptyMap<String, String>()
        try {
            val routerConfig = getRouterConfig(ssid)
            val routerScan = routerScanner
            if (routerScan != null && routerConfig != null && routerConfig.enabled) {
                println("HomeSkill: router scan via ${routerConfig.protocol}")
                routerArp = routerScan.scan(routerConfig.toRouterConfig())
                try {
                    val py = routerScannerPython
                    if (py != null) {
                        val detailed = py.scanDetailed(routerConfig.toRouterConfig())
                        if (detailed.isNotEmpty()) {
                            deviceNames = detailed.associate { it.ip to it.name }
                        }
                    }
                } catch (e: Exception) {
                    println("HomeSkill: Python detailed scan error: ${e.message}")
                }
            }
        } catch (e: Exception) {
            println("HomeSkill: router scan error: ${e.message}")
        }
        val routerMs = System.currentTimeMillis() - stageStart
        stageStart = System.currentTimeMillis()

        val allIps = (candidates + openPorts.keys + identityMap.keys + udpResults.keys).toSortedSet()

        val sb = StringBuilder()
        val deviceEntries = mutableListOf<DeviceEntry>()

        sb.appendLine("🏠 **Сеть: $ssid**")
        sb.appendLine("┌────────────────────────────────────")
        sb.appendLine("│ IP устройства: $myIp")
        sb.appendLine("│ Шлюз: ${gatewayIp ?: "?"} (${gatewayMac ?: "?"})")
        sb.appendLine("│ Подсеть: $subnet")
        sb.appendLine("│ Режим: ${if (deep) "глубокий" else "быстрый"}")
        sb.appendLine("│ Всего активных: ${allIps.size}")
        sb.appendLine("│ Опознано протоколом: ${identityMap.size}")
        sb.appendLine("└────────────────────────────────────")
        sb.appendLine()

        for ((i, ip) in allIps.withIndex()) {
            val ports = openPorts[ip]
            val httpProbeResult = httpInfo[ip]
            val udpProbeResult = udpResults[ip]
            val mdnsDevice = mdnsByIp[ip]
            val hit = identityMap[ip]

            val macRaw = hit?.mac
                ?: httpProbeResult?.mac
                ?: udpProbeResult?.mac
                ?: mdnsDevice?.mac
                ?: netbiosMacs[ip]
                ?: arpEntries[ip]
                ?: routerArp[ip]
            val realMac = macRaw?.takeIf { it != "?" && it != "00:00:00:00:00:00" }
            val identityKey = realMac ?: hit?.identityKey
            val macDisplay = realMac ?: "?"

            val hostname = deviceNames[ip] ?: hit?.name ?: ""
            val typeInfo = DeviceTypeDetector.detect(
                hostname = hostname,
                openPorts = ports ?: emptyList(),
                udpFingerprint = udpProbeResult?.fingerprint,
                httpFingerprint = httpProbeResult?.fingerprint
            )
            val protocol = hit?.protocol ?: typeInfo.protocol.name
            val deviceType = resolveDeviceType(hit, typeInfo.deviceType)
            val controlPort = hit?.port ?: controlPortFor(protocol, ports)
            val capabilities = if (hit != null && hit.capabilities.isNotEmpty()) {
                hit.capabilities
            } else {
                DeviceTypeDetector.getCapabilities(deviceType, DeviceProtocol.fromString(protocol))
            }
            val metadataJson = buildMetadataJson(hit, httpProbeResult, udpProbeResult, mdnsDevice, realMac)

            deviceEntries.add(
                DeviceEntry(
                    identity = identityKey ?: "",
                    ip = ip,
                    mac = macDisplay,
                    hostname = hostname,
                    deviceTypeName = deviceType.name,
                    protocolName = protocol,
                    port = controlPort,
                    capabilitiesJson = org.json.JSONArray(capabilities).toString(),
                    vendor = if (realMac != null) guessVendor(realMac) else "",
                    metadataJson = metadataJson
                )
            )

            sb.appendLine("${i + 1}. **$ip**")
            sb.appendLine("   ${deviceLabel(hit, deviceType, httpProbeResult, udpProbeResult, ports)}")
            sb.appendLine("   MAC: $macDisplay ${if (realMac != null) guessVendor(realMac) else ""}")
            if (hit != null) {
                sb.appendLine("   🔎 ${hit.describe()} · порт ${hit.port} · ${hit.source}")
                hit.state?.let { sb.appendLine("   Состояние: ${it.describe()}") }
            }
            if (hostname.isNotBlank() && hostname != "?") sb.appendLine("   📛 $hostname")
            if (ports != null && ports.isNotEmpty()) sb.appendLine("   🔓 Порты: ${ports.joinToString(", ")}")
            if (httpProbeResult?.title != null) sb.appendLine("   🌐 ${httpProbeResult.title}")
            if (httpProbeResult?.server != null) sb.appendLine("   Сервер: ${httpProbeResult.server}")
            if (mdnsDevice?.friendlyName != null) sb.appendLine("   📛 ${mdnsDevice.friendlyName}")
        }

        try {
            saveScanResults(ssid, gatewayIp, subnet, deviceEntries, useLlmNaming = false)
        } catch (e: Exception) {
            println("HomeSkill: saveScanResults error: ${e.message}")
        }

        val totalMs = System.currentTimeMillis() - startedAt
        sb.appendLine()
        sb.appendLine(
            "⏱ обнаружение ${seconds(discoveryMs)}s · TCP ${seconds(tcpMs)}s · " +
                "HTTP ${seconds(httpMs)}s · UDP ${seconds(udpMs)}s · " +
                "ID ${seconds(identityMs)}s · роутер ${seconds(routerMs)}s · всего ${seconds(totalMs)}s"
        )
        if (allIps.isEmpty()) {
            sb.appendLine()
            sb.appendLine(
                "Никто не ответил. Проверьте: Wi-Fi подключён, разрешение «Устройства поблизости», " +
                    "клиентская изоляция (AP isolation) на роутере выключена, VPN не перехватывает локальную сеть."
            )
        }
        println("HomeSkill: doScan done за $totalMs мс (deep=$deep)")
        return SkillResult.Success(
            message = sb.toString(),
            data = mapOf(
                "network" to ssid,
                "gateway" to (gatewayIp ?: ""),
                "subnet" to subnet,
                "devices" to deviceEntries.map { entry ->
                    mapOf(
                        "identity" to entry.identity,
                        "ip" to entry.ip,
                        "mac" to entry.mac,
                        "hostname" to entry.hostname,
                        "type" to entry.deviceTypeName,
                        "protocol" to entry.protocolName,
                        "port" to entry.port
                    )
                }
            ),
            responseType = ResponseType.TEXT
        )
    }

    /** Элемент результата сканирования, ещё не записанный в БД. */
    private data class DeviceEntry(
        /** Стабильный ключ (MAC или protocol:id). Пустой = устройство не опознано. */
        val identity: String,
        val ip: String,
        val mac: String,
        val hostname: String,
        val deviceTypeName: String,
        val protocolName: String,
        val port: Int,
        val capabilitiesJson: String,
        val vendor: String,
        val metadataJson: String
    )

    private suspend fun saveScanResults(
        ssid: String,
        gatewayIp: String?,
        subnet: String?,
        deviceEntries: List<DeviceEntry>,
        useLlmNaming: Boolean = false
    ) {
        var network = smartHomeRepository.getNetworkBySsid(ssid)
        val now = System.currentTimeMillis()
        network = if (network != null) {
            network.copy(lastScan = now, gatewayIp = gatewayIp, subnet = subnet)
        } else {
            SmartHomeNetwork(
                ssid = ssid,
                gatewayIp = gatewayIp,
                subnet = subnet,
                lastScan = now
            )
        }
        smartHomeRepository.saveNetwork(network)
        network = smartHomeRepository.getNetworkBySsid(ssid) ?: network
        val networkId = network.id
        println("HomeSkill: saved network '$ssid' (id=$networkId)")

        val existingDevices = smartHomeRepository.getDevices(networkId)
        val allDevices = mutableListOf<SmartHomeDevice>()

        // По умолчанию имена локальные: облачный нейминг отправлял метаданные
        // устройств наружу и растягивал скан на десятки секунд.
        val llmCall: (suspend (String) -> String?)? = if (useLlmNaming) {
            { prompt ->
                try {
                    val response = aiRepository.sendMessage(
                        messages = listOf(Message.createUserMessage("naming", prompt)),
                        systemPrompt = "Ты генератор имён для устройств. Отвечай только именем.",
                        memoryContext = ""
                    )
                    response.getOrNull()?.text?.trim()
                } catch (e: Exception) {
                    println("HomeSkill: LLM naming error: ${e.message}")
                    null
                }
            }
        } else {
            null
        }

        for (entry in deviceEntries) {
            // Раньше здесь стояло «if (mac == "?") continue» — из-за этого терялась
            // половина сети. Теперь ключом может быть не только MAC, но и
            // идентификатор протокола (wiz:..., yeelight:..., shelly:...).
            if (entry.identity.isBlank()) continue

            val existing = existingDevices.find { it.mac.equals(entry.identity, ignoreCase = true) }
            val deviceType = DeviceType.fromString(entry.deviceTypeName)
            val displayName = if (existing != null && existing.displayName.isNotBlank()) {
                existing.displayName
            } else {
                DeviceNameGenerator.generateName(
                    deviceType = deviceType.name,
                    existingDevices = existingDevices + allDevices,
                    metadata = entry.metadataJson,
                    llmCall = llmCall
                )
            }

            val device = SmartHomeDevice(
                id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                networkId = networkId,
                mac = entry.identity,
                ip = entry.ip,
                hostname = entry.hostname,
                displayName = displayName,
                deviceType = entry.deviceTypeName,
                protocol = entry.protocolName,
                port = entry.port,
                capabilities = entry.capabilitiesJson,
                present = true,
                firstSeen = existing?.firstSeen ?: now,
                lastSeen = now,
                vendor = entry.vendor,
                metadata = entry.metadataJson,
                // Сохраняем deviceConfig (токены, настройки) из старой записи,
                // иначе каждое сканирование будет стирать токен!
                deviceConfig = existing?.deviceConfig ?: "{}"
            )
            allDevices.add(device)
        }

        smartHomeRepository.updateFromScan(networkId, allDevices)
        val skipped = deviceEntries.count { it.identity.isBlank() }
        println("HomeSkill: saved ${allDevices.size} devices (без идентичности пропущено: $skipped)")
    }

    // ════════════════ Помощники сканирования и идентичности ════════════════

    private fun seconds(ms: Long): String =
        String.format(java.util.Locale.ROOT, "%.1f", ms / 1000.0)

    /**
     * Wi-Fi отфильтровывает multicast-пакеты, если приложение не держит
     * MulticastLock. Разрешение в манифесте было, а lock не брался —
     * поэтому mDNS/SSDP почти ничего не находили.
     */
    private suspend fun <T> withMulticastLock(block: suspend () -> T): T {
        val wifi = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        var lock: WifiManager.MulticastLock? = null
        try {
            lock = wifi?.createMulticastLock("pai-home-discovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            println("HomeSkill: multicast lock error — ${e.message}")
        }
        return try {
            block()
        } finally {
            try { lock?.release() } catch (_: Exception) { }
        }
    }

    /** Все адреса /24-подсети: "192.168.1.0/24" → 192.168.1.1 … 192.168.1.254. */
    private fun subnetHosts(subnet: String): List<String> {
        val baseParts = subnet.split("/")[0].split(".")
        if (baseParts.size < 4) return emptyList()
        val base = "${baseParts[0]}.${baseParts[1]}.${baseParts[2]}"
        return (1..254).map { "$base.$it" }
    }

    private fun isValidIpv4(value: String): Boolean {
        val parts = value.split(".")
        if (parts.size != 4) return false
        return parts.all { part -> part.toIntOrNull()?.let { it in 0..255 } == true }
    }

    /**
     * MAC через NetBIOS (UDP 137) — только для хостов, про которые ещё ничего не известно.
     * Последовательный обход с таймаутом 1.5 с на IP растягивал скан на минуты.
     */
    /** Системный NsdManager дополняет legacy-парсер: берём более полную запись. */
    private fun mergeMdns(
        legacy: List<MulticastDiscovery.DiscoveredDevice>,
        nsd: List<MulticastDiscovery.DiscoveredDevice>
    ): List<MulticastDiscovery.DiscoveredDevice> {
        return (legacy + nsd)
            .groupBy { it.ip }
            .map { (_, devices) ->
                devices.maxByOrNull { device ->
                    (if (device.mac != null) 4 else 0) +
                        (if (device.serviceType != null) 2 else 0) +
                        (if (device.friendlyName != null) 1 else 0) +
                        (if (device.source == "nsd") 1 else 0)
                } ?: devices.first()
            }
    }

    private fun probeNetbiosMacs(
        candidates: Set<String>,
        arp: Map<String, String>,
        hits: List<IdentityHit>,
        network: android.net.Network? = null,
        transport: LocalNetworkTransport? = null
    ): Map<String, String> {
        val known = (arp.keys + hits.map { it.ip }).toSet()
        val targets = candidates.filter { it !in known }
        if (targets.isEmpty()) return emptyMap()

        val result = java.util.concurrent.ConcurrentHashMap<String, String>()
        val executor = java.util.concurrent.Executors.newFixedThreadPool(NETBIOS_THREADS)
        try {
            val tasks = targets.map { ip ->
                java.util.concurrent.Callable {
                    val mac = UdpProber.discoverNetbios(ip, NETBIOS_TIMEOUT_MS, network, transport)
                    if (mac != null) result[ip] = mac
                }
            }
            executor.invokeAll(tasks, NETBIOS_BUDGET_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            println("HomeSkill: netbios error — ${e.message}")
        } finally {
            executor.shutdownNow()
        }
        return result
    }

    /** Тип устройства: приоритет у того, что сообщил сам протокол. */
    private fun resolveDeviceType(hit: IdentityHit?, fallback: DeviceType): DeviceType {
        if (hit == null) return fallback
        return when (hit.protocol.uppercase()) {
            "WIZ", "YEELIGHT", "WLED", "TPLINK_KASA" -> DeviceType.LIGHT
            "SHELLY" -> if (fallback == DeviceType.OTHER) DeviceType.LIGHT else fallback
            "TASMOTA" -> DeviceType.ESP_DEVICE
            "ROBOROCK" -> DeviceType.VACUUM
            else -> fallback
        }
    }

    /**
     * Порт управления по протоколу.
     * Раньше для HTTP-устройств брался первый открытый порт — им мог оказаться 22 или 554.
     */
    private fun controlPortFor(protocol: String, ports: List<Int>?): Int {
        return when (protocol.uppercase()) {
            "WIZ" -> 38899
            "YEELIGHT" -> 55443
            "MIIO", "ROBOROCK" -> 54321
            "TPLINK_KASA" -> 9999
            "SHELLY", "TASMOTA", "GENERIC_HTTP", "WLED", "ESPHOME" -> pickHttpPort(ports) ?: 80
            else -> ports?.firstOrNull() ?: 0
        }
    }

    private fun pickHttpPort(ports: List<Int>?): Int? {
        if (ports == null) return null
        return when {
            80 in ports -> 80
            8080 in ports -> 8080
            8081 in ports -> 8081
            443 in ports -> 443
            else -> null
        }
    }

    /** Человекочитаемая метка устройства для отчёта сканирования. */
    private fun deviceLabel(
        hit: IdentityHit?,
        deviceType: DeviceType,
        http: HttpProber.HttpInfo?,
        udp: UdpProber.ProbeResult?,
        ports: List<Int>? = null
    ): String {
        if (hit != null) {
            val label = when (hit.protocol.uppercase()) {
                "WIZ" -> "💡 WiZ"
                "YEELIGHT" -> "💡 Yeelight"
                "SHELLY" -> "🔌 Shelly"
                "TASMOTA" -> "🔧 Tasmota"
                "WLED" -> "✨ WLED"
                "TPLINK_KASA" -> "💡 TP-Link Kasa"
                "MIIO", "ROBOROCK" -> "🧹 Xiaomi MiIO"
                else -> "📡 ${hit.protocol}"
            }
            return if (hit.model.isNullOrBlank()) label else "$label ${hit.model}"
        }
        // «Немые» устройства: имя не сообщают, но порт выдаёт класс
        if (ports != null) {
            when {
                6668 in ports -> return "🔌 Tuya (имя только через облако/ключ)"
                554 in ports -> return "📹 IP-камера"
                9100 in ports -> return "🖨 Принтер"
            }
        }

        return when (deviceType) {
            DeviceType.LIGHT -> "💡 Свет"
            DeviceType.VACUUM -> "🧹 Пылесос"
            DeviceType.HUMIDIFIER -> "💨 Увлажнитель"
            DeviceType.SPEAKER -> "🔊 Колонка"
            DeviceType.TV -> "📺 Телевизор"
            DeviceType.ESP_DEVICE -> "🔧 ESP-устройство"
            DeviceType.ROUTER -> "📡 Роутер"
            DeviceType.COMPUTER -> "🖥 Компьютер"
            DeviceType.PHONE -> "📱 Телефон"
            DeviceType.WEARABLE -> "⌚️ Гаджет"
            DeviceType.OTHER -> when {
                http?.fingerprint == "sonoff_tasmota" -> "💡 Sonoff/Tasmota"
                http?.fingerprint == "shelly" -> "💡 Shelly"
                http?.fingerprint == "home_assistant" -> "🏠 Home Assistant"
                http?.fingerprint == "ip_camera" -> "📹 IP-камера"
                http?.fingerprint == "xiaomi" -> "🔷 Xiaomi"
                http?.fingerprint == "philips_hue" -> "💡 Philips Hue"
                udp?.fingerprint == "xiaomi_plug" -> "🔌 Розетка Xiaomi"
                udp?.fingerprint == "xiaomi_gateway" -> "🏠 Шлюз Xiaomi"
                udp?.fingerprint == "roborock" -> "🧹 Roborock"
                else -> "📡 Устройство"
            }
        }
    }

    /** Метаданные устройства: чем больше знаем, тем лучше имя и подсказки для LLM. */
    private fun buildMetadataJson(
        hit: IdentityHit?,
        http: HttpProber.HttpInfo?,
        udp: UdpProber.ProbeResult?,
        mdns: MulticastDiscovery.DiscoveredDevice?,
        realMac: String?
    ): String = org.json.JSONObject().apply {
        put("httpTitle", http?.title ?: "")
        put("httpServer", http?.server ?: "")
        put("httpFingerprint", http?.fingerprint ?: "")
        put("udpFingerprint", udp?.fingerprint ?: "")
        put("udpProtocol", udp?.protocol ?: "")
        put("udpModel", udp?.model ?: "")
        put("mdnsServiceType", mdns?.serviceType ?: "")
        put("mdnsFriendlyName", mdns?.friendlyName ?: "")
        put("mdnsHostname", mdns?.hostname ?: "")
        put("realMac", realMac ?: "")
        // MiIO-устройства не проходят слой identity, но модель приходит
        // в broadcast-ответе и нужна для выбора MIoT-профиля.
        put("model", hit?.model?.takeIf { it.isNotBlank() } ?: udp?.model ?: "")
        if (hit != null) {
            put("identity", hit.identityKey ?: "")
            put("probeProtocol", hit.protocol)
            put("probeSource", hit.source)
            put("firmware", hit.firmware ?: "")
            put("deviceName", hit.name ?: "")
            hit.state?.let { put("state", it.describe()) }
        }
    }.toString()

    /** Устройства, синхронизированные из Yandex Smart Home. */
    private suspend fun yandexDevices(): List<SmartHomeDevice> {
        val network = smartHomeRepository.getNetworkBySsid(YandexSyncManager.NETWORK_SSID)
            ?: return emptyList()
        return smartHomeRepository.getManageableDevices(network.id)
    }

    private suspend fun getStatus(): SkillResult {
        val ssid = getSsid()
        val gatewayIp = getGatewayIp()
        val gatewayMac = if (gatewayIp != null) getGatewayMac(gatewayIp) else null
        val myIp = getMyIp()

        val yandexNetwork = smartHomeRepository.getNetworkBySsid(YandexSyncManager.NETWORK_SSID)
        val yandexDevices = yandexNetwork?.let {
            smartHomeRepository.getManageableDevices(it.id)
        }.orEmpty()

        if (gatewayIp == null && ssid == null && yandexDevices.isEmpty()) {
            return SkillResult.Success(
                message = "❌ Не удалось определить текущую сеть.",
                responseType = ResponseType.TEXT
            )
        }

        val network = if (ssid != null) smartHomeRepository.getNetworkBySsid(ssid) else null
        val deviceCount = if (network != null) smartHomeRepository.getDeviceCount(network.id) else 0

        val sb = StringBuilder()
        if (network != null && deviceCount > 0) {
            sb.appendLine("🏠 **${network.ssid}** (БД)")
            sb.appendLine("┌────────────────────────────────────")
            sb.appendLine("│ IP: $myIp")
            sb.appendLine("│ Подсеть: ${network.subnet ?: getSubnet()}")
            sb.appendLine("│ Устройств в БД: $deviceCount")
            sb.appendLine("│ Последнее сканирование: ${
                java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale("ru")
                ).format(java.util.Date(network.lastScan))}")
            sb.appendLine("└────────────────────────────────────")
            sb.appendLine()

            // Выводим список устройств из БД
            val devices = smartHomeRepository.getDevices(network.id)
            val typeEmojis = mapOf(
                "LIGHT" to "💡",
                "VACUUM" to "🧹",
                "HUMIDIFIER" to "💨",
                "SPEAKER" to "🔊",
                "TV" to "📺",
                "ESP_DEVICE" to "🔧",
                "ROUTER" to "📡",
                "COMPUTER" to "🖥",
                "PHONE" to "📱",
                "WEARABLE" to "⌚️",
                "OTHER" to "📡"
            )
            var idx = 1
            for (device in devices) {
                val emoji = typeEmojis[device.deviceType] ?: "📡"
                val ip = device.ip
                val name = device.displayName.ifBlank { device.hostname.ifBlank { ip } }
                val typeLabel = try {
                    DeviceType.valueOf(device.deviceType).displayName
                } catch (e: Exception) { device.deviceType }
                val proto = try {
                    DeviceProtocol.valueOf(device.protocol).displayName
                } catch (e: Exception) { "" }

                sb.append("$idx. $emoji **$name**")
                if (proto.isNotBlank()) sb.append(" ($proto)")
                sb.appendLine("")
                sb.appendLine("   IP: $ip")
                val group = smartHomeRepository.deviceGroup(device)
                if (!group.isNullOrBlank()) sb.appendLine("   Группа: $group")
                if (device.vendor.isNotBlank()) sb.appendLine("   ${device.vendor}")
                idx++
            }
            sb.appendLine()
            sb.appendLine("ℹ️ Для свежих данных скажи «сканируй сеть».")
        } else if (yandexDevices.isEmpty()) {
            // Нет сохранённого результата — «что есть в сети?» должно дать
            // свежий скан, а не отговорку «сначала скажи сканируй».
            println("HomeSkill: no saved devices for '$ssid', running fresh scan")
            return doScan(deep = false)
        }

        if (yandexDevices.isNotEmpty()) {
            val scenarios = yandexDevices.count {
                YandexDeviceMapper.kindOf(it) == YandexDeviceMapper.KIND_SCENARIO
            }
            sb.appendLine("☁️ **Yandex Smart Home**")
            sb.appendLine("┌────────────────────────────────────")
            sb.appendLine("│ Устройств: ${yandexDevices.size - scenarios}")
            sb.appendLine("│ Сценариев: $scenarios")
            sb.appendLine("└────────────────────────────────────")
            sb.appendLine()
            var idx = 1
            for (device in yandexDevices) {
                val emoji = when (DeviceType.fromString(device.deviceType)) {
                    DeviceType.LIGHT -> "💡"
                    DeviceType.VACUUM -> "🧹"
                    DeviceType.HUMIDIFIER -> "💨"
                    DeviceType.SPEAKER -> "🔊"
                    DeviceType.TV -> "📺"
                    else -> if (YandexDeviceMapper.kindOf(device) == YandexDeviceMapper.KIND_SCENARIO) "🎬" else "☁️"
                }
                val name = device.displayName.ifBlank { device.hostname.ifBlank { "Yandex" } }
                val typeLabel = when (YandexDeviceMapper.kindOf(device)) {
                    YandexDeviceMapper.KIND_SCENARIO -> "Сценарий"
                    YandexDeviceMapper.KIND_GROUP -> "Группа"
                    else -> DeviceType.fromString(device.deviceType).displayName
                }
                sb.appendLine("$idx. $emoji **$name** ($typeLabel)")
                smartHomeRepository.deviceGroup(device)?.takeIf { it.isNotBlank() }?.let {
                    sb.appendLine("   Комната: $it")
                }
                idx++
            }
            sb.appendLine()
        }

        return SkillResult.Success(message = sb.toString(), responseType = ResponseType.TEXT)
    }

    private suspend fun configureRouter(query: String): SkillResult {
        val lower = query.lowercase()
        val passwordMatch = Regex("пароль\\s+([\\w!@#$%^&*()_+=-]+)", RegexOption.IGNORE_CASE).find(lower)
        val usernameMatch = Regex("логин\\s+([\\w!@#$%^&*()_+=-]+)", RegexOption.IGNORE_CASE).find(lower)
        val ipMatch = Regex("(\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3})").find(lower)

        val password = passwordMatch?.groupValues?.getOrNull(1)
        val username = usernameMatch?.groupValues?.getOrNull(1) ?: "admin"
        val ip = ipMatch?.groupValues?.getOrNull(1) ?: getGatewayIp() ?: "192.168.0.1"

        if (password.isNullOrBlank()) {
            return SkillResult.Success(
                message = "ℹ️ **Настройка роутера**\n\n" +
                        "Для сканирования ARP-таблицы нужен пароль от роутера.\n" +
                        "Скажи: «настрой роутер пароль **твой_пароль**»\n" +
                        "Если логин не admin: «роутер логин **admin** пароль **pass**»\n" +
                        "Если IP другой: «роутер 192.168.1.1 пароль **pass**»\n\n" +
                        "Текущий статус: ${if (isRouterEnabled()) "✅ настроен" else "❌ не настроен"}",
                responseType = ResponseType.TEXT
            )
        }

        val config = RouterConfigData(
            enabled = true,
            ip = ip,
            port = 80,
            username = username,
            password = password,
            protocol = "HTTP"
        )
        saveRouterConfig(config, currentNetworkKey())

        return try {
            val scanner = routerScanner
            if (scanner != null) {
                val result = scanner.testConnection(config.toRouterConfig())
                if (result.success) {
                    SkillResult.Success(
                        message = "✅ **Роутер настроен!**\n" +
                                "IP: ${config.ip}:${config.port}\n" +
                                "Найдено устройств в ARP: ${result.deviceCount}\n" +
                                "Протокол: ${result.protocol?.name ?: "HTTP"}\n\n" +
                                "Теперь скажи «сканируй сеть» для полного сканирования.",
                        responseType = ResponseType.TEXT
                    )
                } else {
                    SkillResult.Success(
                        message = "⚠️ **Роутер настроен, но не удалось подключиться.**\n" +
                                "IP: ${config.ip}:${config.port}\n" +
                                "Ошибка: ${result.error ?: "неизвестная"}\n\n" +
                                "Проверь пароль и IP роутера.\n" +
                                "Попробуй: «настрой роутер пароль **правильный_пароль**»",
                        responseType = ResponseType.TEXT
                    )
                }
            } else {
                SkillResult.Success(
                    message = "✅ Пароль сохранён. RouterScanner недоступен сейчас — \n" +
                            "попробуй «сканируй сеть» позже, будет использован HTTP API.",
                    responseType = ResponseType.TEXT
                )
            }
        } catch (e: Exception) {
            SkillResult.Success(
                message = "✅ Пароль сохранён. Но тест подключения не удался: ${e.message}",
                responseType = ResponseType.TEXT
            )
        }
    }

    /**
     * Диспетчер возвращает текст со строками ✅/❌/⚠️. Для планировщика важно
     * не считать успехом запуск, где все устройства ответили ошибкой.
     */
    private fun controlResult(result: String): SkillResult {
        val hasSuccess = result.lineSequence().any {
            val line = it.trimStart()
            line.startsWith("✅") || line.startsWith("ℹ️")
        }
        return if (hasSuccess) {
            SkillResult.Success(message = result, responseType = ResponseType.TEXT)
        } else {
            SkillResult.Error(message = result.ifBlank { "Не удалось выполнить команду устройства" })
        }
    }

    private fun hasRoomTarget(query: String): Boolean =
        !ControlIntentParser.parse(query)?.targetRoom.isNullOrBlank()

    private fun roomTargetMissing(query: String): String {
        val room = ControlIntentParser.parse(query)?.targetRoom.orEmpty()
        return "❌ В комнате «$room» не найдено подходящих устройств."
    }

    /**
     * LLM может вернуть команды для всех ламп. Если в запросе есть комната,
     * оставляем только устройства из неё.
     */
    private fun scopeCommandsToRoom(
        query: String,
        commands: List<DeviceCommand>,
        devices: List<SmartHomeDevice>
    ): List<DeviceCommand> {
        val room = RoomNameNormalizer.normalize(ControlIntentParser.parse(query)?.targetRoom)
        if (room.isBlank()) return commands
        return commands.filter { command ->
            val device = devices.firstOrNull {
                it.mac == command.deviceId || it.id == command.deviceId || it.ip == command.deviceId
            }
            val group = RoomNameNormalizer.normalize(
                device?.let { smartHomeRepository.deviceGroup(it) }
            )
            if (group.isNotBlank()) {
                group == room
            } else {
                val name = RoomNameNormalizer.normalize(
                    "${device?.displayName.orEmpty()} ${device?.hostname.orEmpty()}"
                )
                name.contains(room)
            }
        }
    }

    private suspend fun doControl(query: String, localOnly: Boolean = false): SkillResult {
        val ssid = currentNetworkKey()
        val network = ssid?.let { smartHomeRepository.getNetworkBySsid(it) }
        val localDevices = network?.let { smartHomeRepository.getManageableDevices(it.id) }.orEmpty()
        val yandexDevices = yandexDevices()
        val devices = (localDevices + yandexDevices).distinctBy { it.mac }

        // ==================== ADDRESSED MODE ====================
        if (devices.isNotEmpty()) {
            try {
                if (localOnly) {
                    // Локальная модель уже выбрала home_control. Второй
                    // LLM-вызов здесь не нужен и опасен рекурсией.
                    println("HomeSkill: local-only control — LLM skipped")
                } else {
                    // 1. LLM-driven dispatch. Даже если модель ошиблась с
                    // комнатой, не выходим за пределы запрошенной комнаты.
                    val commands = generateLLMCommands(query, devices)
                    if (commands != null && commands.isNotEmpty()) {
                        val scoped = scopeCommandsToRoom(query, commands, devices)
                        if (scoped.isEmpty() && hasRoomTarget(query)) {
                            return SkillResult.Error(roomTargetMissing(query))
                        }
                        val result = smartHomeDispatcher.dispatchCommands(scoped)
                        println("HomeSkill: LLM dispatch result: ${result.take(100)}")
                        return controlResult(result)
                    }
                }

                // 2. Fallback к ControlIntentParser — по объединённому списку
                println("HomeSkill: fallback to ControlIntentParser")
                val result = smartHomeDispatcher.dispatch(query, devices)
                return controlResult(result)
            } catch (e: Exception) {
                println("HomeSkill: addressed dispatch error: ${e.message}")
            }
        }

        if (ssid == null) {
            return SkillResult.Success(
                message = "❌ Не удалось определить текущую сеть, а Yandex-устройства не найдены. " +
                    "Проверь Wi-Fi или синхронизируй Yandex Smart Home.",
                responseType = ResponseType.TEXT
            )
        }

        // ==================== QUICK IDENTITY ====================
        // Базы может не быть, но устройства в сети уже могут представиться сами
        // (WiZ/Yeelight отвечают на broadcast, Shelly/Tasmota — на HTTP).
        // Это 1–2 секунды вместо залпа по 254 адресам.
        try {
            val discovered = quickDiscoverManageable(ssid)
            val merged = (discovered + yandexDevices()).distinctBy { it.mac }
            if (merged.isNotEmpty()) {
                println("HomeSkill: quick identity found ${merged.size} manageable devices")
                if (localOnly) {
                    return controlResult(smartHomeDispatcher.dispatch(query, merged))
                } else {
                    val commands = generateLLMCommands(query, merged)
                    if (commands != null && commands.isNotEmpty()) {
                        val scoped = scopeCommandsToRoom(query, commands, merged)
                        if (scoped.isEmpty() && hasRoomTarget(query)) {
                            return SkillResult.Error(roomTargetMissing(query))
                        }
                        return controlResult(smartHomeDispatcher.dispatchCommands(scoped))
                    }
                }
            }
        } catch (e: Exception) {
            println("HomeSkill: quick identity error — ${e.message}")
        }

        // ==================== BLIND MODE ====================
        // Ни БД, ни идентичности — работаем вслепую (последний рубеж)
        return doBlindControl(query)
    }

    /**
     * Быстрая идентификация «на лету» перед управлением.
     *
     * Ничего не сканирует по подсети: только broadcast-опрос + запись
     * найденного в БД. Если ничего не нашли — вернёт пустой список,
     * и вызывающий код уйдёт в blind-режим.
     */
    private suspend fun quickDiscoverManageable(ssid: String): List<SmartHomeDevice> {
        val subnetIps = subnetHosts(getSubnet())
        var hits = withMulticastLock { identityRegistry.broadcastScan(BROADCAST_SCAN_MS, subnetIps) }
        if (hits.isEmpty()) {
            // WiZ/Yeelight молчат (или их нет в доме) — пробуем HTTP-протоколы
            // по всей подсети, но только по трём портам, чтобы не растягивать.
            val wifiNetwork = lanNetwork.wifiNetwork()
            val firstPass = TcpScanner.scanPorts(
                subnetIps,
                listOf(80, 443, 55443),
                network = wifiNetwork,
                transport = transport
            )
            if (firstPass.isNotEmpty()) {
                hits = identityRegistry.identify(
                    hosts = firstPass,
                    httpFingerprints = emptyMap(),
                    broadcastHits = emptyList(),
                    budgetMs = QUICK_IDENTITY_BUDGET_MS
                ).values.toList()
            }
        }
        if (hits.isEmpty()) return emptyList()

        var network = smartHomeRepository.getNetworkBySsid(ssid)
        if (network == null) {
            smartHomeRepository.saveNetwork(
                SmartHomeNetwork(
                    ssid = ssid,
                    gatewayIp = getGatewayIp(),
                    subnet = getSubnet(),
                    lastScan = System.currentTimeMillis()
                )
            )
            network = smartHomeRepository.getNetworkBySsid(ssid) ?: return emptyList()
        }
        val networkId = network.id
        val now = System.currentTimeMillis()

        val devices = hits.mapNotNull { hit ->
            val key = hit.identityKey ?: return@mapNotNull null
            val existing = smartHomeRepository.getDeviceByMac(key)
            val deviceType = resolveDeviceType(hit, DeviceType.OTHER)
            val metadata = org.json.JSONObject().apply {
                put("identity", key)
                put("probeProtocol", hit.protocol)
                put("probeSource", hit.source)
                put("model", hit.model ?: "")
                put("firmware", hit.firmware ?: "")
                put("deviceName", hit.name ?: "")
            }.toString()
            val capabilities = if (hit.capabilities.isNotEmpty()) {
                hit.capabilities
            } else {
                DeviceTypeDetector.getCapabilities(deviceType, DeviceProtocol.fromString(hit.protocol))
            }

            SmartHomeDevice(
                id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                networkId = networkId,
                mac = key,
                ip = hit.ip,
                hostname = hit.name ?: existing?.hostname ?: "",
                displayName = existing?.displayName?.takeIf { it.isNotBlank() }
                    ?: DeviceNameGenerator.generateName(deviceType.name, emptyList(), metadata, null),
                deviceType = deviceType.name,
                protocol = hit.protocol,
                port = hit.port,
                capabilities = org.json.JSONArray(capabilities).toString(),
                present = true,
                firstSeen = existing?.firstSeen ?: now,
                lastSeen = now,
                vendor = existing?.vendor ?: "",
                metadata = metadata,
                deviceConfig = existing?.deviceConfig ?: "{}"
            )
        }

        smartHomeRepository.saveDiscovered(devices)
        println("HomeSkill: quick identity saved ${devices.size} devices")
        return smartHomeRepository.getManageableDevices(networkId)
    }

    /**
     * Управление устройствами вслепую — без базы устройств.
     * - WiZ: broadcast на 255.255.255.255:38899
     * - Yeelight: ping sweep подсети + probe на порт 55443
     */
    private suspend fun doBlindControl(query: String): SkillResult {
        return try {
            println("HomeSkill: blind control: query='$query'")

            // Получаем список IP для Yeelight probe (если есть)
            val subnet = getSubnet()
            val ips = if (subnet.isNotBlank()) {
                val baseParts = subnet.split("/")[0].split(".")
                if (baseParts.size == 4) {
                    (1..254).map { "${baseParts[0]}.${baseParts[1]}.${baseParts[2]}.$it" }
                } else emptyList()
            } else emptyList()

            val result = blindDispatcher.dispatchQuery(query, ips)
            SkillResult.Success(message = result, responseType = ResponseType.TEXT)
        } catch (e: Exception) {
            SkillResult.Success(
                message = "❌ Blind-управление: ${e.message ?: "неизвестная ошибка"}",
                responseType = ResponseType.TEXT
            )
        }
    }

    /**
     * Сгенерировать команды управления через LLM.
     * Отправляет в AI описание устройств + запрос пользователя,
     * получает JSON-массив DeviceCommand.
     */
    private suspend fun generateLLMCommands(
        query: String,
        devices: List<SmartHomeDevice>
    ): List<DeviceCommand>? {
        // Если активна локальная модель, не гоняем её по кругу: HomeSkill уже
        // вызван как инструмент, а для команд есть детерминированный парсер.
        val activeProvider = aiRepository.getCurrentProviderSettings()?.provider
        if (activeProvider == com.pai.android.data.model.AiProvider.LITE_RT) {
            println("HomeSkill: local provider — LLM command generation skipped")
            return null
        }
        if (!hasValidatedInternet()) {
            println("HomeSkill: no internet — deterministic parser, LLM skipped")
            return null
        }

        val devicesPrompt = CapabilityRegistry.buildDevicesPrompt(devices)

        val systemPrompt = """
Ты — система управления умным домом. Твоя задача — преобразовать запрос пользователя в JSON-команды для устройств.

ПРАВИЛА:
1. Всегда отвечай ТОЛЬКО JSON-массивом команд.
2. Никаких пояснений, markdown, комментариев — только JSON.
3. Если пользователь сказал «включи свет» без уточнений — включи ВСЕ устройства типа «Свет».
4. Если пользователь указал конкретное имя (например «лампу 2») — найди устройство с таким именем.
5. Поддерживаются названия цветов: красный, синий, зелёный, жёлтый, фиолетовый, белый, тёплый, и т.д.
6. Для изменения температуры: «теплее» = 3000K, «холоднее» = 5500K, «тёплый свет» = 2700K, «холодный свет» = 6500K.
7. Если пользователь просит переименовать — используй "set_name".
        8. «отправь на базу», «заряжайся», «возвращайся на базу», «заряди», «на зарядку», «зарядить» → "charge".
9. «статус», «что с [устройством]», «сколько заряда», «проверь [устройство]» → "get_status".
10. Для увлажнителя: «поставь влажность 50%» → "set_humidity"; «режим авто/ночь/избранное» → "set_mode".
11. Для Yandex-сценария: «запусти сценарий X» → "run_scenario".
12. Для громкости: «громче», «тише», «громкость 50» → "set_volume"; для температуры «поставь 22 градуса» → "set_temperature"; для mute/pause/подсветки → "toggle".
13. Для Yandex-устройств режим и его instance бери из возможностей устройства в списке.

ФОРМАТ ОТВЕТА:
[
  {
    "deviceId": "MAC-адрес-устройства",
    "action": "turn_on|turn_off|set_brightness|set_color_temp|set_rgb|set_mode|set_fan_speed|set_humidity|set_temperature|set_volume|toggle|run_scenario|charge|get_status|set_name",
    "params": {
      // для set_rgb: "color": "зелёный" или "r": 0, "g": 255, "b": 0
      // для set_brightness: "level": 70
      // для set_color_temp: "temp": 3500
      // для set_mode: "mode": "auto" | "sleep" | "favorite", опционально "instance"
      // для set_humidity: "level": 50 (30-60)
      // для set_temperature: "level": 22
      // для set_volume: "level": 50
      // для toggle: "instance": "mute" | "pause" | "backlight", "value": true
      // для run_scenario: {} (без параметров)
      // для charge: {} (без параметров)
      // для get_status: {} (без параметров)
      // для set_name: "name": "Новое имя"
    }
  }
]
""".trimIndent()

        val prompt = buildString {
            appendLine(devicesPrompt)
            appendLine()
            appendLine("Запрос пользователя: \"$query\"")
            appendLine()
            appendLine("Ответь ТОЛЬКО JSON-массивом команд:")
        }

        return try {
            val response = aiRepository.sendMessage(
                messages = listOf(Message.createUserMessage("home_control", prompt)),
                systemPrompt = systemPrompt,
                memoryContext = ""
            )

            val text = response.getOrNull()?.text ?: ""
            if (text.isBlank()) {
                println("HomeSkill: LLM вернул пустой ответ")
                return null
            }

            println("HomeSkill: LLM response: ${text.take(500)}")
            val commands = smartHomeDispatcher.parseCommandsFromJson(text)
            println("HomeSkill: parsed ${commands.size} commands")
            commands
        } catch (e: Exception) {
            println("HomeSkill: LLM command generation error: ${e.message}")
            null
        }
    }

    /** Есть ли валидированный интернет для облачной LLM (Wi-Fi без интернета — false). */
    private fun hasValidatedInternet(): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (e: Exception) {
            true
        }
    }

    private fun getSsid(): String? {
        return try {
            val wm = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
            val info = wm.connectionInfo ?: return null
            val ssid = info.ssid ?: return null
            ssid.removeSurrounding("\"")
                .takeIf { it.isNotBlank() && !it.contains("unknown", ignoreCase = true) && it != "0x" }
        } catch (e: Exception) { null }
    }

    /**
     * Ключ сети для БД. SSID на Android 13+ может быть скрыт без NEARBY_WIFI_DEVICES;
     * тогда используем подсеть, но только если Wi-Fi действительно подключён.
     */
    private fun currentNetworkKey(): String? {
        getSsid()?.let { return it }
        if (lanNetwork.wifiNetwork() == null) return null
        return "wifi-${getSubnet().substringBefore('/')}"
    }

    private fun getMyIp(): String {
        // 0. Wi-Fi сеть важнее activeNetwork: при включённом VPN «активной сетью»
        //    является VPN, и подсеть получилась бы 172.16.0.0/24 вместо домашней.
        lanNetwork.wifiIpv4()?.takeIf { it.isNotBlank() }?.let { return it }

        // 1. LinkProperties активной сети.
        //    WifiManager.connectionInfo/dhcpInfo deprecated и на части прошивок
        //    возвращают 0 — из-за этого терялся шлюз и подсеть.
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = cm?.activeNetwork
            val link = network?.let { cm.getLinkProperties(it) }
            val linkAddress = link?.linkAddresses?.firstOrNull { it.address is java.net.Inet4Address }
            val ip = linkAddress?.address?.hostAddress
            if (!ip.isNullOrBlank()) return ip
        } catch (e: Exception) {
            println("HomeSkill: getMyIp error — ${e.message}")
        }

        // 2. WifiManager (fallback для старых прошивок)
        return try {
            val wm = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val info = wm?.connectionInfo
            if (info != null) {
                val ipInt = info.ipAddress
                if (ipInt != 0) {
                    return String.format(
                        "%d.%d.%d.%d",
                        ipInt and 0xff,
                        ipInt shr 8 and 0xff,
                        ipInt shr 16 and 0xff,
                        ipInt shr 24 and 0xff
                    )
                }
            }
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            for (ni in interfaces) {
                if (!ni.isUp || ni.isLoopback) continue
                val addrs = Collections.list(ni.inetAddresses)
                for (addr in addrs) {
                    if (!addr.isLoopbackAddress && addr is java.net.Inet4Address) {
                        return addr.hostAddress ?: "0.0.0.0"
                    }
                }
            }
            "0.0.0.0"
        } catch (e: Exception) { "0.0.0.0" }
    }

    private fun getSubnet(): String {
        val gwIp = getGatewayIp()
        if (gwIp != null) {
            val parts = gwIp.split(".")
            if (parts.size == 4) return "${parts[0]}.${parts[1]}.${parts[2]}.0/24"
        }
        val ip = getMyIp()
        if (ip == "0.0.0.0") return "192.168.0.0/24"
        val parts = ip.split(".")
        return if (parts.size == 4) "${parts[0]}.${parts[1]}.${parts[2]}.0/24" else "192.168.0.0/24"
    }

    private fun getGatewayIp(): String? {
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

            // 0. Шлюз Wi-Fi сети (а не VPN, которая является activeNetwork)
            val wifiGateway = lanNetwork.wifiNetwork()?.let { cm?.getLinkProperties(it) }
                ?.routes
                ?.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }
                ?.gateway?.hostAddress
            if (!wifiGateway.isNullOrBlank()) return wifiGateway

            // 1. Маршрут по умолчанию активной сети — надёжнее dhcpInfo
            val network = cm?.activeNetwork
            val link = network?.let { cm.getLinkProperties(it) }
            val gateway = link?.routes
                ?.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }
                ?.gateway
            val ip = gateway?.hostAddress
            if (!ip.isNullOrBlank()) return ip
        } catch (e: Exception) {
            println("HomeSkill: getGatewayIp error — ${e.message}")
        }

        // 2. Fallback: DHCP-информация
        return try {
            val wm = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
            val dhcp = wm.dhcpInfo ?: return null
            val gwInt = dhcp.gateway
            if (gwInt == 0) return null
            String.format("%d.%d.%d.%d", gwInt and 0xff, gwInt shr 8 and 0xff, gwInt shr 16 and 0xff, gwInt shr 24 and 0xff)
        } catch (e: Exception) { null }
    }

    private fun getGatewayMac(gatewayIp: String?): String? {
        if (gatewayIp == null) return null
        return try {
            val arp = readArpTable()
            arp[gatewayIp]
        } catch (e: Exception) { null }
    }

    private fun readArpTable(): Map<String, String> {
        val result = mutableMapOf<String, String>()
        try {
            BufferedReader(FileReader("/proc/net/arp")).use { reader ->
                reader.readLine()
                reader.forEachLine { line ->
                    val parts = line.split("\\s+".toRegex())
                    if (parts.size >= 4) {
                        val ip = parts[0]
                        val mac = parts[3]
                        if (mac != "00:00:00:00:00:00") result[ip] = mac
                    }
                }
            }
            if (result.isNotEmpty()) return result
        } catch (e: Exception) {
            println("HomeSkill: ARP /proc/net/arp error: ${e.message}")
        }
        try {
            val process = Runtime.getRuntime().exec("ip neigh")
            val stdout = BufferedReader(InputStreamReader(process.inputStream))
            val stderr = BufferedReader(InputStreamReader(process.errorStream))
            val stdoutText = stdout.readText().trim()
            val stderrText = stderr.readText().trim()
            process.waitFor()
            if (process.exitValue() == 0 && stdoutText.isNotBlank()) {
                stdoutText.lines().forEach { line ->
                    val parts = line.split("\\s+".toRegex())
                    if (parts.size >= 5 && parts[3] == "lladdr") {
                        val ip = parts[0]
                        val mac = parts[4]
                        if (mac != "00:00:00:00:00:00") result[ip] = mac
                    }
                }
            }
            if (result.isNotEmpty()) return result
        } catch (e: Exception) {
            println("HomeSkill: ARP ip neigh error: ${e.message}")
        }
        try {
            val process = Runtime.getRuntime().exec("cat /proc/net/arp")
            val stdout = BufferedReader(InputStreamReader(process.inputStream))
            val stderr = BufferedReader(InputStreamReader(process.errorStream))
            stdout.readText().trim().also { stdoutText ->
                val stderrText = stderr.readText().trim()
                process.waitFor()
                if (process.exitValue() == 0 && stdoutText.isNotBlank()) {
                    stdoutText.lines().forEach { line ->
                        val parts = line.split("\\s+".toRegex())
                        if (parts.size >= 4) {
                            val ip = parts[0]
                            val mac = parts[3]
                            if (mac != "00:00:00:00:00:00" && android.util.Patterns.IP_ADDRESS.matcher(ip).matches()) result[ip] = mac
                        }
                    }
                }
            }
            if (result.isNotEmpty()) return result
        } catch (e: Exception) {
            println("HomeSkill: cat /proc/net/arp error: ${e.message}")
        }
        try {
            val process = Runtime.getRuntime().exec(arrayOf("cat", "//proc//net//arp"))
            val stdoutText = BufferedReader(InputStreamReader(process.inputStream)).readText().trim()
            process.waitFor()
            if (stdoutText.isNotBlank()) {
                stdoutText.lines().forEach { line ->
                    val parts = line.split("\\s+".toRegex())
                    if (parts.size >= 4) {
                        val ip = parts[0]
                        val mac = parts[3]
                        if (mac != "00:00:00:00:00:00" && android.util.Patterns.IP_ADDRESS.matcher(ip).matches()) result[ip] = mac
                    }
                }
            }
        } catch (e: Exception) {
            println("HomeSkill: cat //proc//net//arp error: ${e.message}")
        }
        return result
    }

    /**
     * Ping-sweep подсети.
     *
     * Раньше запускались 254 потока, каждый — отдельный процесс ping (254 процесса
     * одновременно). Теперь — пул потоков и общий бюджет времени.
     */
    private fun pingSweep(subnet: String): List<String> {
        val baseParts = subnet.split("/")[0].split(".")
        if (baseParts.size < 4) return emptyList()
        val base = "${baseParts[0]}.${baseParts[1]}.${baseParts[2]}"

        val results = java.util.Collections.synchronizedList(mutableListOf<String>())
        val executor = java.util.concurrent.Executors.newFixedThreadPool(PING_THREADS)
        try {
            val tasks = (1..254).map { i ->
                java.util.concurrent.Callable {
                    val ip = "$base.$i"
                    try {
                        val process = java.lang.ProcessBuilder("ping", "-c", "1", "-W", "1", ip)
                            .redirectErrorStream(true)
                            .start()
                        // Обязательно вычитываем вывод, иначе процесс может заблокироваться
                        process.inputStream.bufferedReader().readText()
                        if (process.waitFor() == 0) results.add(ip)
                        process.destroy()
                    } catch (_: Exception) { }
                }
            }
            executor.invokeAll(tasks, PING_BUDGET_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            println("HomeSkill: pingSweep error — ${e.message}")
        } finally {
            executor.shutdownNow()
        }
        return results.sortedBy { it.split(".").last().toIntOrNull() ?: 0 }
    }

    private fun guessVendor(mac: String): String {
        if (mac == "?" || mac.length < 8) return ""
        val prefix = mac.take(8).uppercase().replace(":", "")
        return when (prefix) {
            "F4F2C6", "A44CC8", "08EA40" -> "🔷 TP-Link"
            "B0C745" -> "🔷 TP-Link"
            "FCB4E6" -> "🔷 TP-Link (Tapo)"
            "18FE34" -> "🔷 D-Link"
            "001E4E" -> "🔷 D-Link"
            "AC84C6" -> "🔷 D-Link"
            "C0A0B" -> "🔷 Edimax"
            "100D7F" -> "🔷 Edimax"
            "5CC6D0", "9CE374", "100D32", "F04A51" -> "🔷 Xiaomi"
            "48E7DA", "DC0B34" -> "🔷 Samsung"
            "001C7D" -> "🔷 ASUSTek"
            "106F3F", "001CB8", "00A0C9", "B0E7E1", "201A06" -> "🔷 Intel"
            "A885A" -> "🔷 Belkin/Linksys"
            "F83E32" -> "🔷 Belkin"
            "080069", "001638", "F04F7C" -> "🔷 Apple"
            "8878A4", "18FEAA", "FCF5C4", "689C5E", "D8FEE3",
            "4801A5", "84F3EB", "2496CA", "18CE94", "A8DB03" -> "🔷 Espressif"
            "ECFA84", "B460ED", "B0E235", "7811DC" -> "🔷 Yeelight"
            "B8D742", "E02F6D", "34E1D1" -> "🔷 BroadLink"
            "84C727", "10B212" -> "🔷 IKEA Tradfri"
            "806C1B", "0482C9" -> "🔷 Huawei"
            "F001E9" -> "🔷 Arris/Technicolor"
            "00263A" -> "🔷 Amazon"
            "AC63BE", "006A7", "C8D719" -> "🔷 Google"
            "F0F5AE" -> "🔷 Tuya"
            "100571", "B827EB", "DCA632", "E45F01" -> "🔷 Raspberry Pi"
            "00D861" -> "🔷 Microchip"
            "04A316" -> "🔷 HTC"
            "F0163C" -> "🔷 LG Electronics"
            "9C2A70", "5C2C45" -> "🔷 Hikvision"
            "001B1C", "0C37DC" -> "🔷 Cisco"
            "0026CB" -> "🔷 Philips (Hue)"
            "90FA3A" -> "🔷 Ubiquiti"
            "803AD8", "B0AECE", "AC5FFE" -> "🔷 Yandex"
            else -> ""
        }
    }

    // ════════════════ Cache (deprecated) ════════════════

    private data class NetworkCache(
        val ssid: String,
        val subnet: String,
        val deviceCount: Int,
        val lastScan: String
    )

    private fun saveNetworkCache(
        cacheKey: String,
        ssid: String,
        subnet: String,
        ips: Collection<String>,
        arp: Map<String, String>
    ) {
        println("HomeSkill: saveNetworkCache deprecated, using SmartHomeRepository")
    }

    private fun loadNetworkCache(cacheKey: String): NetworkCache? {
        return null
    }
}

data class RouterConfigData(
    val enabled: Boolean = false,
    val ip: String = "192.168.0.1",
    val port: Int = 80,
    val username: String = "",
    val password: String = "",
    val community: String = "public",
    val protocol: String = "HTTP",
    val vendor: String = "AUTO"
) {
    fun toRouterConfig(): com.pai.android.agent.skills.home.router.RouterConfig {
        val protocolType = try {
            com.pai.android.agent.skills.home.router.ProtocolType.valueOf(protocol)
        } catch (e: Exception) {
            com.pai.android.agent.skills.home.router.ProtocolType.HTTP
        }
        return com.pai.android.agent.skills.home.router.RouterConfig(
            ip = ip,
            port = port,
            username = username,
            password = password,
            community = community,
            protocol = protocolType,
            vendor = com.pai.android.agent.skills.home.router.RouterVendor.fromString(vendor)
        )
    }
}
