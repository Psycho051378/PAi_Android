package com.pai.android.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveQuietHoursTest {

    @Test
    fun `same-day quiet window`() {
        assertTrue(ProactiveQuietHours.isQuiet(13, 12, 15))
        assertTrue(ProactiveQuietHours.isQuiet(14, 12, 15))
        assertFalse(ProactiveQuietHours.isQuiet(15, 12, 15))
        assertFalse(ProactiveQuietHours.isQuiet(11, 12, 15))
    }

    @Test
    fun `window across midnight`() {
        assertTrue(ProactiveQuietHours.isQuiet(23, 23, 8))
        assertTrue(ProactiveQuietHours.isQuiet(0, 23, 8))
        assertTrue(ProactiveQuietHours.isQuiet(7, 23, 8))
        assertFalse(ProactiveQuietHours.isQuiet(8, 23, 8))
        assertFalse(ProactiveQuietHours.isQuiet(12, 23, 8))
    }
}
