package com.pai.android.agent.skills

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Проверка параметров внешнего навыка по JSON Schema из манифеста.
 * Схема задаёт форму данных, а не смысл: значения всё равно проверяются
 * тестами и ревьюером.
 */
data class SkillParameterValidation(
    val ok: Boolean,
    val missing: List<String> = emptyList(),
    val invalid: List<String> = emptyList(),
    val error: String? = null
) {
    fun message(): String = buildString {
        if (missing.isNotEmpty()) append("не хватает: ").append(missing.joinToString(", "))
        if (invalid.isNotEmpty()) {
            if (isNotEmpty()) append("; ")
            append("неверные: ").append(invalid.joinToString(", "))
        }
        if (error != null) {
            if (isNotEmpty()) append("; ")
            append(error)
        }
    }.ifBlank { "параметры в порядке" }
}

object SkillParameterValidator {

    fun validateSchema(schema: String): String? {
        if (schema.isBlank()) return null
        val root = runCatching { JsonParser.parseString(schema).asJsonObject }.getOrNull()
            ?: return "схема параметров не является JSON-объектом"
        if (root.has("type") &&
            root.get("type")?.takeIf { !it.isJsonNull }?.asString != "object"
        ) {
            return "корневой type схемы должен быть object"
        }
        val properties = root.get("properties")
        if (properties != null && !properties.isJsonNull && !properties.isJsonObject) {
            return "properties должен быть объектом"
        }
        val required = root.get("required")
        if (required != null && !required.isJsonNull) {
            if (!required.isJsonArray) return "required должен быть массивом"
            val props = properties?.takeIf { it.isJsonObject }?.asJsonObject
            for (element in required.asJsonArray) {
                val name = element.takeIf { !it.isJsonNull }?.asString ?: continue
                if (props != null && !props.has(name)) {
                    return "required-поле '$name' отсутствует в properties"
                }
            }
        }
        return null
    }

    fun validate(schema: String, params: Map<String, Any?>): SkillParameterValidation {
        if (schema.isBlank()) return SkillParameterValidation(ok = true)
        val schemaError = validateSchema(schema)
        if (schemaError != null) {
            return SkillParameterValidation(ok = false, error = schemaError)
        }
        val root = JsonParser.parseString(schema).asJsonObject
        val properties = root.get("properties")
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
        val required = root.get("required")
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray
            ?.mapNotNull { it.takeIf { e -> !e.isJsonNull }?.asString }
            .orEmpty()

        val missing = required.filter { key ->
            !params.containsKey(key) || params[key] == null ||
                (params[key] is String && params[key].toString().isBlank())
        }
        val invalid = mutableListOf<String>()
        if (properties != null) {
            for ((key, specElement) in properties.entrySet()) {
                if (!params.containsKey(key)) continue
                val value = params[key] ?: continue
                val spec = specElement.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                if (!matchesType(spec, value)) invalid.add("$key (тип)")
                val enum = spec.get("enum")
                    ?.takeIf { it.isJsonArray }
                    ?.asJsonArray
                    ?.mapNotNull { it.takeIf { e -> !e.isJsonNull }?.asString }
                    .orEmpty()
                if (enum.isNotEmpty() && value.toString() !in enum) {
                    invalid.add("$key (значение '${value}' не из enum)")
                }
            }
        }
        return SkillParameterValidation(
            ok = missing.isEmpty() && invalid.isEmpty(),
            missing = missing,
            invalid = invalid
        )
    }

    private fun matchesType(spec: JsonObject, value: Any): Boolean {
        val type = spec.get("type")?.takeIf { !it.isJsonNull }?.asString ?: return true
        return when (type) {
            "string" -> value is String
            "number" -> value is Number || value.toString().toDoubleOrNull() != null
            "integer" -> value is Number || value.toString().toLongOrNull() != null
            "boolean" -> value is Boolean ||
                value.toString().lowercase() in setOf("true", "false")
            "array" -> value is List<*>
            "object" -> value is Map<*, *>
            "null" -> false
            else -> true
        }
    }
}
