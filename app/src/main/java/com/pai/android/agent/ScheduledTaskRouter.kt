package com.pai.android.agent

import java.util.Locale

/**
 * Решает, как исполнять запланированную задачу:
 *  - Home-команды — напрямую через HomeSkill;
 *  - текстовые резюме/напоминания — обычным ответом;
 *  - всё остальное (почта, файлы, календарь, приложения, проекты) —
 *    через supervised AgentTaskRunner, как обычный чат-запрос.
 */
object ScheduledTaskRouter {

    private val HOME_VERBS = listOf(
        "включ", "выключ", "погаси", "зажги", "запусти", "останови",
        "поставь", "измени", "открой", "закрой", "отправь", "верни",
        "turn on", "turn off", "switch on", "switch off"
    )

    private val HOME_NOUNS = listOf(
        "свет", "ламп", "люстр", "розетк", "пылесос", "увлажн",
        "кондиционер", "телевизор", "громкость", "сценар", "штор",
        "вентилятор", "устройств", "light", "lamp", "socket", "vacuum"
    )

    fun isHomeAction(query: String): Boolean {
        val q = query.lowercase(Locale("ru"))
        return HOME_VERBS.any { q.contains(it) } && HOME_NOUNS.any { q.contains(it) }
    }

    /**
     * Всё, что не является прямой Home-командой, идёт через native
     * AgentTaskRunner. Инструменты выбирает planner, а не списки слов.
     */
    fun shouldUseAgentRuntime(query: String): Boolean = !isHomeAction(query)
}
