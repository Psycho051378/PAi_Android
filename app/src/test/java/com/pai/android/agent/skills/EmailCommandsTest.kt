package com.pai.android.agent.skills

import org.junit.Assert.assertEquals
import org.junit.Test

class EmailCommandsTest {

    @Test
    fun `action email_send is normalized to send`() {
        assertEquals(
            EmailCommands.SEND,
            EmailCommands.from(mapOf("action" to "email_send"))
        )
        assertEquals(
            EmailCommands.SEND,
            EmailCommands.from(mapOf("command" to "email_send"))
        )
        assertEquals(
            EmailCommands.SEND,
            EmailCommands.from(mapOf("action" to "send"))
        )
    }

    @Test
    fun `recipient without command implies send`() {
        assertEquals(
            EmailCommands.SEND,
            EmailCommands.from(mapOf("to" to "user@example.com", "subject" to "Report"))
        )
        assertEquals(EmailCommands.CHECK, EmailCommands.from(emptyMap()))
    }

    @Test
    fun `check list and read keep their meaning`() {
        assertEquals(
            EmailCommands.LIST,
            EmailCommands.from(mapOf("action" to "email_list"))
        )
        assertEquals(
            EmailCommands.READ,
            EmailCommands.from(mapOf("command" to "email_read"))
        )
        assertEquals(
            EmailCommands.CHECK,
            EmailCommands.from(mapOf("action" to "email_check"))
        )
    }

    @Test
    fun `unknown command is not silently turned into check`() {
        assertEquals(
            "email_unknown",
            EmailCommands.from(mapOf("command" to "email_unknown"))
        )
    }
}
