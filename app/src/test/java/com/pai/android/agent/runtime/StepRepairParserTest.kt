package com.pai.android.agent.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StepRepairParserTest {

    @Test
    fun parsesCorrectedParameters() {
        val repair = StepRepairParser.parse(
            """{"retry":true,"params":{"command":"read_file","path":"reports/usd.md"},"reason":"fixed command"}"""
        )
        requireNotNull(repair)
        assertEquals("read_file", repair.params["command"])
        assertEquals("reports/usd.md", repair.params["path"])
        assertEquals("fixed command", repair.reason)
    }

    @Test
    fun rejectsGiveUpAndInvalidJson() {
        assertNull(StepRepairParser.parse("""{"retry":false}"""))
        assertNull(StepRepairParser.parse("not json"))
        assertNull(StepRepairParser.parse("""{"retry":true}"""))
    }
}
