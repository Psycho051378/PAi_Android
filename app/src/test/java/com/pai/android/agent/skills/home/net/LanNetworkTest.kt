package com.pai.android.agent.skills.home.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanNetworkTest {

    @Test
    fun derivesSubnetBroadcastAddress() {
        assertEquals("192.168.1.255", LanNetwork.broadcastAddressFor("192.168.1.42"))
        assertEquals("10.0.0.255", LanNetwork.broadcastAddressFor("10.0.0.7"))
        assertEquals("10.0.255.255", LanNetwork.subnetBroadcast("10.0.12.7", 16))
        assertEquals("192.168.15.255", LanNetwork.subnetBroadcast("192.168.8.1", 20))
    }

    @Test
    fun rejectsInvalidIpv4() {
        assertNull(LanNetwork.broadcastAddressFor("not-an-ip"))
        assertNull(LanNetwork.broadcastAddressFor("192.168.1.999"))
    }
}
