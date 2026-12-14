package com.pai.android.agent.skills

/**
 * Выбирает запрос для внешнего навыка. Планировщик иногда копирует пример
 * или тестовый input из описания/манифеста вместо реального запроса
 * пользователя. В этом случае возвращаем исходный запрос задачи.
 */
object SkillQueryResolver {

    fun resolve(
        rawQuery: String,
        originalQuery: String,
        testInputs: List<String>,
        description: String = ""
    ): String {
        val raw = rawQuery.trim()
        val original = originalQuery.trim()
        if (raw.isBlank()) return original
        val copiedFromManifest = testInputs.any {
            it.trim().equals(raw, ignoreCase = true)
        } || (description.isNotBlank() && description.contains(raw, ignoreCase = true))
        if (original.isNotBlank() && copiedFromManifest) return original
        return raw
    }
}
