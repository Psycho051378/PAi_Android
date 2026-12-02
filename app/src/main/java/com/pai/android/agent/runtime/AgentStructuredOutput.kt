package com.pai.android.agent.runtime

import com.google.gson.JsonParser

/**
 * Конверт ответа модели: тип результата заявляется явно, а не угадывается
 * по тому, начинается ли текст с `from` или `def`.
 */
data class StructuredOutput(
    val kind: OutputKind,
    val content: String,
    val language: String? = null
)

object AgentStructuredOutput {

    fun instruction(expected: OutputKind): String = when (expected) {
        OutputKind.TEXT ->
            "Формат ответа — ТОЛЬКО JSON без markdown вокруг:\n" +
                "{\"kind\":\"text\",\"content\":\"готовый ответ пользователю\"}\n" +
                "В content верни готовый текст, а не исходный код и не скрипт."
        OutputKind.CODE ->
            "Формат ответа — ТОЛЬКО JSON без markdown вокруг:\n" +
                "{\"kind\":\"code\",\"language\":\"python\",\"content\":\"полный исходный код\"}\n" +
                "В content верни полный рабочий код без пояснений."
        OutputKind.FILE ->
            "Формат ответа — ТОЛЬКО JSON без markdown вокруг:\n" +
                "{\"kind\":\"file\",\"content\":\"путь к созданному файлу\"}"
        OutputKind.JSON ->
            "Формат ответа — ТОЛЬКО JSON без markdown вокруг:\n" +
                "{\"kind\":\"json\",\"content\":\"{...}\"}"
        OutputKind.ANY -> ""
    }

    /**
     * Возвращает конверт, если модель его прислала. Обычный текст или
     * JSON-отчёт без kind возвращают null — вызывающий код решает, что это.
     */
    fun parse(raw: String): StructuredOutput? {
        val trimmed = raw.trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val candidate = trimmed.substring(start, end + 1)
        val obj = runCatching { JsonParser.parseString(candidate).asJsonObject }.getOrNull()
            ?: return null
        val kindValue = runCatching {
            obj.get("kind")?.takeIf { it.isJsonPrimitive }?.asString
        }.getOrNull()
        val kind = OutputKind.from(kindValue)
        if (kind == OutputKind.ANY) return null
        val content = runCatching {
            obj.get("content")?.takeIf { it.isJsonPrimitive }?.asString
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val language = runCatching {
            obj.get("language")?.takeIf { it.isJsonPrimitive }?.asString
        }.getOrNull()
        return StructuredOutput(kind, content, language)
    }
}
