package com.pai.android.agent

import com.pai.android.data.network.model.NativeToolDefinition

/**
 * Провайдеры (DeepSeek/OpenAI) принимают только ASCII-имена функций
 * `[A-Za-z0-9_-]{1,64}`. Внешний навык с кириллицей, точкой или пробелом
 * в id ломал весь запрос: HTTP 400 "Invalid tools[N].function.name".
 */
object ToolNamePolicy {

    private val VALID = Regex("^[A-Za-z0-9_-]{1,64}$")

    fun isValid(name: String): Boolean = VALID.matches(name)

    fun validTools(tools: List<NativeToolDefinition>?): List<NativeToolDefinition>? {
        if (tools == null) return null
        val valid = tools.filter { isValid(it.function.name) }
        if (valid.size != tools.size) {
            val skipped = tools.map { it.function.name }.filterNot(::isValid)
            println("⚠️ ToolNamePolicy: skipping invalid provider tool names: $skipped")
        }
        return valid
    }
}
