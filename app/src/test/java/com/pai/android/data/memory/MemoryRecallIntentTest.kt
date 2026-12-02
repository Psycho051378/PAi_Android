package com.pai.android.data.memory

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryRecallIntentTest {

    @Test
    fun `broad user questions are recognized`() {
        assertTrue(MemoryRecallIntent.aboutUser("что ты знаешь обо мне?"))
        assertTrue(MemoryRecallIntent.aboutUser("что помнишь обо мне"))
        assertTrue(MemoryRecallIntent.aboutUser("расскажи обо мне"))
        assertTrue(MemoryRecallIntent.aboutUser("мои данные"))
        assertTrue(MemoryRecallIntent.aboutUser("what do you know about me"))
        assertTrue(MemoryRecallIntent.aboutUser("что ты знаешь"))
    }

    @Test
    fun `topic questions are not broad user recall`() {
        assertFalse(MemoryRecallIntent.aboutUser("что ты знаешь о погоде"))
        assertFalse(MemoryRecallIntent.aboutUser("найди курс доллара"))
        assertFalse(MemoryRecallIntent.aboutUser("что такое Python"))
    }

    @Test
    fun `assistant questions are separate`() {
        assertTrue(MemoryRecallIntent.aboutAssistant("расскажи о себе"))
        assertTrue(MemoryRecallIntent.aboutAssistant("кто ты?"))
        assertFalse(MemoryRecallIntent.aboutAssistant("что ты знаешь обо мне"))
    }
}
