package com.pai.android.agent.skills.home.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ControlIntentParserTest {

    @Test
    fun `target humidity is not confused with brightness`() {
        val intent = ControlIntentParser.parse("поставь влажность 50%")
        assertNotNull(intent)
        assertEquals("set_humidity", intent!!.action)
        assertEquals("HUMIDIFIER", intent.targetType)
        assertEquals(50, intent.params["level"])
    }

    @Test
    fun `room is parsed from a light command`() {
        val intent = ControlIntentParser.parse("включи свет в коридоре через 1 минуту")
        assertEquals("turn_on", intent?.action)
        assertEquals("LIGHT", intent?.targetType)
        assertEquals("коридоре", intent?.targetRoom)
    }

    @Test
    fun `room is not invented when absent`() {
        val intent = ControlIntentParser.parse("включи свет")
        assertEquals("turn_on", intent?.action)
        assertEquals(null, intent?.targetRoom)
    }

    @Test
    fun `humidity question is status`() {
        val intent = ControlIntentParser.parse("какая влажность в спальне")
        assertEquals("get_status", intent?.action)
        assertEquals("HUMIDIFIER", intent?.targetType)
    }

    @Test
    fun `humidifier percent means target humidity`() {
        val intent = ControlIntentParser.parse("увлажнитель на 40%")
        assertEquals("set_humidity", intent?.action)
        assertEquals("HUMIDIFIER", intent?.targetType)
        assertEquals(40, intent?.params?.get("level"))
    }

    @Test
    fun `humidifier mode is parsed`() {
        val intent = ControlIntentParser.parse("поставь режим ночь")
        assertEquals("set_mode", intent?.action)
        assertEquals("sleep", intent?.params?.get("mode"))
    }

    @Test
    fun `english mode preposition is skipped`() {
        val intent = ControlIntentParser.parse("set mode to sleep")
        assertEquals("set_mode", intent?.action)
        assertEquals("sleep", intent?.params?.get("mode"))
    }

    @Test
    fun `warmer light maps to color temperature`() {
        val intent = ControlIntentParser.parse("сделай свет в спальне теплее")
        assertEquals("set_color_temp", intent?.action)
        assertEquals("LIGHT", intent?.targetType)
        assertEquals(3000, intent?.params?.get("temp"))
    }

    @Test
    fun `plain humidifier power stays power`() {
        val intent = ControlIntentParser.parse("включи увлажнитель")
        assertEquals("turn_on", intent?.action)
        assertEquals("HUMIDIFIER", intent?.targetType)
    }

    @Test
    fun `yandex scenario name is parsed`() {
        val intent = ControlIntentParser.parse("запусти сценарий Утро")
        assertEquals("run_scenario", intent?.action)
        assertEquals("утро", intent?.targetName)
    }

    @Test
    fun `volume and mute are parsed`() {
        val volume = ControlIntentParser.parse("громкость 50")
        assertEquals("set_volume", volume?.action)
        assertEquals(50, volume?.params?.get("level"))

        val mute = ControlIntentParser.parse("выключи звук")
        assertEquals("toggle", mute?.action)
        assertEquals("mute", mute?.params?.get("instance"))
    }

    @Test
    fun `target temperature is parsed`() {
        val intent = ControlIntentParser.parse("поставь температуру 23")
        assertEquals("set_temperature", intent?.action)
        assertEquals(23, intent?.params?.get("level"))
    }
}
