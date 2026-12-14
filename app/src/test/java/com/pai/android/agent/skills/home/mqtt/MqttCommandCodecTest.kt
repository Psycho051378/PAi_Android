package com.pai.android.agent.skills.home.mqtt

import org.junit.Assert.assertEquals
import org.junit.Test

class MqttCommandCodecTest {

    @Test
    fun `normalizeHost strips schemes path and spaces`() {
        assertEquals("192.168.1.10", MqttCommandCodec.normalizeHost("  192.168.1.10  "))
        assertEquals("broker.local", MqttCommandCodec.normalizeHost("tcp://broker.local:1883"))
        assertEquals("broker.local", MqttCommandCodec.normalizeHost("ssl://broker.local/"))
        assertEquals("[::1]", MqttCommandCodec.normalizeHost("tcp://[::1]:1883"))
        assertEquals("fe80::1", MqttCommandCodec.normalizeHost("fe80::1"))
    }

    @Test
    fun `brightness replaces placeholder and clamps`() {
        assertEquals(
            """{"brightness":42}""",
            MqttCommandCodec.brightnessPayload("""{"brightness":{value}}""", 42)
        )
        assertEquals("level=100", MqttCommandCodec.brightnessPayload("level={value}", 120))
        assertEquals("level=0", MqttCommandCodec.brightnessPayload("level={value}", -3))
    }

    @Test
    fun `empty brightness template uses default json`() {
        assertEquals(
            """{"brightness":55}""",
            MqttCommandCodec.brightnessPayload("", 55)
        )
    }

}
