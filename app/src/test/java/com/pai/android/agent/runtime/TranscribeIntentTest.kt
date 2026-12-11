package com.pai.android.agent.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TranscribeIntentTest {

    private val context = """
        [ПОСЛЕДНИЙ ДИАЛОГ]
        Пользователь: начни запись разговора
        Ассистент: Запись остановлена
        📄 /storage/emulated/0/Android/data/com.pai.android/files/workspace/audio/Разговор 2026-12-11.m4a
        ⏱ 31 с · 498 КБ

        [ФАЙЛЫ ИЗ ДИАЛОГА]
        - /storage/emulated/0/Android/data/com.pai.android/files/workspace/audio/Разговор 2026-12-11.m4a · 498 КБ
    """.trimIndent()

    @Test
    fun `recognizes a saved recording follow-up`() {
        assertEquals(
            "/storage/emulated/0/Android/data/com.pai.android/files/workspace/audio/Разговор 2026-12-11.m4a",
            TranscribeIntent.audioPath("сделай транскрипцию этой записи", context)
        )
    }

    @Test
    fun `recognizes an explicit file request`() {
        assertEquals(
            "/storage/emulated/0/Android/data/com.pai.android/files/workspace/audio/Разговор 2026-12-11.m4a",
            TranscribeIntent.audioPath("транскрибируй этот файл", context)
        )
    }

    @Test
    fun `does not hijack a new recording request`() {
        assertNull(TranscribeIntent.audioPath("начни запись разговора", context))
        assertNull(TranscribeIntent.audioPath("запиши аудио", context))
    }

    @Test
    fun `does not guess without a follow-up reference`() {
        assertNull(TranscribeIntent.audioPath("транскрибируй файлы", context))
    }

    @Test
    fun `does not guess without an audio path in context`() {
        assertNull(TranscribeIntent.audioPath("транскрибируй эту запись", "ничего нет"))
    }
}
