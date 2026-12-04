package com.pai.android.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantOutputSanitizerTest {

    @Test
    fun stripsDsmlToolCallAndKeepsPrefix() {
        val raw = """
            Вечернее резюме:
            <|DSML|tool_calls>
            <|DSML|invoke name="execute_python">
            <|DSML|parameter name="code" string="true">
            import os
            print("scan")
            <|DSML|/parameter>
            <|DSML|/invoke>
            <|DSML|/tool_calls>
        """.trimIndent()

        assertEquals("Вечернее резюме:", AssistantOutputSanitizer.sanitize(raw))
    }

    @Test
    fun stripsSpacedDsmlFromScreenshot() {
        val raw = """
            < | | DSML | | calls>
            < | | DSML | | invoke name="execute_python">
            < | | DSML | | parameter name="code" string="true">
            import os
            < | | DSML | | /parameter>
            < | | DSML | | /invoke>
            < | | DSML | | /calls>
        """.trimIndent()

        assertEquals("", AssistantOutputSanitizer.sanitize(raw))
    }

    @Test
    fun keepsTextAfterClosedToolCall() {
        val raw = """
            <|DSML|tool_calls>
            <|DSML|invoke name="execute_python">
            <|DSML|parameter name="code" string="true">print(1)<|DSML|/parameter>
            <|DSML|/invoke>
            <|DSML|/tool_calls>

            Сегодня спокойный день: встреч не было.
        """.trimIndent()

        assertEquals(
            "Сегодня спокойный день: встреч не было.",
            AssistantOutputSanitizer.sanitize(raw)
        )
    }

    @Test
    fun leavesNormalTextAndXmlCodeUntouched() {
        val normal = "Пример XML: <root><item>test</item></root>"
        assertEquals(normal, AssistantOutputSanitizer.sanitize(normal))
        assertFalse(AssistantOutputSanitizer.hasToolMarkup(normal))
    }

    @Test
    fun detectsDsmlMarkup() {
        assertTrue(AssistantOutputSanitizer.hasToolMarkup("<|DSML|tool_calls>"))
        assertTrue(AssistantOutputSanitizer.hasToolMarkup("< | | DSML | | calls>"))
        assertFalse(AssistantOutputSanitizer.hasToolMarkup("обычный текст"))
    }
}
