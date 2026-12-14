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

    @Test
    fun `mailbox actions are normalized`() {
        assertEquals(
            EmailCommands.FOLDERS,
            EmailCommands.from(mapOf("command" to "email_folders"))
        )
        assertEquals(
            EmailCommands.ATTACHMENT,
            EmailCommands.from(mapOf("command" to "email_attachment"))
        )
        assertEquals(
            EmailCommands.ATTACHMENT,
            EmailCommands.from(mapOf("action" to "save_attachment"))
        )
        assertEquals(
            EmailCommands.MARK_READ,
            EmailCommands.from(mapOf("command" to "email_mark_read"))
        )
        assertEquals(
            EmailCommands.MARK_UNREAD,
            EmailCommands.from(mapOf("action" to "email_mark_unread"))
        )
        assertEquals(
            EmailCommands.ARCHIVE,
            EmailCommands.from(mapOf("command" to "email_archive"))
        )
        assertEquals(
            EmailCommands.MOVE,
            EmailCommands.from(mapOf("action" to "email_move"))
        )
        assertEquals(
            EmailCommands.DELETE,
            EmailCommands.from(mapOf("command" to "email_delete"))
        )
        assertEquals(
            EmailCommands.DELETE,
            EmailCommands.from(mapOf("command" to "trash"))
        )
        assertEquals(
            EmailCommands.DIGEST,
            EmailCommands.from(mapOf("command" to "email_digest"))
        )
        assertEquals(
            EmailCommands.DIGEST,
            EmailCommands.from(mapOf("action" to "morning_digest"))
        )
    }

    @Test
    fun `destructive mailbox actions require approval`() {
        assertEquals(true, EmailCommands.requiresApproval(mapOf("command" to "email_send")))
        assertEquals(true, EmailCommands.requiresApproval(mapOf("command" to "email_archive")))
        assertEquals(true, EmailCommands.requiresApproval(mapOf("command" to "email_move")))
        assertEquals(true, EmailCommands.requiresApproval(mapOf("command" to "email_delete")))
        assertEquals(false, EmailCommands.requiresApproval(mapOf("command" to "email_mark_read")))
        assertEquals(false, EmailCommands.requiresApproval(mapOf("command" to "email_folders")))
        assertEquals(false, EmailCommands.requiresApproval(mapOf("command" to "email_list")))
    }

    @Test
    fun `seen flags are mailbox writes but not approval actions`() {
        assertEquals(true, EmailCommands.isMailboxWrite(mapOf("command" to "email_mark_read")))
        assertEquals(true, EmailCommands.isMailboxWrite(mapOf("command" to "email_mark_unread")))
        assertEquals(false, EmailCommands.isMailboxWrite(mapOf("command" to "email_list")))
    }
}
