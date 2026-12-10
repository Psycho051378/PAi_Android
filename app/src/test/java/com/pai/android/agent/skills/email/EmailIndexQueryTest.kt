package com.pai.android.agent.skills.email

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailIndexQueryTest {

    @Test
    fun `builds account folder and date filters`() {
        val spec = EmailIndexQuery.build(
            EmailIndexFilter(
                accountIds = listOf("a1", "a2"),
                folder = "INBOX",
                fromMs = 100L,
                toMs = 200L,
                limit = 50
            )
        )
        assertTrue(spec.sql.contains("accountId IN (?, ?)"))
        assertTrue(spec.sql.contains("folder = ?"))
        assertTrue(spec.sql.contains("receivedAt >= ?"))
        assertTrue(spec.sql.contains("receivedAt <= ?"))
        assertTrue(spec.sql.contains("ORDER BY receivedAt DESC LIMIT ?"))
        assertEquals(listOf("a1", "a2", "INBOX", 100L, 200L, 50), spec.args)
    }

    @Test
    fun `normalizes sender and subject filters`() {
        val spec = EmailIndexQuery.build(
            EmailIndexFilter(
                sender = "ИВАН",
                subject = "Отчёт",
                limit = 10
            )
        )
        assertTrue(spec.sql.contains("fromLower LIKE ?"))
        assertTrue(spec.sql.contains("subjectLower LIKE ?"))
        assertEquals(listOf("INBOX", "%иван%", "%отчет%", 10), spec.args)
    }

    @Test
    fun `adds unread and text term clauses with short stem`() {
        val spec = EmailIndexQuery.build(
            EmailIndexFilter(
                unreadOnly = true,
                textTerms = listOf("банка"),
                limit = 20
            )
        )
        assertTrue(spec.sql.contains("seen = 0"))
        assertTrue(spec.sql.contains("(searchText LIKE ? OR searchText LIKE ?)"))
        assertEquals(listOf("INBOX", "%банка%", "%банк%", 20), spec.args)
    }

    @Test
    fun `clamps limit`() {
        assertTrue(
            EmailIndexQuery.build(EmailIndexFilter(limit = 1000)).sql.endsWith("LIMIT ?")
        )
        assertEquals(
            200,
            EmailIndexQuery.build(EmailIndexFilter(limit = 1000)).args.last()
        )
    }
}
