package com.pai.android.agent.skills.email

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailSyncPlannerTest {

    @Test
    fun `first sync is full and covers the last window`() {
        val plan = EmailSyncPlanner.plan(
            state = null,
            uidValidity = 7,
            messageCount = 500,
            uidNext = 501,
            limit = 200
        )
        assertTrue(plan.fullSync)
        assertEquals(301, plan.sequenceStart)
        assertEquals(500, plan.sequenceEnd)
        assertEquals(200, plan.limit)
    }

    @Test
    fun `uid validity change resets the index`() {
        val state = EmailSyncStateEntity("a", "INBOX", uidValidity = 1, lastUid = 100)
        val plan = EmailSyncPlanner.plan(state, uidValidity = 2, messageCount = 50, uidNext = 51, limit = 100)
        assertTrue(plan.fullSync)
        assertEquals(1, plan.sequenceStart)
        assertEquals(50, plan.sequenceEnd)
    }

    @Test
    fun `incremental starts after the last uid`() {
        val state = EmailSyncStateEntity("a", "INBOX", uidValidity = 1, lastUid = 100)
        val plan = EmailSyncPlanner.plan(state, uidValidity = 1, messageCount = 500, uidNext = 110, limit = 200)
        assertFalse(plan.fullSync)
        assertEquals(101, plan.startUid)
    }

    @Test
    fun `incremental caps a large gap to the limit`() {
        val state = EmailSyncStateEntity("a", "INBOX", uidValidity = 1, lastUid = 100)
        val plan = EmailSyncPlanner.plan(state, uidValidity = 1, messageCount = 2000, uidNext = 1000, limit = 200)
        assertFalse(plan.fullSync)
        assertEquals(800, plan.startUid)
    }

    @Test
    fun `empty folder is still a full sync`() {
        val plan = EmailSyncPlanner.plan(null, uidValidity = 1, messageCount = 0, uidNext = 0, limit = 200)
        assertTrue(plan.fullSync)
        assertEquals(1, plan.sequenceStart)
        assertEquals(0, plan.sequenceEnd)
    }
}
