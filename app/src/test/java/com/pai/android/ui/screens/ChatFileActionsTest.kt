package com.pai.android.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatFileActionsTest {

    @Test
    fun `finds an absolute audio path with spaces`() {
        val text = """
            ⏹ Запись остановлена
            📄 /storage/emulated/0/Android/data/com.pai.android/files/workspace/audio/Разговор 2026-12-11.m4a
            ⏱ 31 с · 498 КБ
        """.trimIndent()
        val paths = extractAgentFilePaths(text)
        assertEquals(1, paths.size)
        assertTrue(paths.first().endsWith("Разговор 2026-12-11.m4a"))
    }

    @Test
    fun `finds a meeting note path after a colon`() {
        val text = "📝 Заметки встречи сохранены: " +
            "/storage/emulated/0/Android/data/com.pai.android/files/workspace/audio/meetings/meeting-1.md"
        val paths = extractAgentFilePaths(text)
        assertEquals(1, paths.size)
        assertTrue(paths.first().endsWith("meeting-1.md"))
    }

    @Test
    fun `does not treat a web URL as a local file`() {
        val text = "https://example.com/report.pdf"
        assertTrue(extractAgentFilePaths(text).isEmpty())
    }
}
