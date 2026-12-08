package com.pai.android.agent.mcp

import com.google.gson.Gson

/**
 * Приводит аргументы планировщика к типам из JSON Schema MCP-инструмента.
 *
 * Языковые модели иногда присылают массив как JSON-строку или один объект
 * вместо массива. Для инструментов вроде hf_fs это приводит к ошибке
 * "expected array, received string". Здесь строка разбирается в массив,
 * один объект оборачивается в массив, числа/булевы значения приводятся
 * к нужному типу.
 */
object McpArgumentCoercer {

    private val gson = Gson()

    fun coerce(schemaJson: String, args: Map<String, Any>): Map<String, Any> {
        if (schemaJson.isBlank() || args.isEmpty()) return args
        val schema = parse(schemaJson) ?: return args
        val properties = schema["properties"] as? Map<*, *> ?: return args
        val result = linkedMapOf<String, Any>()
        for ((key, value) in args) {
            val propertySchema = properties[key] as? Map<*, *>
            if (propertySchema == null) {
                result[key] = value
            } else {
                coerceValue(propertySchema, value)?.let { result[key] = it }
            }
        }
        return result
    }

    private fun coerceValue(schema: Map<*, *>, value: Any?): Any? {
        if (value == null) return null
        val effective = effectiveSchema(schema)
        val rawType = effective["type"]
        val type = when (rawType) {
            is List<*> -> rawType.firstOrNull { it != null && it.toString() != "null" }?.toString()
            else -> rawType?.toString()
        } ?: return value
        return when (type) {
            "array" -> coerceArray(effective, value)
            "object" -> coerceObject(effective, value)
            "integer" -> when (value) {
                is Number -> value.toInt()
                is String -> value.trim().toIntOrNull() ?: value
                else -> value
            }
            "number" -> when (value) {
                is Number -> value.toDouble()
                is String -> value.trim().toDoubleOrNull() ?: value
                else -> value
            }
            "boolean" -> when (value) {
                is Boolean -> value
                is String -> when (value.trim().lowercase()) {
                    "true", "1", "yes", "да" -> true
                    "false", "0", "no", "нет" -> false
                    else -> value
                }
                else -> value
            }
            "string" -> value.toString()
            else -> value
        }
    }

    private fun coerceArray(schema: Map<*, *>, value: Any): Any {
        val itemSchema = schema["items"] as? Map<*, *>
        val list: List<*> = when (value) {
            is List<*> -> value
            is String -> {
                val trimmed = value.trim()
                if (trimmed.startsWith("[")) {
                    runCatching {
                        gson.fromJson(trimmed, List::class.java) as? List<*>
                    }.getOrNull() ?: listOf(value)
                } else {
                    listOf(value)
                }
            }
            is Map<*, *> -> listOf(value)
            else -> listOf(value)
        }
        return list.mapNotNull { item ->
            if (itemSchema == null) item else coerceValue(itemSchema, item)
        }
    }

    private fun coerceObject(schema: Map<*, *>, value: Any): Any {
        val map: Map<*, *> = when (value) {
            is Map<*, *> -> value
            is String -> {
                val trimmed = value.trim()
                if (!trimmed.startsWith("{")) return value
                runCatching {
                    gson.fromJson(trimmed, Map::class.java) as? Map<*, *>
                }.getOrNull() ?: return value
            }
            else -> return value
        }
        val properties = schema["properties"] as? Map<*, *>
        val result = linkedMapOf<String, Any>()
        for ((rawKey, rawValue) in map) {
            val key = rawKey?.toString() ?: continue
            val propertySchema = properties?.get(key) as? Map<*, *>
            val coerced = if (propertySchema == null) rawValue else coerceValue(propertySchema, rawValue)
            if (coerced != null) result[key] = coerced
        }
        return result
    }

    private fun effectiveSchema(schema: Map<*, *>): Map<*, *> {
        if (schema["type"] != null) return schema
        val variants = (schema["oneOf"] ?: schema["anyOf"]) as? List<*>
        return variants
            ?.firstOrNull { it is Map<*, *> && it["type"] != null } as? Map<*, *>
            ?: schema
    }

    private fun parse(json: String): Map<*, *>? = runCatching {
        gson.fromJson(json, Map::class.java) as? Map<*, *>
    }.getOrNull()
}
