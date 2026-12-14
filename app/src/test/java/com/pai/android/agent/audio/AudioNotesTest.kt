package com.pai.android.agent.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioNotesTest {

    @Test
    fun `formats durations`() {
        assertEquals("0:00", AudioNotes.duration(0))
        assertEquals("1:05", AudioNotes.duration(65_000))
        assertEquals("1:01:05", AudioNotes.duration(3_665_000))
        assertEquals("00:00", AudioNotes.timestamp(0))
        assertEquals("02:05", AudioNotes.timestamp(125_000))
    }

    @Test
    fun `writes a timestamped transcript`() {
        val markdown = AudioNotes.markdown(
            title = "Планёрка",
            startedAt = 1_700_000_000_000,
            durationMs = 125_000,
            segments = listOf(
                MeetingSegment(0, "Начали"),
                MeetingSegment(65_000, "Обсудили релиз")
            )
        )
        assertTrue(markdown, markdown.startsWith("# Планёрка"))
        assertTrue(markdown, markdown.contains("Длительность: 2:05"))
        assertTrue(markdown, markdown.contains("**[00:00]** Начали"))
        assertTrue(markdown, markdown.contains("**[01:05]** Обсудили релиз"))
    }

    @Test
    fun `empty meeting still produces a note`() {
        val markdown = AudioNotes.markdown("Встреча", 1L, 1_000L, emptyList())
        assertTrue(markdown, markdown.contains("Фрагментов: 0"))
        assertTrue(markdown, markdown.contains("Речь не распознана"))
    }
}
