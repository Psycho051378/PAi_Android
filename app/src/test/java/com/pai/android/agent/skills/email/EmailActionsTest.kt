package com.pai.android.agent.skills.email

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmailActionsTest {

    @Test
    fun `parses one uid and a list of uids`() {
        assertEquals(listOf(12L), EmailActions.parseUids(mapOf("uid" to "12")))
        assertEquals(listOf(12L, 15L, 20L), EmailActions.parseUids(mapOf("uids" to listOf(12, 15, 20))))
        assertEquals(listOf(12L, 15L), EmailActions.parseUids(mapOf("uids" to "12, 15")))
    }

    @Test
    fun `parses uid range and uid prefix`() {
        assertEquals((12L..15L).toList(), EmailActions.parseUids(mapOf("uids" to "12-15")))
        assertEquals(listOf(7L, 8L), EmailActions.parseUids(mapOf("uids" to "uid=7, #8")))
    }

    @Test
    fun `drops duplicates and invalid values`() {
        assertEquals(
            listOf(5L, 6L),
            EmailActions.parseUids(mapOf("uid" to "5", "uids" to "5, 0, -2, six, 6"))
        )
        assertEquals(emptyList<Long>(), EmailActions.parseUids(emptyMap()))
    }

    @Test
    fun `huge range is ignored instead of expanding forever`() {
        assertEquals(emptyList<Long>(), EmailActions.parseUids(mapOf("uid" to "1-100000")))
    }

    @Test
    fun `resolves exact archive folder name`() {
        assertEquals(
            "Archive",
            EmailActions.resolveFolder(
                listOf("INBOX", "Archive", "Sent"),
                EmailActions.ARCHIVE_CANDIDATES
            )
        )
    }

    @Test
    fun `resolves nested provider folder by leaf name`() {
        assertEquals(
            "[Gmail]/All Mail",
            EmailActions.resolveFolder(
                listOf("INBOX", "[Gmail]/Sent Mail", "[Gmail]/All Mail"),
                EmailActions.ARCHIVE_CANDIDATES
            )
        )
        assertEquals(
            "INBOX/Корзина",
            EmailActions.resolveFolder(
                listOf("INBOX", "INBOX/Корзина"),
                EmailActions.TRASH_CANDIDATES
            )
        )
    }

    @Test
    fun `returns null when no system folder exists`() {
        assertNull(
            EmailActions.resolveFolder(
                listOf("INBOX", "Sent", "Drafts"),
                EmailActions.ARCHIVE_CANDIDATES
            )
        )
    }
}
