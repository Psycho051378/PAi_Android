package com.pai.android.agent.skills.home.yandex

import com.pai.android.data.model.DeviceProtocol
import com.pai.android.data.model.DeviceType
import com.pai.android.data.model.SmartHomeDevice
import org.json.JSONArray
import org.json.JSONObject

/**
 * Снимок Yandex Smart Home из GET /v1.0/user/info.
 */
data class YandexSnapshot(
    val devices: List<YandexDeviceInfo>,
    val scenarios: List<YandexScenarioInfo>,
    val groups: List<YandexGroupInfo>,
    val rooms: Map<String, String>
)

data class YandexDeviceInfo(
    val id: String,
    val name: String,
    val type: String,
    val room: String?,
    val capabilities: JSONArray,
    val properties: JSONArray,
    val raw: JSONObject
)

data class YandexScenarioInfo(
    val id: String,
    val name: String,
    val isActive: Boolean
)

data class YandexGroupInfo(
    val id: String,
    val name: String
)

data class YandexSyncResult(
    val devices: Int,
    val scenarios: Int,
    val groups: Int,
    val rooms: Int
)

/**
 * Разбор ответа user/info и преобразование облачных объектов в SmartHomeDevice.
 *
 * Yandex-устройства не имеют локального IP. В качестве стабильного адреса
 * используем синтетический ключ `yandex:device:<id>` / `yandex:scenario:<id>`.
 * Он же лежит в поле mac, поэтому контроллер и диспетчер работают без
 * дополнительных таблиц.
 */
object YandexDeviceMapper {

    const val KEY_PREFIX = "yandex:"
    const val KIND_DEVICE = "device"
    const val KIND_SCENARIO = "scenario"
    const val KIND_GROUP = "group"

    fun parseUserInfo(info: JSONObject): YandexSnapshot {
        val rooms = mutableMapOf<String, String>()
        info.optJSONArray("rooms")?.forEachObject { room ->
            val id = room.optString("id", "")
            val name = room.optString("name", "")
            if (id.isNotBlank() && name.isNotBlank()) rooms[id] = name
        }

        val devices = info.optJSONArray("devices").mapObjects { device ->
            YandexDeviceInfo(
                id = device.optString("id", ""),
                name = device.optString("name", "").ifBlank { "Yandex device" },
                type = device.optString("type", ""),
                room = device.optString("room", "").takeIf { it.isNotBlank() },
                capabilities = device.optJSONArray("capabilities") ?: JSONArray(),
                properties = device.optJSONArray("properties") ?: JSONArray(),
                raw = device
            )
        }.filter { it.id.isNotBlank() }

        val scenarios = info.optJSONArray("scenarios").mapObjects { scenario ->
            YandexScenarioInfo(
                id = scenario.optString("id", ""),
                name = scenario.optString("name", "").ifBlank { "Yandex scenario" },
                isActive = scenario.optBoolean("is_active", true)
            )
        }.filter { it.id.isNotBlank() }

        val groups = info.optJSONArray("groups").mapObjects { group ->
            YandexGroupInfo(
                id = group.optString("id", ""),
                name = group.optString("name", "").ifBlank { "Yandex group" }
            )
        }.filter { it.id.isNotBlank() }

        return YandexSnapshot(devices, scenarios, groups, rooms)
    }

