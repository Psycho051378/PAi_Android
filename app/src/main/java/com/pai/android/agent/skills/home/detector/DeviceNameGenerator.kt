package com.pai.android.agent.skills.home.detector

import com.pai.android.data.model.DeviceType
import com.pai.android.data.model.SmartHomeDevice
import org.json.JSONObject

/**
 * Генератор понятных имён для устройств.
 *
 * Режимы:
 * 1. LLM-генерация — если есть метаданные (hostname, HTTP title, mDNS friendly name, vendor).
 *    Формирует осмысленное имя: "Лампа на кухне", "Пылесос Roborock S7", "Выключатель в коридоре"
 * 2. Fallback — локальные имена: "Лампа 1", "Пылесос 1" (если LLM недоступна
 *    или недостаточно метаданных)
 */
object DeviceNameGenerator {

    /**
     * Префиксы для каждого типа устройства (fallback).
     */
    private val typePrefixes: Map<String, String> = mapOf(
        DeviceType.LIGHT.name to "Лампа",
        DeviceType.VACUUM.name to "Пылесос",
        DeviceType.HUMIDIFIER.name to "Увлажнитель",
        DeviceType.SPEAKER.name to "Колонка",
        DeviceType.TV.name to "Телевизор",
        DeviceType.ESP_DEVICE.name to "ESP",
        DeviceType.ROUTER.name to "Роутер",
        DeviceType.COMPUTER.name to "ПК",
        DeviceType.PHONE.name to "Телефон",
        DeviceType.WEARABLE.name to "Гаджет",
        DeviceType.OTHER.name to "Устройство"
    )

    /** Старые английские префиксы нужны, чтобы не переименовывать уже сохранённые устройства. */
    private val legacyPrefixes = setOf(
        "Lamp", "Vacuum", "Humidifier", "Speaker", "TV", "ESP",
        "Router", "PC", "Phone", "Wearable", "Device"
    )

    /**
     * Сгенерировать имя для нового устройства.
     * Использует LLM при наличии метаданных, иначе — fallback.
     *
     * @param deviceType тип устройства (DeviceType.name)
     * @param existingDevices все уже известные устройства (для подсчёта индекса)
     * @param metadata JSON-строка с метаданными (hostname, HTTP title, mDNS, vendor...)
     * @param llmCall suspend-функция для вызова LLM: prompt → response. Если null — сразу fallback
     * @return сгенерированное имя
     */
    suspend fun generateName(
        deviceType: String,
        existingDevices: List<SmartHomeDevice> = emptyList(),
        metadata: String = "{}",
        llmCall: (suspend (String) -> String?)? = null
    ): String {
        // Сначала локально: mDNS/HTTP/hostname часто уже дают понятное имя,
        // и его не нужно отправлять в облако.
        localName(metadata)?.let { candidate ->
            val unique = uniqueName(candidate, existingDevices)
            if (unique != null) return unique
        }

        // Пробуем LLM-генерацию, если локального имени не хватило.
        if (llmCall != null) {
            val meta = try {
                if (metadata.isNotBlank()) JSONObject(metadata) else JSONObject()
            } catch (e: Exception) {
                JSONObject()
            }
            val hasMeta = listOf(
                meta.optString("httpTitle", ""),
                meta.optString("httpFingerprint", ""),
                meta.optString("udpFingerprint", ""),
                meta.optString("mdnsFriendlyName", ""),
                meta.optString("mdnsHostname", ""),
                meta.optString("httpServer", "")
            ).any { it.isNotBlank() }

            if (hasMeta) {
                val llmName = generateNameViaLLM(deviceType, meta, llmCall)
                if (llmName != null && llmName.isNotBlank()) {
                    // Проверяем, что имя уникально
                    val isUnique = existingDevices.none {
                        it.displayName.equals(llmName, ignoreCase = true)
                    }
                    if (isUnique) return llmName
                    // Если не уникально — добавляем номер
                    val suffix = existingDevices.count {
                        it.displayName.startsWith(llmName, ignoreCase = true)
                    } + 1
                    return "$llmName $suffix"
                }
            }
        }

        // Fallback: "Лампа 3", "Пылесос 1"
        return generateFallbackName(deviceType, existingDevices)
    }

    private fun localName(metadata: String): String? {
        if (metadata.isBlank()) return null
        return runCatching {
            val meta = JSONObject(metadata)
            listOf(
                meta.optString("mdnsFriendlyName"),
                meta.optString("deviceName"),
                meta.optString("httpTitle"),
                meta.optString("mdnsHostname"),
                meta.optString("hostname")
            ).asSequence()
                .map { it.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim() }
                .filter { it.length in 2..40 }
                .filterNot { it.contains("http", ignoreCase = true) }
                .filterNot { it.contains("forbidden", ignoreCase = true) || it.contains("not found", ignoreCase = true) }
                .filterNot { it.startsWith("index of", ignoreCase = true) }
                .filterNot { it.equals("home", ignoreCase = true) || it.equals("login", ignoreCase = true) }
                .filterNot { it.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}")) }
                .firstOrNull()
        }.getOrNull()
    }

