package com.pai.android.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveSettingsTest {

    @Test
    fun allowlistOnlyAllowsListedPackages() {
        val settings = ProactiveSettings(
            notificationFilterMode = "allowlist",
            notificationPackages = setOf("com.example.important")
        )
        assertTrue(settings.allowsNotificationPackage("com.example.important"))
        assertFalse(settings.allowsNotificationPackage("com.example.other"))
    }

    @Test
    fun blocklistRejectsListedPackages() {
        val settings = ProactiveSettings(
            notificationFilterMode = "blocklist",
            notificationPackages = setOf("com.example.noisy")
        )
        assertTrue(settings.allowsNotificationPackage("com.example.other"))
        assertFalse(settings.allowsNotificationPackage("com.example.noisy"))
    }

    @Test
    fun allModeAllowsEverything() {
        val settings = ProactiveSettings(notificationFilterMode = "all")
        assertTrue(settings.allowsNotificationPackage("com.example.anything"))
    }
}
