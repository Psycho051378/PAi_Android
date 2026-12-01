package com.pai.android.data.memory

/**
 * Грубая защита от автоматического сохранения секретов в память.
 * Явное сохранение пользователем (explicitUser) не блокируется — это его данные.
 */
object MemorySafety {

    private val secretPatterns = listOf(
        Regex("(?i)парол"),
        Regex("(?i)password"),
        Regex("(?i)паспорт"),
        Regex("(?i)passport"),
        Regex("(?i)\\b(cvv|cvc|pin)\\b"),
        Regex("(?i)номер\\s+карт"),
        Regex("\\b\\d{16}\\b"),
        Regex("\\b\\d{4}\\s?\\d{4}\\s?\\d{4}\\s?\\d{4}\\b")
    )

    fun looksLikeSecret(text: String): Boolean =
        secretPatterns.any { it.containsMatchIn(text) }
}
