package com.pai.android.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ScheduleCalculatorTest {

    private val utc = TimeZone.getTimeZone("UTC")

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance(utc).apply {
            clear()
            set(year, month - 1, day, hour, minute, 0)
        }.timeInMillis

    private fun task(
        cron: String,
        lastRunAt: Long = 0L,
        createdAt: Long = at(2026, 12, 3, 8, 0),
        interval: Int = 0,
        enabled: Boolean = true
    ) = ScheduledTask(
        id = "t",
        name = "test",
        prompt = "test",
        cronExpression = cron,
        enabled = enabled,
        intervalMinutes = interval,
        lastRunAt = lastRunAt,
        createdAt = createdAt
    )

    @Test
    fun `multi time cron catches the next time and not every check`() {
        val t = task("08:00,12:00,18:00", lastRunAt = at(2026, 12, 3, 8, 0))
        assertTrue(ScheduleCalculator.isDue(t, at(2026, 12, 3, 12, 1), utc))
        val afterNoonRun = t.copy(lastRunAt = at(2026, 12, 3, 12, 1))
        assertFalse(ScheduleCalculator.isDue(afterNoonRun, at(2026, 12, 3, 13, 0), utc))
        assertEquals(
            at(2026, 12, 3, 18, 0),
            ScheduleCalculator.nextRunAt(afterNoonRun, at(2026, 12, 3, 13, 0), utc)
        )
    }

    @Test
    fun `weekly task does not repeat the next day after a run`() {
        val mondayRun = at(2026, 11, 30, 9, 0)
        val t = task("Mon 09:00", lastRunAt = mondayRun, createdAt = at(2026, 11, 30, 8, 0))
        // A run on Monday must not make the task due on Wednesday.
        assertFalse(ScheduleCalculator.isDue(t, at(2026, 12, 2, 10, 0), utc))
        assertEquals(
            at(2026, 12, 7, 9, 0),
            ScheduleCalculator.nextRunAt(t, at(2026, 12, 2, 10, 0), utc)
        )
    }

    @Test
    fun `weekly task catches a missed Monday on Tuesday`() {
        val t = task("Mon 09:00", lastRunAt = at(2026, 11, 23, 9, 0), createdAt = at(2026, 11, 20, 8, 0))
        assertTrue(ScheduleCalculator.isDue(t, at(2026, 12, 1, 10, 0), utc))
    }

    @Test
    fun `one time task expires after its occurrence`() {
        val t = task("2026-12-05 09:00", lastRunAt = at(2026, 12, 5, 9, 0), createdAt = at(2026, 12, 3, 8, 0))
        assertNull(ScheduleCalculator.nextRunAt(t, at(2026, 12, 6, 10, 0), utc))
        assertTrue(ScheduleCalculator.isExpiredOneTime(t, at(2026, 12, 6, 10, 0), utc))
        assertFalse(ScheduleCalculator.isDue(t, at(2026, 12, 6, 10, 0), utc))
    }

    @Test
    fun `retry overrides the normal schedule and keeps one-time task alive`() {
        val retryAt = at(2026, 12, 5, 10, 15)
        val t = task(
            "2026-12-05 09:00",
            lastRunAt = at(2026, 12, 5, 9, 0),
            createdAt = at(2026, 12, 3, 8, 0)
        ).copy(nextRetryAt = retryAt, attempts = 1, maxAttempts = 3)

        assertEquals(retryAt, ScheduleCalculator.nextRunAt(t, at(2026, 12, 5, 10, 0), utc))
        assertTrue(ScheduleCalculator.isDue(t, at(2026, 12, 5, 10, 15), utc))
        assertFalse(ScheduleCalculator.isExpiredOneTime(t, at(2026, 12, 5, 10, 15), utc))
    }

    @Test
    fun `monthly 31 skips short months`() {
        val t = task("31 09:00", lastRunAt = at(2026, 1, 31, 9, 0), createdAt = at(2026, 1, 1, 8, 0))
        assertEquals(
            at(2026, 3, 31, 9, 0),
            ScheduleCalculator.nextRunAt(t, at(2026, 2, 1, 10, 0), utc)
        )
    }

    @Test
    fun `task created after its daily time waits until tomorrow`() {
        val t = task("09:00", createdAt = at(2026, 12, 3, 10, 0))
        assertFalse(ScheduleCalculator.isDue(t, at(2026, 12, 3, 10, 1), utc))
        assertEquals(
            at(2026, 12, 4, 9, 0),
            ScheduleCalculator.nextRunAt(t, at(2026, 12, 3, 10, 1), utc)
        )
    }

    @Test
    fun `interval is based on creation when never run`() {
        val t = task("", createdAt = at(2026, 12, 3, 8, 0), interval = 30)
        assertFalse(ScheduleCalculator.isDue(t, at(2026, 12, 3, 8, 29), utc))
        assertTrue(ScheduleCalculator.isDue(t, at(2026, 12, 3, 8, 30), utc))
    }
}
