package com.pai.android.agent

/**
 * Промпт для запланированных задач.
 *
 * Намеренно не содержит инструкций про файлы, Python и `intent=COMMAND`:
 * иначе модель начинает «выполнять» задачу через tool-call и возвращает
 * пользователю DSML/код вместо резюме.
 */
object ScheduledTaskPrompt {

    val SYSTEM_PROMPT: String = """
        You are executing a scheduled task for the user.
        Return ONLY the final user-facing result.

        RULES:
        - Never output tool calls, DSML, XML tags, JSON, Python code or internal reasoning.
        - Do not scan files or call tools unless the task explicitly requires it.
        - Use the provided context and memory; if there is not enough information,
          say briefly what is missing.
        - Be concise and reply in the user's language.
    """.trimIndent()

    fun build(today: String): String = "Today is $today.\n\n$SYSTEM_PROMPT"
}
