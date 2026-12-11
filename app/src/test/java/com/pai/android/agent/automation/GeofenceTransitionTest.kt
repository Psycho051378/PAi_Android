package com.pai.android.agent.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GeofenceTransitionTest {

    @Test
    fun `first observation only records state`() {
        assertNull(GeofenceTransition.transition(null, true))
        assertNull(GeofenceTransition.transition(null, false))
    }

    @Test
    fun `crossing the boundary emits enter or exit once`() {
        assertEquals(
            GeofenceTransition.ENTER,
            GeofenceTransition.transition(false, true)
        )
        assertEquals(
            GeofenceTransition.EXIT,
            GeofenceTransition.transition(true, false)
        )
        assertNull(GeofenceTransition.transition(true, true))
        assertNull(GeofenceTransition.transition(false, false))
    }

    @Test
    fun `geofence rules match the zone label or enter exit text`() {
        val rule = AutomationRule(
            name = "arrive at work",
            trigger = AutomationRule.TRIGGER_GEOFENCE,
            filter = "Работа"
        )
        assertEquals(true, AutomationMatcher.matches(rule, "Работа", "enter · офис · 40 м"))
        assertEquals(false, AutomationMatcher.matches(rule, "Дом", "enter · дом · 40 м"))

        val exitRule = rule.copy(filter = "exit")
        assertEquals(true, AutomationMatcher.matches(exitRule, "Работа", "exit · офис · 200 м"))
        assertEquals(false, AutomationMatcher.matches(exitRule, "Работа", "enter · офис · 40 м"))
    }

    @Test
    fun `geofence is a known trigger`() {
        assertEquals(true, AutomationRule.TRIGGER_GEOFENCE in AutomationRule.TRIGGERS)
    }
}
