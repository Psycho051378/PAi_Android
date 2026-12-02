package com.pai.android.agent

/**
 * Проверка готового ответа: это текст для пользователя или исходник?
 *
 * Модель иногда игнорирует системный промпт и присылает Python/JS/HTML
 * вместо отчёта. Такой ответ нельзя показывать как результат не-кодовой
 * задачи, даже если он выглядит «полезным».
 */
object AgentAnswerQuality {

    private val codeLanguages = setOf(
        "python", "py", "javascript", "js", "html", "css", "java", "kotlin",
        "kt", "typescript", "ts", "bash", "sh", "sql", "xml", "json"
    )

    fun looksLikeCodeAnswer(text: String): Boolean {
        val trimmed = text.trimStart()
        if (trimmed.isBlank()) return false

        if (trimmed.startsWith("```")) {
            val language = trimmed.removePrefix("```")
                .lineSequence().firstOrNull()?.trim()?.lowercase().orEmpty()
            if (language !in setOf("markdown", "md", "text", "txt")) return true
        }
        if (trimmed.startsWith("#!") ||
            trimmed.startsWith("<!DOCTYPE", ignoreCase = true) ||
            trimmed.startsWith("<html", ignoreCase = true)
        ) {
            return true
        }

        val fenced = Regex(
            """```([A-Za-z0-9_+-]*)[ \t]*\r?\n(.*?)```""",
            RegexOption.DOT_MATCHES_ALL
        ).find(trimmed)
        if (fenced != null) {
            val language = fenced.groupValues[1].lowercase()
            val looksLikeCode = language in codeLanguages ||
                (language.isBlank() && fenced.value.length * 2 >= trimmed.length)
            if (looksLikeCode) return true
        }

        val firstLine = trimmed.lineSequence()
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            .orEmpty()
        return Regex(
            """^(def |class |import |from\s+\S+\s+import\s+|function |package |public\s+(class|interface)|fun\s+\w+\s*\()"""
        ).containsMatchIn(firstLine)
    }

    /** Ответ является кодом там, где пользователь просил обычный результат. */
    fun isCodeInsteadOfText(userQuery: String, answer: String): Boolean =
        !AgentPlanQuality.isCodeTask(userQuery) && looksLikeCodeAnswer(answer)
}
