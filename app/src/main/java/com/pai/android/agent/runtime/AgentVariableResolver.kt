package com.pai.android.agent.runtime

/**
 * Подставляет результаты прошлых шагов в параметры следующего:
 * {var}, {var.field}.
 */
object AgentVariableResolver {

    // Оба фигурных символа заданы через [..]: Android ICU строго разбирает
    // скобки, и неэкранированная закрывающая `}` валит статическую инициализацию.
    private val token = Regex("""[{]([A-Za-z_][A-Za-z0-9_]*)(?:\.([A-Za-z_][A-Za-z0-9_]*))?[}]""")

    fun resolve(
        params: Map<String, Any>,
        results: Map<String, String>
    ): Map<String, Any> = params.mapValues { (_, value) ->
        resolveValue(value.toString(), results)
    }

    fun resolveValue(value: String, results: Map<String, String>): String {
        return token.replace(value) { match ->
            val name = match.groupValues[1]
            val field = match.groupValues[2]
            val key = if (field.isBlank()) name else "$name.$field"
            results[key] ?: results[name] ?: match.value
        }
    }
}
