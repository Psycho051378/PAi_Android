package com.pai.android.agent

/**
 * Детерминированная политика для задач создания кодовых артефактов.
 * Такие задачи нельзя оставлять одним ai_chat-шагом: модель должна
 * сгенерировать полный код, а агент — сохранить его в файл.
 */
object AgentArtifactPolicy {

    fun isCodeArtifactQuery(query: String): Boolean {
        val lower = query.lowercase()
        val asksToCreate = listOf(
            "сделай", "создай", "напиши", "создание", "create", "make", "build", "generate"
        ).any { lower.contains(it) }
        val artifact = listOf(
            "html", "css", "javascript", "js", "игр", "game", "тетрис", "tetris",
            "сайт", "website", "страниц", "page", "скрипт", "script",
            "python", "kotlin", "java", "программ"
        ).any { lower.contains(it) }
        return asksToCreate && artifact
    }

    fun fallbackPlan(query: String): AgentPlan? {
        if (!isCodeArtifactQuery(query)) return null
        val lower = query.lowercase()
        val path = if (lower.contains("тетрис") || lower.contains("tetris")) {
            "generated/tetris.html"
        } else {
            "generated/index.html"
        }
        return AgentPlan(
            requiresPlanning = true,
            steps = listOf(
                PlannerStep(
                    skillName = "ai_chat",
                    params = mapOf(
                        "query" to """
                            Создай полноценный рабочий артефакт по запросу пользователя.
                            Верни ТОЛЬКО код без markdown-обёрток, пояснений и заглушек.
                            Весь HTML, CSS и JavaScript должны быть в одном файле.
                            Запрос: $query
                        """.trimIndent(),
                        "max_tokens" to 4096
                    ),
                    outputVariable = "generated_code",
                    description = "Генерация полного кода"
                ),
                PlannerStep(
                    skillName = "file_system",
                    params = mapOf(
                        "command" to "write_file",
                        "path" to path,
                        "content" to "{generated_code}"
                    ),
                    description = "Сохранение кода в $path"
                )
            ),
            reasoning = "Fallback: кодовый артефакт → генерация + запись файла"
        )
    }
}
