package com.pai.android.agent.runtime

/**
 * Подставляет результаты прошлых шагов в параметры следующего:
 * {var}, {var.field}.
 */
object AgentVariableResolver {

    // Оба фигурных символа заданы через [..]: Android ICU строго разбирает
    // скобки, и неэкранированная закрывающая `}` валит статическую инициализацию.
    private val token = Regex("""[{]([A-Za-z_][A-Za-z0-9_]*)(?:\.([A-Za-z_][A-Za-z0-9_]*))?[}]""")

    @Suppress("UNCHECKED_CAST")
    fun resolve(
        params: Map<String, Any>,
        results: Map<String, String>
    ): Map<String, Any> = params.mapValues { (_, value) ->
        // Строки верхнего уровня остаются строками (совместимость со старыми
        // навыками), а вложенные Map/List сохраняют структуру и типы.
        when (value) {
            is String -> resolveValue(value, results)
            is Map<*, *>, is Iterable<*>, is Array<*> -> resolveNested(value, results)
            else -> value.toString()
        }
    } as Map<String, Any>

    private fun resolveNested(value: Any?, results: Map<String, String>): Any? = when (value) {
        is String -> resolveValue(value, results)
        is Map<*, *> -> value.entries.associate { (key, item) ->
            key.toString() to resolveNested(item, results)
        }
        is Iterable<*> -> value.map { resolveNested(it, results) }
        is Array<*> -> value.map { resolveNested(it, results) }
        else -> value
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
