package com.pai.android.agent.skills.home.detector

import com.pai.android.data.model.DeviceProtocol
import com.pai.android.data.model.DeviceType
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceTypeDetectorTest {

    @Test
    fun `xiaomi humidifier udp fingerprint maps to miio`() {
        val info = DeviceTypeDetector.detect(
            hostname = "",
            udpFingerprint = "xiaomi_humidifier"
        )

        assertEquals(DeviceType.HUMIDIFIER, info.deviceType)
        assertEquals(DeviceProtocol.MIIO, info.protocol)
    }

    @Test
    fun `zhimi hostname maps to miio humidifier`() {
        val info = DeviceTypeDetector.detect(hostname = "zhimi-humidifier-ca7")

        assertEquals(DeviceType.HUMIDIFIER, info.deviceType)
        assertEquals(DeviceProtocol.MIIO, info.protocol)
    }

    @Test
    fun `xiaomi plug stays manageable through miio`() {
        val info = DeviceTypeDetector.detect(
            hostname = "",
            udpFingerprint = "xiaomi_plug"
        )

        assertEquals(DeviceProtocol.MIIO, info.protocol)
    }
}
