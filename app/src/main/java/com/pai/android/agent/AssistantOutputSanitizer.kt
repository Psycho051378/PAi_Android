package com.pai.android.agent

/**
 * Убирает из ответа модели служебные tool-call разметки, которые некоторые
 * провайдеры кладут прямо в `content` вместо поля `tool_calls`.
 *
 * Это не парсер инструментов: такие вызовы не исполняются. Задача санитайзера —
 * не показывать пользователю DSML/XML-теги и код инструмента как «ответ».
 */
object AssistantOutputSanitizer {

    /** Маркер DSML-тега, в том числе с пробелами: `< | | DSML | | ...>`. */
    private val DSML_TAG_START = Regex(
        "(?is)<\\s*(?:\\|\\s*)+DSML\\s*(?:\\|\\s*)+"
    )

    private val DSML_TAG = Regex(
        "(?is)</?\\s*(?:\\|\\s*)+DSML\\s*(?:\\|\\s*)+[^>]*>"
    )

    private val DSML_CALLS_CLOSE = Regex(
        "(?is)(?:</\\s*(?:\\|\\s*)+DSML\\s*(?:\\|\\s*)+" +
            "|<\\s*(?:\\|\\s*)+DSML\\s*(?:\\|\\s*)+/)" +
            "\\s*(?:tool_calls|calls)\\s*>"
    )

    private val CONTROL_TOKEN = Regex(
        "(?is)<\\s*\\|\\s*(?:DSML|tool_calls|begin_of_sentence|end_of_sentence|" +
            "im_start|im_end|endoftext)\\b[^>]*\\|?\\s*>"
    )

    fun hasToolMarkup(text: String): Boolean =
        text.contains("DSML", ignoreCase = true) ||
            text.contains("<|tool_calls", ignoreCase = true) ||
            text.contains("<|invoke", ignoreCase = true)

    /**
     * Удаляет DSML-блок вместе с вложенным кодом. Текст до и после блока
     * сохраняется. Если закрывающего тега нет, всё после начала вызова
     * отбрасывается: лучше короткий ответ, чем утечка кода.
     */
    fun sanitize(text: String): String {
        if (text.isBlank()) return ""
        if (!hasToolMarkup(text)) return text.trim()

        var result = text
        var guard = 0
        while (guard++ < 8) {
            val first = DSML_TAG_START.find(result) ?: break
            val before = result.substring(0, first.range.first)
            val tail = result.substring(first.range.first)
            val close = DSML_CALLS_CLOSE.findAll(tail).lastOrNull()
            result = if (close != null) {
                before + tail.substring(close.range.last + 1)
            } else {
                // Незакрытый вызов обычно означает обрезанный ответ.
                before
            }
        }

        result = DSML_TAG.replace(result, "")
        result = CONTROL_TOKEN.replace(result, "")
        return result
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }
}
