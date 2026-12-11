package com.pai.android.agent.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceUiSessionTest {

    @Test
    fun `starts one session and reuses it for the same task`() {
        val session = DeviceUiSession()
        assertTrue(session.start("task-1") {})
        val startedAt = session.active.value?.startedAt
        assertNotNull(startedAt)

        assertTrue(session.start("task-1") {})
        assertEquals(startedAt, session.active.value?.startedAt)
        assertTrue(session.isActiveFor("task-1"))
        assertTrue(session.canStart("task-1"))
    }

    @Test
    fun `another task cannot take over the screen`() {
        val session = DeviceUiSession()
        assertTrue(session.start("task-1") {})
        assertFalse(session.start("task-2") {})
        assertFalse(session.canStart("task-2"))
        assertEquals("task-1", session.active.value?.taskId)
    }

    @Test
    fun `stop invokes the handler and end clears only its own task`() {
        val session = DeviceUiSession()
        var stops = 0
        session.start("task-1") { stops++ }

        session.end("task-2")
        assertTrue(session.isActiveFor("task-1"))

        assertTrue(session.requestStop())
        assertEquals(1, stops)

        session.end("task-1")
        assertNull(session.active.value)
        assertFalse(session.requestStop())
    }

    @Test
    fun `a stopped session can be restarted`() {
        val session = DeviceUiSession()
        session.start("task-1") {}
        session.end("task-1")
        assertTrue(session.start("task-2") {})
        assertEquals("task-2", session.active.value?.taskId)
    }
}
