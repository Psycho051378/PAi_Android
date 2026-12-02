package com.pai.android.data.memory

import com.pai.android.data.model.PermanentMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryProfileFormatterTest {

    private fun fact(
        key: String,
        value: String,
        scope: String,
        status: String = PermanentMemory.STATUS_CONFIRMED,
        confidence: Float = 1f
    ) = PermanentMemory(
        category = "test",
        key = key,
        value = value,
        confidence = confidence,
        scope = scope,
        status = status
    )

    @Test
    fun `profile includes all scopes and marks candidates`() {
        val text = MemoryProfileFormatter.format(
            listOf(
                fact("name", "Иван", "user"),
                fact("wife_name", "Анна", "user", PermanentMemory.STATUS_CANDIDATE, 0.7f),
                fact("home_address", "Москва", "global"),
                fact("role", "ассистент", "ai"),
                fact("stack", "Kotlin", "project")
            )
        )

        assertTrue(text.contains("MEMORY_PROFILE"))
        assertTrue(text.contains("[user]"))
        assertTrue(text.contains("name: Иван"))
        assertTrue(text.contains("wife_name: Анна"))
        assertTrue(text.contains("кандидат"))
        assertTrue(text.contains("[global]"))
        assertTrue(text.contains("home_address: Москва"))
        assertTrue(text.contains("[ai]"))
        assertTrue(text.contains("role: ассистент"))
        assertTrue(text.contains("[project]"))
        assertTrue(text.contains("stack: Kotlin"))
        // Пользовательские факты идут раньше служебных.
        assertTrue(text.indexOf("[user]") < text.indexOf("[ai]"))
    }

    @Test
    fun `profile respects character budget without splitting facts`() {
        val facts = (1..40).map { fact("key_$it", "value_$it", "user") }
        val text = MemoryProfileFormatter.format(facts, maxChars = 260)

        assertTrue(text.length <= 260)
        assertTrue(text.contains("MEMORY_PROFILE"))
        assertTrue(text.contains("key_1: value_1"))
        assertFalse(text.contains("key_40: value_40"))
    }

    @Test
    fun `empty profile returns empty text`() {
        assertEquals("", MemoryProfileFormatter.format(emptyList()))
    }
}
