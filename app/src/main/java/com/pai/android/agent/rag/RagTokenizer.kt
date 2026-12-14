package com.pai.android.agent.rag

import java.util.Locale

/**
 * Лексическая нормализация для локального RAG.
 *
 * Без внешних эмбеддингов: одинаково работает офлайн и не отправляет
 * документы в облако. Для русской морфологии используется мягкое
 * совпадение по префиксу (см. [matches]).
 */
object RagTokenizer {

    private val SPLIT = Regex("[^\\p{L}\\p{N}]+")

    private val STOP_WORDS = setOf(
        "и", "в", "во", "на", "с", "со", "к", "ко", "по", "о", "об", "от", "до",
        "из", "у", "за", "для", "не", "ни", "но", "что", "как", "это", "этот",
        "эта", "эти", "где", "когда", "или", "при", "над", "под", "без", "через",
        "после", "перед", "так", "там", "тут", "все", "весь", "ещё", "еще",
        "уже", "был", "была", "были", "быть", "есть", "его", "она", "они",
        "оно", "мы", "вы", "ты", "же", "ли", "бы", "то", "чем", "кто", "чей",
        "the", "a", "an", "of", "to", "in", "on", "for", "and", "or", "is",
        "are", "was", "were", "be", "with", "that", "this", "from", "have",
        "has", "had", "not", "but", "you", "your", "our", "can", "will",
        "would", "should", "about", "into", "than", "then", "them", "they",
        "there", "where", "when", "what", "which", "who", "how", "why", "all",
        "any", "each", "also", "just", "only", "it", "its"
    )

    /**
     * Частые транслитерации: пользователь пишет «линукс», а документ — «Linux».
     * Расширяем запрос обоими вариантами, индекс перестраивать не нужно.
     */
    private val SYNONYMS: Map<String, List<String>> = mapOf(
        "линукс" to listOf("linux"),
        "linux" to listOf("линукс"),
        "виндовс" to listOf("windows"),
        "windows" to listOf("виндовс"),
        "докер" to listOf("docker"),
        "docker" to listOf("докер"),
        "телеграм" to listOf("telegram"),
        "телеграмм" to listOf("telegram"),
        "telegram" to listOf("телеграм"),
        "раг" to listOf("rag"),
        "rag" to listOf("раг"),
        "скрипт" to listOf("script"),
        "script" to listOf("скрипт"),
        "инсталл" to listOf("install"),
        "install" to listOf("инсталл")
    )

    fun rawTerms(text: String): List<String> =
        text.lowercase(Locale.ROOT)
            .split(SPLIT)
            .filter { it.isNotBlank() }

    fun terms(text: String): List<String> =
        rawTerms(text)
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .take(400)

    fun searchTerms(text: String): String =
        terms(text).distinct().joinToString(" ")

    fun queryTerms(text: String): List<String> {
        val all = rawTerms(text).filter { it.length >= 2 }
        val meaningful = all.filter { it !in STOP_WORDS }
        val expanded = meaningful.flatMap { term ->
            listOf(term) + SYNONYMS[term].orEmpty()
        }.distinct()
        return (expanded.ifEmpty { all }).distinct().take(20)
    }

    /**
     * Совпадение с учётом простой морфологии: «установить» ↔ «установка»,
     * «документ» ↔ «документы». Общий префикс должен быть не короче 4 букв.
     */
    fun matches(queryTerm: String, token: String): Boolean {
        if (token == queryTerm) return true
        if (queryTerm.length < 4 || token.length < 4) return false
        val common = commonPrefixLength(queryTerm, token)
        val shortest = minOf(queryTerm.length, token.length)
        // Для длинных слов допускаем окончание, для коротких требуем
        // почти полного совпадения — иначе «linux» совпадёт с «linus».
        val required = if (shortest >= 8) shortest - 3 else 5
        return common >= required
    }

    private fun commonPrefixLength(a: String, b: String): Int {
        val limit = minOf(a.length, b.length)
        var index = 0
        while (index < limit && a[index] == b[index]) index++
        return index
    }
}
