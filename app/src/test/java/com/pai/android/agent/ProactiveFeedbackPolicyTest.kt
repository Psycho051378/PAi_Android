package com.pai.android.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveFeedbackPolicyTest {

    @Test
    fun usefulFeedbackRaisesPriorityWithinBounds() {
        assertEquals(55, ProactiveFeedbackPolicy.adjustedPriority(50, 1))
        assertEquals(100, ProactiveFeedbackPolicy.adjustedPriority(95, 10))
        assertEquals(0, ProactiveFeedbackPolicy.adjustedPriority(0, 0))
    }

    @Test
    fun muteAndSnoozeSuppressWithoutChangingOtherCategories() {
        val now = 1_000_000L
        assertTrue(
            ProactiveFeedbackPolicy.isSuppressed(
                "battery", setOf("battery"), 0L, now
            )
        )
        assertTrue(
            ProactiveFeedbackPolicy.isSuppressed(
                "calendar", emptySet(), now + 60_000L, now
            )
        )
        assertFalse(
            ProactiveFeedbackPolicy.isSuppressed(
                "calendar", setOf("battery"), 0L, now
            )
        )
        assertFalse(
            ProactiveFeedbackPolicy.isSuppressed(
                "calendar", emptySet(), now - 1L, now
            )
        )
    }
}
