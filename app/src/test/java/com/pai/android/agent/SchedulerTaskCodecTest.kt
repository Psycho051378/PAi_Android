package com.pai.android.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SchedulerTaskCodecTest {

    @Test
    fun `round trip preserves durable fields`() {
        val task = ScheduledTask(
            id = "t1",
            name = "Проверка",
            prompt = "check",
            cronExpression = "08:00,12:00",
            enabled = true,
            lastRunAt = 123L,
            createdAt = 100L,
            lastStatus = "SUCCESS",
            lastResult = "done",
            lastNotifiedAt = 120L
        )
        val decoded = SchedulerTaskCodec.decode(SchedulerTaskCodec.encode(listOf(task)))
        assertEquals(1, decoded.size)
        assertEquals(task, decoded.first())
    }

    @Test
    fun `legacy json without new fields is readable`() {
        val legacy = """{"tasks":[{"id":"old","name":"Old","prompt":"p","cron":"09:00","enabled":true,"interval":0,"lastRunAt":0}]}"""
        val decoded = SchedulerTaskCodec.decode(legacy, now = 500L)
        assertEquals(1, decoded.size)
        val task = decoded.first()
        assertEquals("old", task.id)
        assertEquals(500L, task.createdAt)
        assertEquals("IDLE", task.lastStatus)
        assertTrue(task.lastResult.isEmpty())
        assertFalse(task.lastNotifiedAt > 0)
    }

    @Test
    fun `crashed running status becomes failed`() {
        val raw = """{"tasks":[{"id":"t","name":"T","prompt":"p","cron":"09:00","lastStatus":"RUNNING"}]}"""
        assertEquals("FAILED", SchedulerTaskCodec.decode(raw, now = 1L).first().lastStatus)
    }
}
