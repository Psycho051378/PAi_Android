package com.pai.android.agent.skills.home.device

import com.pai.android.data.model.SmartHomeDevice
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityRegistryTest {

    private fun device(type: String, protocol: String) = SmartHomeDevice(
        networkId = "n1",
        mac = "AA:BB:CC:DD:EE:FF",
        ip = "192.168.0.10",
        deviceType = type,
        protocol = protocol
    )

    @Test
    fun `light supports color and brightness`() {
        val light = device("LIGHT", "WIZ")
        assertTrue(CapabilityRegistry.supportsAction(light, "turn_on"))
        assertTrue(CapabilityRegistry.supportsAction(light, "set_brightness"))
        assertTrue(CapabilityRegistry.supportsAction(light, "set_rgb"))
        assertTrue(CapabilityRegistry.supportsAction(light, "set_color_temp"))
        assertFalse(CapabilityRegistry.supportsAction(light, "charge"))
    }

    @Test
    fun `vacuum supports dock and fan speed but not rgb`() {
        val vacuum = device("VACUUM", "ROBOROCK")
        assertTrue(CapabilityRegistry.supportsAction(vacuum, "start"))
        assertTrue(CapabilityRegistry.supportsAction(vacuum, "charge"))
        assertTrue(CapabilityRegistry.supportsAction(vacuum, "set_fan_speed"))
        assertFalse(CapabilityRegistry.supportsAction(vacuum, "set_rgb"))
        assertFalse(CapabilityRegistry.supportsAction(vacuum, "set_brightness"))
    }

    @Test
    fun `status and rename are always allowed`() {
        val humidifier = device("HUMIDIFIER", "MIIO")
        assertTrue(CapabilityRegistry.supportsAction(humidifier, "get_status"))
        assertTrue(CapabilityRegistry.supportsAction(humidifier, "set_name"))
    }

    @Test
    fun `miio humidifier supports power mode and target humidity`() {
        val humidifier = device("HUMIDIFIER", "MIIO")
        assertTrue(CapabilityRegistry.supportsAction(humidifier, "turn_on"))
        assertTrue(CapabilityRegistry.supportsAction(humidifier, "set_mode"))
        assertTrue(CapabilityRegistry.supportsAction(humidifier, "set_humidity"))
        assertTrue(CapabilityRegistry.supportsAction(humidifier, "turn_off"))
        assertFalse(CapabilityRegistry.supportsAction(humidifier, "set_rgb"))
    }

    @Test
    fun `unknown device does not block commands`() {
        val unknown = device("OTHER", "UNKNOWN")
        assertTrue(CapabilityRegistry.supportsAction(unknown, "set_rgb"))
    }
}