    fun toDevice(
        info: YandexDeviceInfo,
        networkId: String,
        existing: SmartHomeDevice?,
        rooms: Map<String, String> = emptyMap(),
        now: Long = System.currentTimeMillis()
    ): SmartHomeDevice {
        val key = "$KEY_PREFIX$KIND_DEVICE:${info.id}"
        val roomId = info.room
        val roomName = roomId?.let { rooms[it] }
        val metadata = JSONObject().apply {
            put("yandex_kind", KIND_DEVICE)
            put("yandex_type", info.type)
            roomId?.let { put("yandex_room_id", it) }
            (roomName ?: roomId)?.let { put("yandex_room", it) }
            put("capabilities", info.capabilities)
            put("properties", info.properties)
            put("device_info", info.raw.optJSONObject("device_info") ?: JSONObject())
        }.toString()

        val config = existingConfig(existing).apply {
            put("yandex_device_id", info.id)
            put("yandex_kind", KIND_DEVICE)
            roomId?.let { put("yandex_room_id", it) }
            if (!roomId.isNullOrBlank()) {
                val current = optString("group").trim()
                val previousAuto = existingMetadata(existing).optString("yandex_room").trim()
                // Раньше в group попадал сырой room-id из user/info. Мигрируем
                // его в человекочитаемое имя, но не трогаем комнату,
                // назначенную пользователем вручную.
                val migrated = when {
                    current.isBlank() -> roomName ?: roomId
                    rooms[current] != null -> rooms[current]
                    current == roomId -> roomName ?: roomId
                    previousAuto.isNotBlank() && current == previousAuto -> roomName ?: roomId
                    else -> current
                }
                if (!migrated.isNullOrBlank()) put("group", migrated) else remove("group")
            }
        }

        return SmartHomeDevice(
            id = existing?.id ?: java.util.UUID.randomUUID().toString(),
            networkId = networkId,
            mac = key,
            ip = key,
            hostname = info.name,
            displayName = preferredDisplayName(existing, info.name, info.id, key),
            deviceType = deviceType(info.type, info.capabilities).name,
            protocol = DeviceProtocol.YANDEX.name,
            port = 0,
            capabilities = capabilityTypes(info.capabilities).toString(),
            present = true,
            firstSeen = existing?.firstSeen ?: now,
            lastSeen = now,
            vendor = "Yandex",
            metadata = metadata,
            deviceConfig = config.toString()
        )
    }

    fun toScenario(
        scenario: YandexScenarioInfo,
        networkId: String,
        existing: SmartHomeDevice?,
        now: Long = System.currentTimeMillis()
    ): SmartHomeDevice {
        val key = "$KEY_PREFIX$KIND_SCENARIO:${scenario.id}"
        val metadata = JSONObject().apply {
            put("yandex_kind", KIND_SCENARIO)
            put("yandex_scenario_id", scenario.id)
            put("is_active", scenario.isActive)
            put("capabilities", JSONArray().put("scenario"))
        }.toString()
        val config = existingConfig(existing).apply {
            put("yandex_scenario_id", scenario.id)
            put("yandex_kind", KIND_SCENARIO)
        }

        return SmartHomeDevice(
            id = existing?.id ?: java.util.UUID.randomUUID().toString(),
            networkId = networkId,
            mac = key,
            ip = key,
            hostname = scenario.name,
            displayName = preferredDisplayName(existing, scenario.name, scenario.id, key),
            deviceType = DeviceType.OTHER.name,
            protocol = DeviceProtocol.YANDEX.name,
            port = 0,
            capabilities = JSONArray().put("scenario").toString(),
            present = true,
            firstSeen = existing?.firstSeen ?: now,
            lastSeen = now,
            vendor = "Yandex",
            metadata = metadata,
            deviceConfig = config.toString()
        )
    }

    fun toGroup(
        group: YandexGroupInfo,
        networkId: String,
        existing: SmartHomeDevice?,
        now: Long = System.currentTimeMillis()
    ): SmartHomeDevice {
        val key = "$KEY_PREFIX$KIND_GROUP:${group.id}"
        val metadata = JSONObject().apply {
            put("yandex_kind", KIND_GROUP)
            put("yandex_group_id", group.id)
            put("capabilities", JSONArray().put("on_off"))
        }.toString()
        val config = existingConfig(existing).apply {
            put("yandex_group_id", group.id)
            put("yandex_kind", KIND_GROUP)
        }

        return SmartHomeDevice(
            id = existing?.id ?: java.util.UUID.randomUUID().toString(),
            networkId = networkId,
            mac = key,
            ip = key,
            hostname = group.name,
            displayName = preferredDisplayName(existing, group.name, group.id, key),
            deviceType = DeviceType.OTHER.name,
            protocol = DeviceProtocol.YANDEX.name,
            port = 0,
            capabilities = JSONArray().put("on_off").toString(),
            present = true,
            firstSeen = existing?.firstSeen ?: now,
            lastSeen = now,
            vendor = "Yandex",
            metadata = metadata,
            deviceConfig = config.toString()
        )
    }

