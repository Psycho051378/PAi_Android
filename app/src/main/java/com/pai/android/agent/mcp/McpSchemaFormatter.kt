package com.pai.android.agent.mcp

import com.google.gson.Gson

/**
 * Сжимает JSON Schema MCP-инструмента для промпта планировщика.
 *
 * Оставляет структуру (array/items/properties/required/enum), но убирает
 * служебные поля и длинные описания. Это важно для инструментов вроде hf_fs,
 * где operations — массив объектов, а не строка.
 */
object McpSchemaFormatter {

    private val gson = Gson()
    private val KEEP = setOf(
        "type", "properties", "items", "required", "enum", "minItems",
        "maxItems", "minimum", "maximum", "additionalProperties", "oneOf",
        "anyOf", "allOf", "default", "format", "pattern", "const"
    )

    fun compact(schemaJson: String, maxChars: Int = 1800): String {
        if (schemaJson.isBlank()) return "{}"
        val parsed = runCatching {
            gson.fromJson(schemaJson, Map::class.java) as? Map<*, *>
        }.getOrNull() ?: return schemaJson.take(maxChars)
        val compactJson = gson.toJson(compactMap(parsed, 0))
        return if (compactJson.length <= maxChars) {
            compactJson
        } else {
            compactJson.take(maxChars) + "…"
        }
    }

    private fun compactMap(source: Map<*, *>, depth: Int): Map<String, Any?> {
        val result = linkedMapOf<String, Any?>()
        for ((rawKey, rawValue) in source) {
            val key = rawKey?.toString() ?: continue
            if (key == "description") {
                result[key] = rawValue?.toString()?.take(140)
                continue
            }
            if (key == "properties") {
                result[key] = compactProperties(rawValue, depth + 1)
                continue
            }
            if (key !in KEEP) continue
            result[key] = compactValue(rawValue, depth + 1)
        }
        return result
    }

    private fun compactProperties(source: Any?, depth: Int): Any? {
        val map = source as? Map<*, *> ?: return source
        val result = linkedMapOf<String, Any?>()
        for ((rawKey, rawValue) in map) {
            val key = rawKey?.toString() ?: continue
            result[key] = compactValue(rawValue, depth + 1)
        }
        return result
    }

    private fun compactValue(value: Any?, depth: Int): Any? = when (value) {
        is Map<*, *> -> compactMap(value, depth)
        is List<*> -> value.take(40).map { compactValue(it, depth) }
        is String -> value.take(140)
        else -> value
    }
}
