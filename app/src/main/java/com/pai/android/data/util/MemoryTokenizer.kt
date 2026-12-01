package com.pai.android.data.util

import java.util.Locale

/**
 * Нормализация памяти для токен-индекса и поиска.
 * Работает с кириллицей и латиницей, без внешних зависимостей.
 */
object MemoryTokenizer {

    private val word = Regex("[\\p{L}\\p{N}_]+")

    private val stopWords = setOf(
        "это", "как", "что", "где", "когда", "почему", "зачем", "кто", "чей",
        "чем", "на", "в", "у", "с", "по", "о", "об", "от", "до", "из", "или",
        "и", "но", "а", "же", "ли", "бы", "то", "вот", "ну", "да", "нет", "не",
        "ни", "для", "при", "над", "под", "без", "про", "через", "так", "там",
        "тут", "меня", "мой", "моя", "мои", "мне", "тебя", "твой", "твоя",
        "the", "and", "for", "with", "that", "this", "from", "are", "was",
        "were", "you", "your", "have", "has", "not", "but", "what", "when",
        "where", "who", "how", "why", "can", "could", "would", "should"
    )

    fun tokens(text: String, maxTokens: Int = 48): List<String> {
        return word.findAll(text.lowercase(Locale.ROOT).replace('ё', 'е'))
            .map { it.value.trim('_') }
            .filter { it.length >= 2 && it !in stopWords }
            .distinct()
            .take(maxTokens)
            .toList()
    }

    fun normalizeQuery(text: String): String = tokens(text, maxTokens = 24).joinToString(" ")

    fun isTemporalQuery(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        val markers = listOf(
            "вчера", "сегодня", "позавчера", "завтра", "на прошлой", "на этой",
            "прошл", "недел", "месяц", "год", "числа", "января", "февраля",
            "марта", "апреля", "мая", "июня", "июля", "августа", "сентября",
            "октября", "ноября", "декабря", "yesterday", "today", "last week"
        )
        return markers.any { lower.contains(it) }
    }
}
