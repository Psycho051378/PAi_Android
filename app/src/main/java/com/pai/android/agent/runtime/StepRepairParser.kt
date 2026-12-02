package com.pai.android.agent.runtime

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

data class StepRepair(
    val params: Map<String, Any>,
    val reason: String
)

/**
 * Разбор ответа manager-модели на запрос исправления параметров шага.
 * Используем Gson, чтобы парсер работал и в JVM-тестах (org.json там заглушка).
 */
object StepRepairParser {

    private val gson = Gson()
    private val mapType = object : TypeToken<Map<String, Any>>() {}.type

    fun parse(text: String): StepRepair? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val root: Map<String, Any> = runCatching {
            gson.fromJson<Map<String, Any>>(text.substring(start, end + 1), mapType)
        }.getOrNull() ?: return null
        if (root["retry"] == false) return null
        val rawParams = root["params"] as? Map<*, *> ?: return null
        val params = rawParams.entries.mapNotNull { (key, value) ->
            (key as? String)?.let { it to (value ?: return@mapNotNull null) }
        }.toMap()
        if (params.isEmpty()) return null
        return StepRepair(params, (root["reason"] as? String).orEmpty().take(500))
    }
}