    fun kindOf(device: SmartHomeDevice): String? = runCatching {
        JSONObject(device.metadata).optString("yandex_kind").takeIf { it.isNotBlank() }
            ?: JSONObject(device.deviceConfig).optString("yandex_kind").takeIf { it.isNotBlank() }
    }.getOrNull()

    fun yandexIdOf(device: SmartHomeDevice): String? {
        val key = device.ip.removePrefix(KEY_PREFIX)
        val parts = key.split(":", limit = 2)
        if (parts.size == 2) return parts[1]
        return runCatching {
            val meta = JSONObject(device.metadata)
            meta.optString("yandex_device_id").takeIf { it.isNotBlank() }
                ?: meta.optString("yandex_scenario_id").takeIf { it.isNotBlank() }
                ?: meta.optString("yandex_group_id").takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun existingConfig(device: SmartHomeDevice?): JSONObject = runCatching {
        JSONObject(device?.deviceConfig?.ifBlank { "{}" } ?: "{}")
    }.getOrDefault(JSONObject())

    private fun existingMetadata(device: SmartHomeDevice?): JSONObject = runCatching {
        JSONObject(device?.metadata?.ifBlank { "{}" } ?: "{}")
    }.getOrDefault(JSONObject())

    /**
     * Сохраняет пользовательское имя, но заменяет технические заглушки
     * (id сценария, synthetic key) на свежее имя из Yandex API. Это лечит
     * записи, сохранённые ранними сборками.
     */
    private fun preferredDisplayName(
        existing: SmartHomeDevice?,
        fresh: String,
        vararg technicalIds: String
    ): String {
        val current = existing?.displayName?.trim().orEmpty()
        val isTechnical = current.isBlank() ||
            current.startsWith(KEY_PREFIX) ||
            technicalIds.any { current.equals(it, ignoreCase = true) }
        return when {
            isTechnical && fresh.isNotBlank() -> fresh
            current.isNotBlank() -> current
            else -> fresh
        }
    }

    private fun capabilityTypes(capabilities: JSONArray): JSONArray {
        val result = JSONArray()
        capabilities.forEachObject { cap ->
            val type = cap.optString("type", "")
            if (type.isNotBlank()) result.put(type.removePrefix("devices.capabilities."))
        }
        return result
    }

    private fun deviceType(type: String, capabilities: JSONArray): DeviceType {
        val t = type.lowercase()
        return when {
            t.contains("humidifier") -> DeviceType.HUMIDIFIER
            t.contains("vacuum") -> DeviceType.VACUUM
            t.contains("light") -> DeviceType.LIGHT
            t.contains("media_device") || t.contains(".tv") -> DeviceType.TV
            t.contains("smart_speaker") || t.contains("speaker") -> DeviceType.SPEAKER
            t.contains("sensor") -> DeviceType.OTHER
            t.contains("hub") -> DeviceType.OTHER
            capabilities.hasType("devices.capabilities.color_setting") -> DeviceType.LIGHT
            else -> DeviceType.OTHER
        }
    }

    private fun JSONArray.hasType(type: String): Boolean {
        forEachObject { cap -> if (cap.optString("type") == type) return true }
        return false
    }
}

/** Безопасные итераторы по org.json без null-массивов и исключений. */
inline fun JSONArray.forEachObject(block: (JSONObject) -> Unit) {
    for (i in 0 until length()) {
        optJSONObject(i)?.let(block)
    }
}

inline fun <T> JSONArray?.mapObjects(block: (JSONObject) -> T): List<T> {
    if (this == null) return emptyList()
    val result = ArrayList<T>(length())
    for (i in 0 until length()) {
        optJSONObject(i)?.let { result.add(block(it)) }
    }
    return result
}
