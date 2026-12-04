package com.pai.android.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduledTaskPromptTest {

    @Test
    fun promptForbidsToolMarkupAndCode() {
        val prompt = ScheduledTaskPrompt.build("04 декабря 2026")
        assertTrue(prompt.contains("Today is 04 декабря 2026"))
        assertTrue(prompt.contains("Never output tool calls", ignoreCase = true))
        assertTrue(prompt.contains("Python code", ignoreCase = true))
        assertFalse(prompt.contains("execute_python"))
        assertFalse(prompt.contains("intent=COMMAND"))
        assertFalse(prompt.contains("file_system"))
    }
}
