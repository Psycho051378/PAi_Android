package com.pai.android.data.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryTokenizerTest {

    @Test
    fun normalizesCaseAndYo() {
        val tokens = MemoryTokenizer.tokens("Ёжик живёт в Москве")
        assertTrue("ежик" in tokens)
        assertTrue("живет" in tokens)
        assertTrue("москве" in tokens)
    }

    @Test
    fun removesStopWordsAndShortTokens() {
        val tokens = MemoryTokenizer.tokens("это мой кот и я")
        assertEquals(listOf("кот"), tokens)
    }

    @Test
    fun removesDuplicatesAndRespectsLimit() {
        val tokens = MemoryTokenizer.tokens("кот кот кот собака", maxTokens = 1)
        assertEquals(listOf("кот"), tokens)
    }

    @Test
    fun normalizeQueryIsStable() {
        assertEquals("любимый цвет", MemoryTokenizer.normalizeQuery("Мой любимый ЦВЕТ?"))
    }

    @Test
    fun detectsTemporalQueries() {
        assertTrue(MemoryTokenizer.isTemporalQuery("Что мы обсуждали вчера?"))
        assertTrue(MemoryTokenizer.isTemporalQuery("What did we do last week?"))
        assertFalse(MemoryTokenizer.isTemporalQuery("Как меня зовут?"))
    }

    @Test
    fun expandsRussianRelationshipQueriesToStoredKeys() {
        val expanded = MemoryTokenizer.expandTokens(
            MemoryTokenizer.tokens("Как зовут мою жену?")
        )
        assertTrue("wife" in expanded)
        assertTrue("name" in expanded)
        assertFalse("мою" in expanded)
    }

    @Test
    fun expandsAddressAndLocationQueries() {
        val address = MemoryTokenizer.expandTokens(MemoryTokenizer.tokens("адрес жены"))
        assertTrue("address" in address)
        assertTrue("wife" in address)

        val location = MemoryTokenizer.expandTokens(MemoryTokenizer.tokens("где живёт жена"))
        assertTrue("location" in location)
        assertTrue("address" in location)
        assertTrue("wife" in location)
    }
}