    private fun uniqueName(candidate: String, existingDevices: List<SmartHomeDevice>): String? {
        if (existingDevices.none { it.displayName.equals(candidate, ignoreCase = true) }) {
            return candidate
        }
        val suffix = existingDevices.count {
            it.displayName.startsWith(candidate, ignoreCase = true)
        } + 1
        return "$candidate $suffix"
    }

    /**
     * Сгенерировать имя через LLM по метаданным.
     */
    private suspend fun generateNameViaLLM(
        deviceType: String,
        meta: JSONObject,
        llmCall: suspend (String) -> String?
    ): String? {
        val typeLabel = DeviceType.fromString(deviceType).displayName

        val prompt = buildString {
            appendLine("Ты — генератор имён для устройств умного дома.")
            appendLine("По метаданным устройства придумай короткое понятное имя (2-5 слов, на русском).")
            appendLine()
            appendLine("Тип устройства: $typeLabel")
            appendLine()
            appendLine("Метаданные:")
            for (key in meta.keys()) {
                val value = meta.optString(key, "")
                if (value.isNotBlank()) {
                    appendLine("  $key: $value")
                }
            }
            appendLine()
            appendLine("Правила:")
            appendLine("- Коротко: 'Лампа в зале', 'Пылесос Roborock', 'Выключатель', 'Увлажнитель'")
            appendLine("- Не используй смайлики, скобки, кавычки")
            appendLine("- Если метаданные указывают на конкретную модель — используй её")
            appendLine("- Ответь ТОЛЬКО именем, без пояснений")
        }

        return try {
            val response = llmCall(prompt)
            if (response != null) {
                // Очищаем ответ от лишнего
                response.trim()
                    .removePrefix("\"")
                    .removeSuffix("\"")
                    .removePrefix("'")
                    .removeSuffix("'")
                    .take(50)
                    .ifBlank { null }
            } else null
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Fallback-генерация: "Lamp 3", "Vacuum 1".
     */
    private fun generateFallbackName(
        deviceType: String,
        existingDevices: List<SmartHomeDevice>
    ): String {
        val prefix = typePrefixes[deviceType] ?: "Device"
        val count = existingDevices.count {
            it.deviceType == deviceType && it.displayName.startsWith(prefix)
        }
        return "$prefix ${count + 1}"
    }

    /**
     * Сгенерировать имена для списка устройств без displayName.
     */
    suspend fun generateMissingNames(
        devices: List<SmartHomeDevice>,
        llmCall: (suspend (String) -> String?)? = null
    ): List<SmartHomeDevice> {
        val nameCounts = mutableMapOf<String, Int>()
        val result = mutableListOf<SmartHomeDevice>()

        // Сначала считаем уже именованные
        for (device in devices) {
            if (device.displayName.isNotBlank()) {
                val prefix = typePrefixes[device.deviceType] ?: "Device"
                if (device.displayName.startsWith(prefix)) {
                    val num = device.displayName.removePrefix(prefix).trim().toIntOrNull()
                    if (num != null && num > (nameCounts[device.deviceType] ?: 0)) {
                        nameCounts[device.deviceType] = num
                    }
                }
            }
        }

        // Заполняем пропуски
        for (device in devices) {
            if (device.displayName.isNotBlank()) {
                result.add(device)
            } else {
                val name = generateName(
                    deviceType = device.deviceType,
                    existingDevices = devices.filter { it.mac != device.mac },
                    metadata = device.metadata,
                    llmCall = llmCall
                )
                if (name.isBlank() || isAutoGenerated(name)) {
                    // Если LLM не дала имя или дала сгенерированное — используем нумерацию
                    val currentCount = nameCounts[device.deviceType] ?: 0
                    val newCount = currentCount + 1
                    nameCounts[device.deviceType] = newCount
                    val prefix = typePrefixes[device.deviceType] ?: "Device"
                    result.add(device.copy(displayName = "$prefix $newCount"))
                } else {
                    result.add(device.copy(displayName = name))
                }
            }
        }

        return result
    }

    /**
     * Проверить, является ли имя автогенерированным (содержит базовый префикс + номер).
     */
    fun isAutoGenerated(displayName: String): Boolean {
        return (typePrefixes.values + legacyPrefixes).any { prefix ->
            displayName.startsWith(prefix) && displayName.drop(prefix.length).trim().toIntOrNull() != null
        }
    }
}
