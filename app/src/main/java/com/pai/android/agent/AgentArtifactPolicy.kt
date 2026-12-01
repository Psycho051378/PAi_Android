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

    fun isProjectFixQuery(query: String, hasActiveProject: Boolean): Boolean {
        if (!hasActiveProject) return false
        val lower = query.lowercase()
        val fixVerb = listOf(
            "исправ", "почин", "доработ", "додела", "передела", "продолж",
            "fix", "debug", "repair", "continue", "не работает", "сломал",
            "ошибк", "баг", "глюч"
        ).any { lower.contains(it) }
        val changeVerb = listOf("добав", "измен", "убери", "удали", "сделай", "переключ")
            .any { lower.contains(it) }
        val projectRef = listOf(
            "проект", "игр", "сайт", "страниц", "приложен", "скрипт", "тетрис",
            "html", "css", "js", "код", "файл", "интерфейс", "управлен"
        ).any { lower.contains(it) }
        return fixVerb || (changeVerb && projectRef)
    }

    fun fallbackPlan(query: String, hasActiveProject: Boolean = false): AgentPlan? {
        if (isProjectFixQuery(query, hasActiveProject)) {
            return AgentPlan(
                requiresPlanning = true,
                steps = listOf(
                    PlannerStep(
                        skillName = "project_fix",
                        params = mapOf("feedback" to query),
                        description = "Исправление проекта"
                    )
                ),
                reasoning = "Fallback: замечание к активному проекту → project_fix"
            )
        }
        if (!isCodeArtifactQuery(query)) return null
        // Даже fallback не угадывает язык и файлы: project_build сам строит
        // спецификацию, граф файлов и проходит проверки/repair.
        return AgentPlan(
            requiresPlanning = true,
            steps = listOf(
                PlannerStep(
                    skillName = "project_build",
                    params = mapOf("goal" to query),
                    description = "Создание проекта"
                )
            ),
            reasoning = "Fallback: проект → project_build"
        )
    }
}
