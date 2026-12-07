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
        return (meaningful.ifEmpty { all }).distinct().take(16)
    }

    /** Совпадение с учётом простой морфологии: «документ» ↔ «документы». */
    fun matches(queryTerm: String, token: String): Boolean =
        token == queryTerm ||
            (queryTerm.length >= 4 && token.startsWith(queryTerm))
}
