package com.pai.android.data.memory

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemorySafetyTest {

    @Test
    fun detectsExplicitSecrets() {
        assertTrue(MemorySafety.looksLikeSecret("мой пароль от почты qwerty"))
        assertTrue(MemorySafety.looksLikeSecret("password is hunter2"))
        assertTrue(MemorySafety.looksLikeSecret("номер паспорта 1234"))
        assertTrue(MemorySafety.looksLikeSecret("card 1234 5678 9012 3456"))
        assertTrue(MemorySafety.looksLikeSecret("4111111111111111"))
    }

    @Test
    fun ordinaryFactsAreNotSecrets() {
        assertFalse(MemorySafety.looksLikeSecret("Люблю чёрный кофе"))
        assertFalse(MemorySafety.looksLikeSecret("Живу в Москве"))
        assertFalse(MemorySafety.looksLikeSecret("У меня два кота"))
        assertFalse(MemorySafety.looksLikeSecret("Проект Pai Android"))
    }
}
