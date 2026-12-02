package com.pai.android.agent.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentStructuredOutputTest {

    @Test
    fun `parses text envelope with markdown wrapper`() {
        val parsed = AgentStructuredOutput.parse(
            "```json\n{\"kind\":\"text\",\"content\":\"Курс 83,04 ₽\"}\n```"
        )
        assertEquals(OutputKind.TEXT, parsed?.kind)
        assertEquals("Курс 83,04 ₽", parsed?.content)
    }

    @Test
    fun `parses code envelope`() {
        val parsed = AgentStructuredOutput.parse(
            "{\"kind\":\"code\",\"language\":\"python\",\"content\":\"print(1)\"}"
        )
        assertEquals(OutputKind.CODE, parsed?.kind)
        assertEquals("python", parsed?.language)
    }

    @Test
    fun `plain text is not an envelope`() {
        assertNull(AgentStructuredOutput.parse("Курс доллара 83,0415 ₽"))
        assertNull(AgentStructuredOutput.parse("{\"answer\":\"text\"}"))
    }

    @Test
    fun `instruction names the expected kind`() {
        assertTrue(AgentStructuredOutput.instruction(OutputKind.TEXT).contains("\"kind\":\"text\""))
        assertTrue(AgentStructuredOutput.instruction(OutputKind.CODE).contains("\"kind\":\"code\""))
        assertTrue(AgentStructuredOutput.instruction(OutputKind.FILE).contains("\"kind\":\"file\""))
    }
}
