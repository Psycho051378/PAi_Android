package com.pai.android.agent.skills.home.ha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAssistantClientTest {

    @Test
    fun `url normalization adds scheme and removes trailing slash`() {
        assertEquals("http://192.168.0.5:8123", normalizeHaUrl("192.168.0.5:8123/"))
        assertEquals("https://ha.example.com", normalizeHaUrl("https://ha.example.com/"))
    }

    @Test
    fun `private hosts are bound to wifi`() {
        assertTrue(isLocalHaUrl("http://192.168.0.5:8123"))
        assertTrue(isLocalHaUrl("http://10.0.0.2:8123"))
        assertTrue(isLocalHaUrl("http://172.16.0.2:8123"))
        assertTrue(isLocalHaUrl("http://homeassistant.local:8123"))
        assertFalse(isLocalHaUrl("https://ha.example.com"))
        assertFalse(isLocalHaUrl("http://8.8.8.8:8123"))
    }
}
