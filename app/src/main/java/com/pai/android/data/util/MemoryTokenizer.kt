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
        "тут", "меня", "мой", "моя", "мои", "мне", "мою", "моего", "моей",
        "моему", "моим", "моими", "наш", "наша", "наше", "наши", "нашего",
        "нашей", "нашему", "нашим", "тебя", "твой", "твоя", "твое", "твои",
        "твоего", "твоей", "твоему", "твоим", "твоими",
        "the", "and", "for", "with", "that", "this", "from", "are", "was",
        "were", "you", "your", "have", "has", "not", "but", "what", "when",
        "where", "who", "how", "why", "can", "could", "would", "should"
    )

    /**
     * Русские формы родства/контактов → канонические английские термины,
     * которые использует извлечение фактов (`wife_name`, `wife_address`).
     */
    private val aliases: Map<String, List<String>> = buildMap {
        fun alias(canonical: String, vararg forms: String) {
            forms.forEach { put(it, listOf(canonical)) }
        }
        fun aliasMany(canonicals: List<String>, vararg forms: String) {
            forms.forEach { put(it, canonicals) }
        }
        aliasMany(listOf("wife", "spouse"), "жена", "жену", "жены", "жене",
            "женой", "женою", "жен")
        aliasMany(listOf("husband", "spouse"), "муж", "мужа", "мужу", "мужем",
            "муже", "супруг")
        aliasMany(listOf("wife", "spouse"), "супруга", "супругу", "супруги",
            "супругой")
        alias("mother", "мама", "мамы", "маме", "маму", "мамой", "мать",
            "матери", "матерью")
        alias("father", "папа", "папы", "папе", "папу", "папой", "отец",
            "отца", "отцу", "отцом")
        alias("son", "сын", "сына", "сыну", "сыном", "сыне")
        alias("daughter", "дочь", "дочери", "дочерью", "дочка", "дочки",
            "дочке", "дочку", "дочкой")
        alias("brother", "брат", "брата", "брату", "братом", "брате", "братья")
        alias("sister", "сестра", "сестры", "сестре", "сестру", "сестрой")
        alias("name", "зовут", "имя", "имени", "именем", "name")
        aliasMany(listOf("address", "location"), "адрес", "адреса", "адресу",
            "адресом", "адресе", "address")
        alias("phone", "телефон", "телефона", "телефону", "телефоном",
            "телефоне", "phone")
        alias("email", "почта", "почты", "почте", "почту", "почтой",
            "email", "мейл")
        alias("birth_date", "родился", "родилась", "рождения", "рождение",
            "birthday")
        aliasMany(listOf("location", "address"), "живу", "живет", "живут",
            "жительства", "location")
    }

    fun tokens(text: String, maxTokens: Int = 48): List<String> {
        return word.findAll(text.lowercase(Locale.ROOT).replace('ё', 'е'))
            .map { it.value.trim('_') }
            .filter { it.length >= 2 && it !in stopWords }
            .distinct()
            .take(maxTokens)
            .toList()
    }

    /**
     * Добавляет к токенам запроса канонические термины, чтобы «жену»
     * находило `wife_name`, а «адрес» — `address`. Возвращает уникальные
     * токены в порядке исходных + алиасы.
     */
    fun expandTokens(tokens: List<String>): List<String> {
        val expanded = LinkedHashSet(tokens)
        tokens.forEach { token ->
            aliases[token]?.let { expanded.addAll(it) }
        }
        return expanded.toList()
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
