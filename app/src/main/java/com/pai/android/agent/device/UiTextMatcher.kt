package com.pai.android.agent.device

import java.util.Locale

/**
 * Нормализация и сравнение текста Accessibility-узлов.
 * Вынесено из контроллера, чтобы покрывать поиск имён unit-тестами.
 */
object UiTextMatcher {

    fun normalize(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun matches(values: List<String>, query: String, exact: Boolean): Boolean {
        val normalizedQuery = normalize(query)
        if (normalizedQuery.isBlank()) return false
        return values.any { value ->
            val normalizedValue = normalize(value)
            if (exact) normalizedValue == normalizedQuery
            else normalizedValue.contains(normalizedQuery)
        }
    }

    fun tokens(query: String): List<String> =
        normalize(query).split(' ').filter { it.length >= 2 }

    fun allTokensIn(values: List<String>, query: String): Boolean {
        val tokens = tokens(query)
        if (tokens.isEmpty()) return false
        val haystack = values.joinToString(" ") { normalize(it) }
        return tokens.all { haystack.contains(it) }
    }
}
