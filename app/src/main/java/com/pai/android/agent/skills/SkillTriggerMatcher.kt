package com.pai.android.agent.skills

/**
 * Сопоставление триггеров внешнего навыка с запросом.
 *
 * Java `\b` считает словом только ASCII, поэтому `\bпогода\b` не находил
 * русское слово. Вместо границы слова используем Unicode-lookaround:
 * слева и справа не должно быть буквы или цифры. Подчёркивание считаем
 * разделителем, чтобы триггер находился в строках вида `skill_weather`.
 */
object SkillTriggerMatcher {

    fun matches(query: String, trigger: String): Boolean {
        val value = trigger.trim()
        if (value.isEmpty()) return false
        val pattern = "(?<![\\p{L}\\p{N}])" +
            Regex.escape(value) +
            "(?![\\p{L}\\p{N}])"
        return Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(query)
    }

    fun matchesAny(query: String, triggers: Collection<String>): Boolean =
        triggers.any { matches(query, it) }
}
