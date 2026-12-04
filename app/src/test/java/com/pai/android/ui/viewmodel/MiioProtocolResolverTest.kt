package com.pai.android.ui.viewmodel

import com.pai.android.data.model.DeviceProtocol
import com.pai.android.data.model.SmartHomeDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiioProtocolResolverTest {

    private fun device(
        type: String,
        protocol: String,
        metadata: String = "{}"
    ) = SmartHomeDevice(
        networkId = "n1",
        mac = "84:46:93:DE:76:FD",
        ip = "192.168.0.179",
        deviceType = type,
        protocol = protocol,
        metadata = metadata
    )

    @Test
    fun `humidifier with unknown protocol becomes miio after token`() {
        assertEquals(
            DeviceProtocol.MIIO.name,
            resolveMiioProtocol(device("HUMIDIFIER", "UNKNOWN"))
        )
    }

    @Test
    fun `humidifier detected as generic http becomes miio after token`() {
        assertEquals(
            DeviceProtocol.MIIO.name,
            resolveMiioProtocol(device("HUMIDIFIER", "GENERIC_HTTP"))
        )
    }

    @Test
    fun `vacuum keeps roborock protocol`() {
        assertEquals(
            DeviceProtocol.ROBOROCK.name,
            resolveMiioProtocol(device("VACUUM", "ROBOROCK"))
        )
    }

    @Test
    fun `known yeelight light is not forced to miio`() {
        assertEquals(
            DeviceProtocol.YEELIGHT.name,
            resolveMiioProtocol(device("LIGHT", "YEELIGHT"))
        )
    }

    @Test
    fun `humidifier model promotes generic record to miio`() {
        assertEquals(
            DeviceProtocol.MIIO.name,
            resolveMiioProtocol(
                deviceType = "OTHER",
                protocol = "GENERIC_HTTP",
                model = "zhimi.humidifier.ca6"
            )
        )
    }

    @Test
    fun `token must be 32 hex characters`() {
        assertTrue(isValidMiioToken("0123456789abcdef0123456789abcdef"))
        assertFalse(isValidMiioToken("0123456789abcdef"))
        assertFalse(isValidMiioToken("z123456789abcdef0123456789abcdef"))
        assertFalse(isValidMiioToken(""))
    }
}
