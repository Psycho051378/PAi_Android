package com.pai.android.agent.automation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationMatcherTest {

    @Test
    fun emptyFilterMatchesAnyEvent() {
        val rule = AutomationRule(name = "any", trigger = AutomationRule.TRIGGER_NOTIFICATION)
        assertTrue(AutomationMatcher.matches(rule, "org.telegram.messenger", "Привет"))
    }

    @Test
    fun packageAndSubstringFiltersApply() {
        val rule = AutomationRule(
            name = "telegram",
            trigger = AutomationRule.TRIGGER_NOTIFICATION,
            filter = "telegram",
            contains = "срочно"
        )
        assertTrue(AutomationMatcher.matches(rule, "org.telegram.messenger", "Срочно: созвон"))
        assertFalse(AutomationMatcher.matches(rule, "com.whatsapp", "Срочно: созвон"))
        assertFalse(AutomationMatcher.matches(rule, "org.telegram.messenger", "Обычное сообщение"))
    }

    @Test
    fun batteryStateMatchesExactlyOrByContainment() {
        val rule = AutomationRule(
            name = "charging",
            trigger = AutomationRule.TRIGGER_BATTERY,
            filter = "charging"
        )
        assertTrue(AutomationMatcher.matches(rule, "charging", "charging"))
        assertFalse(AutomationMatcher.matches(rule, "discharging", "discharging"))
    }

    @Test
    fun wifiMatchesSsidOrConnectionState() {
        val bySsid = AutomationRule(
            name = "home wifi",
            trigger = AutomationRule.TRIGGER_WIFI,
            filter = "HomeWiFi"
        )
        assertTrue(AutomationMatcher.matches(bySsid, "HomeWiFi", "connected"))
        assertFalse(AutomationMatcher.matches(bySsid, "OfficeWiFi", "connected"))

        val byState = AutomationRule(
            name = "wifi lost",
            trigger = AutomationRule.TRIGGER_WIFI,
            filter = "disconnected"
        )
        assertTrue(AutomationMatcher.matches(byState, "HomeWiFi", "disconnected"))
    }

    @Test
    fun smsSenderFilterIsCaseInsensitive() {
        val rule = AutomationRule(
            name = "bank",
            trigger = AutomationRule.TRIGGER_SMS,
            filter = "900",
            contains = "перевод"
        )
        assertTrue(AutomationMatcher.matches(rule, "900", "Перевод 1000 ₽"))
        assertFalse(AutomationMatcher.matches(rule, "901", "Перевод 1000 ₽"))
    }
}
