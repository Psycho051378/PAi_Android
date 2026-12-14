package com.pai.android.agent.skills.home.mqtt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MqttStateParserTest {

    private val binding = MqttDeviceBinding(
        deviceIp = "192.168.1.42",
        commandTopic = "home/lamp/set",
        stateTopic = "home/lamp/state",
        onPayload = "ON",
        offPayload = "OFF"
    )

    @Test
    fun `plain on off payloads`() {
        assertEquals(true, MqttStateParser.parse("ON", binding)?.power)
        assertEquals(false, MqttStateParser.parse("off", binding)?.power)
        assertEquals(true, MqttStateParser.parse("1", binding)?.power)
    }

    @Test
    fun `custom payloads from binding`() {
        val custom = binding.copy(onPayload = "{\"on\":true}", offPayload = "{\"on\":false}")
        assertEquals(
            true,
            MqttStateParser.parse("""{"on":true}""", custom)?.power
        )
        assertEquals(
            false,
            MqttStateParser.parse("""{"on":false}""", custom)?.power
        )
    }

    @Test
    fun `json state and percent brightness`() {
        val state = MqttStateParser.parse(
            """{"state":"ON","brightness":128}""",
            binding
        )
        assertEquals(true, state?.power)
        assertEquals(50, state?.brightness)
    }

    @Test
    fun `json brightness pct is direct`() {
        val state = MqttStateParser.parse(
            """{"state":"OFF","brightness_pct":37}""",
            binding
        )
        assertEquals(false, state?.power)
        assertEquals(37, state?.brightness)
    }

    @Test
    fun `plain numeric payload is brightness`() {
        assertEquals(75, MqttStateParser.parse("75", binding)?.brightness)
    }

    @Test
    fun `unknown payload is not guessed`() {
        assertNull(MqttStateParser.parse("temperature=23", binding))
        assertNull(MqttStateParser.parse("", binding))
        assertNull(MqttStateParser.parse(null, binding))
    }
}
