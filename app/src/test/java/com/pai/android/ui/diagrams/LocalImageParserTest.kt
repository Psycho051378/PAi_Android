package com.pai.android.ui.diagrams

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalImageParserTest {

    @Test
    fun extractsMarkersAndKeepsText() {
        val (text, paths) = LocalImageParser.extract(
            "Скриншот:\n[[mcp-image:/data/cache/a.png]]\nГотово."
        )

        assertEquals(1, paths.size)
        assertEquals("/data/cache/a.png", paths.first())
        assertTrue(text.contains("Скриншот:"))
        assertTrue(text.contains("Готово."))
        assertFalse(text.contains("mcp-image"))
    }

    @Test
    fun deduplicatesSameImage() {
        val (_, paths) = LocalImageParser.extract(
            "[[mcp-image:/a.png]]\n[[mcp-image:/a.png]]"
        )

        assertEquals(1, paths.size)
    }
}
