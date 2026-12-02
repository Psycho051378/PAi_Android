package com.pai.android.data.memory

import java.util.Locale

/**
 * Детектор широких вопросов к памяти: «что ты знаешь обо мне»,
 * «что помнишь обо мне», «what do you know about me».
 *
 * Это не узкий поиск по ключу: на такой вопрос нужно отдать все
 * подтверждённые факты о пользователе и отдельно — кандидатов.
 */
object MemoryRecallIntent {

    private val userMarkers = listOf(
        "обо мне", "про меня", "мои данные", "моя информация",
        "личная информация", "персональные данные", "моё досье", "мое досье",
        "все факты", "всё что знаешь", "все что знаешь", "что хранишь",
        "что запомнил", "что запомнила",
        "about me", "my data", "my profile", "personal information",
        "everything you know", "what do you know about me",
        "what do you remember about me", "tell me about me"
    )

    private val assistantMarkers = listOf(
        "о себе", "про себя", "что ты знаешь о себе", "расскажи о себе",
        "твои возможности", "что ты умеешь", "кто ты", "about yourself",
        "what do you know about yourself", "who are you"
    )

    fun aboutUser(query: String): Boolean {
        val lower = query.lowercase(Locale.ROOT).replace('ё', 'е')
        if (userMarkers.any { lower.contains(it) }) return true
        // Короткие формы без «обо мне» тоже относятся к общему досье.
        val compact = lower.replace(Regex("[^\\p{L}\\p{N} ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return compact in setOf(
            "что ты знаешь", "что ты помнишь", "что знаешь", "что помнишь",
            "что запомнил", "что хранишь", "что у тебя в памяти"
        )
    }

    fun aboutAssistant(query: String): Boolean {
        val lower = query.lowercase(Locale.ROOT).replace('ё', 'е')
        return assistantMarkers.any { lower.contains(it) }
    }
}
