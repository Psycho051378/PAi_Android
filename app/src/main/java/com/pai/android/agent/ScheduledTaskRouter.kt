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

    private val TEXT_MARKERS = listOf(
        "резюме", "итог", "сводк", "напомн", "поздрав", "пожела",
        "расскажи", "ответь", "скажи", "summary", "remind", "digest"
    )

    /**
     * Даже если задача похожа на «сводку», ей нужен интернет/инструменты:
     * новости, курсы, погода, поиск, отчёт файлом.
     */
    private val RUNTIME_MARKERS = listOf(
        "поиск", "найди", "найти", "интернет", "web", "search",
        "новост", "news", "курс", "погод", "цен", "акци", "свеж",
        "последн", "сравн", "исследован", "report", "отчёт", "отчет", "обзор"
    )

    fun isHomeAction(query: String): Boolean {
        val q = query.lowercase(Locale("ru"))
        return HOME_VERBS.any { q.contains(it) } && HOME_NOUNS.any { q.contains(it) }
    }

    /** Задача, которой не нужны инструменты: резюме, напоминание, текст. */
    fun isTextOnly(query: String): Boolean {
        val q = query.lowercase(Locale("ru"))
        // «Напомни выключить плиту» — напоминание, а не команда плите.
        // Поиск, новости, курсы, погода и отчёты идут через инструменты.
        if (RUNTIME_MARKERS.any { q.contains(it) }) return false
        return TEXT_MARKERS.any { q.contains(it) }
    }

    fun shouldUseAgentRuntime(query: String): Boolean =
        !isHomeAction(query) && !isTextOnly(query)
}
