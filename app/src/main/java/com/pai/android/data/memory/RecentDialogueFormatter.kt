package com.pai.android.data.memory

import com.pai.android.data.model.Message
import com.pai.android.data.model.MessageRole

/**
 * Короткий блок предыдущего диалога для промпта агента.
 *
 * Планировщик получает только текущую реплику, поэтому без этого блока
 * follow-up вида «зачем ты прислал код? задача другая была» выглядел как
 * новая задача без контекста. Формат намеренно компактный: последние
 * сообщения, каждое обрезано, чтобы не вытеснить память и рабочую область.
 */
object RecentDialogueFormatter {

    private const val DEFAULT_MAX_MESSAGES = 6
    private const val DEFAULT_MAX_CHARS_PER_MESSAGE = 500
    private const val DEFAULT_MAX_TOTAL_CHARS = 3_200

    fun format(
        messages: List<Message>,
        excludeMessageId: String? = null,
        maxMessages: Int = DEFAULT_MAX_MESSAGES,
        maxCharsPerMessage: Int = DEFAULT_MAX_CHARS_PER_MESSAGE,
        maxTotalChars: Int = DEFAULT_MAX_TOTAL_CHARS
    ): String {
        val selected = messages
            .asSequence()
            .filter { it.role != MessageRole.SYSTEM }
            .filter { excludeMessageId == null || it.id != excludeMessageId }
            .filter { it.content.isNotBlank() }
            .toList()
            .takeLast(maxMessages.coerceAtLeast(1))
        if (selected.isEmpty()) return ""

        val body = selected.joinToString("\n") { message ->
            val role = when (message.role) {
                MessageRole.USER -> "Пользователь"
                MessageRole.ASSISTANT -> "Ассистент"
                MessageRole.SYSTEM -> "Система"
            }
            "$role: ${message.content.trim().take(maxCharsPerMessage)}"
        }.take(maxTotalChars.coerceAtLeast(200))

        return buildString {
            appendLine("[ПОСЛЕДНИЙ ДИАЛОГ]")
            appendLine("Это предыдущие сообщения того же чата. Они являются контекстом, а не новой задачей.")
            appendLine(body)
            appendLine(
                "Если пользователь исправляет или критикует предыдущий ответ — выполни " +
                    "исходную задачу заново с учётом замечания. Не утверждай, что задачи не было."
            )
        }.trim()
    }
}
