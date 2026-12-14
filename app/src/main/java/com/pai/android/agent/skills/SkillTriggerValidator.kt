package com.pai.android.agent.skills

/**
 * Проверка триггеров самосозданного навыка.
 *
 * Триггер должен быть достаточно конкретным словом или короткой фразой.
 * Служебные слова («навык», «создай»), имена встроенных навыков и слишком
 * короткие строки отбрасываются, иначе forged-навык начнёт перехватывать
 * чужие запросы.
 */
object SkillTriggerValidator {

    data class Result(
        val triggers: List<String>,
        val rejected: List<String> = emptyList(),
        val error: String? = null
    )

    private const val MIN_LENGTH = 3
    private const val MAX_LENGTH = 40
    private const val MAX_TRIGGERS = 8

    private val STOP_WORDS = setOf(
        "навык", "навыки", "навыков", "skill", "skills", "создай", "сделай",
        "напиши", "создать", "сделать", "написать", "create", "make", "new",
        "помощь", "help", "пожалуйста", "please", "для", "что", "как", "это",
        "the", "and", "with", "that", "this", "from", "какой", "какая",
        "какие", "может", "нужно", "хочу", "want", "need", "using", "use",
        "узнать", "узнай", "покажи", "показать", "скажи", "сказать", "дай",
        "получить", "найти", "поиск", "get", "show", "find", "tell", "give",
        "query", "запрос"
    )

    /** Имена встроенных навыков: external-навык не должен их затенять. */
    private val RESERVED = setOf(
        "weather", "web_search", "web_fetch", "file_system", "open_file",
        "app_launch", "document_analysis", "project_analyzer", "notification",
        "email", "office", "diagram", "calendar", "geo", "contacts", "sms",
        "call", "clipboard", "task_scheduler", "alarm", "location", "maps",
        "memory", "rag", "home", "app_help", "ai_chat", "project_build",
        "project_fix", "project_test", "deep_research", "device_ui", "browser",
        "automation", "delegate", "vision", "skill_forge", "python",
        "notif_listener", "get_context", "device_sensors"
    )

    fun validate(rawTriggers: List<String>, goal: String): Result {
        val triggers = mutableListOf<String>()
        val rejected = mutableListOf<String>()
        for (raw in rawTriggers) {
            val value = normalize(raw)
            if (isValid(value)) {
                if (triggers.none { it.equals(value, ignoreCase = true) }) {
                    triggers.add(value)
                }
            } else if (raw.isNotBlank()) {
                rejected.add(raw.trim())
            }
        }
        if (triggers.isEmpty()) {
            val fallback = fallbackFromGoal(goal)
            triggers.addAll(fallback)
        }
        val limited = triggers.take(MAX_TRIGGERS)
        return Result(
            triggers = limited,
            rejected = rejected,
            error = if (limited.isEmpty()) {
                "Не удалось получить безопасные триггеры: все слова служебные или совпадают со встроенными навыками"
            } else null
        )
    }

    fun isValid(trigger: String): Boolean {
        val value = trigger.trim()
        if (value.length !in MIN_LENGTH..MAX_LENGTH) return false
        if (!value.any { it.isLetter() }) return false
        if (value.any { it == '\n' || it == '\r' }) return false
        val lower = value.lowercase()
        if (lower in STOP_WORDS) return false
        if (lower in RESERVED) return false
        return true
    }

    private fun normalize(raw: String): String =
        raw.trim()
            .removeSurrounding("\"")
            .removeSurrounding("'")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun fallbackFromGoal(goal: String): List<String> =
        goal.lowercase()
            .split(Regex("[^\\p{L}\\p{N}_]+"))
            .map { it.trim() }
            .filter { it.length >= 4 && it !in STOP_WORDS && it !in RESERVED }
            .distinct()
            .take(5)
}
