package com.pai.android.agent.skills.home.device

/**
 * Приводит названия комнат к общей основе, чтобы «в коридоре» совпадало
 * с сохранённой комнатой «Коридор», «на кухне» — с «Кухня» и т.д.
 */
object RoomNameNormalizer {

    // Длинные окончания проверяются раньше коротких.
    private val ENDINGS = listOf(
        "ами", "ями", "ого", "его", "ому", "ему", "ыми", "ими",
        "ой", "ей", "ом", "ем", "ах", "ях", "ую", "юю",
        "ая", "яя", "ое", "ее", "ые", "ие",
        "ы", "и", "а", "я", "у", "ю", "е", "ь"
    )

    fun normalize(raw: String?): String {
        val value = raw
            ?.lowercase()
            ?.replace('ё', 'е')
            ?.trim()
            ?.replace(Regex("\\s+"), " ")
            ?.removePrefix("в ")
            ?.removePrefix("во ")
            ?.removePrefix("на ")
            .orEmpty()
        if (value.isBlank()) return ""
        for (ending in ENDINGS) {
            if (value.endsWith(ending) && value.length - ending.length >= 4) {
                return value.dropLast(ending.length)
            }
        }
        return value
    }
}
