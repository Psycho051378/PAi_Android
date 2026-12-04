package com.pai.android.agent.skills.home.router

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VendorRouterDriversTest {

    @Test
    fun detectsKeeneticByBody() {
        assertEquals(
            RouterVendor.KEENETIC,
            VendorRouterDrivers.detectVendorFromSignals("<title>Keenetic</title>", "")
        )
    }

    @Test
    fun detectsKeeneticByHeader() {
        assertEquals(
            RouterVendor.KEENETIC,
            VendorRouterDrivers.detectVendorFromSignals("", "X-NDM-Realm: Keenetic")
        )
    }

    @Test
    fun detectsAsus() {
        assertEquals(
            RouterVendor.ASUS,
            VendorRouterDrivers.detectVendorFromSignals("<title>ASUS Wireless Router</title>", "")
        )
    }

    @Test
    fun detectsDLink() {
        assertEquals(
            RouterVendor.D_LINK,
            VendorRouterDrivers.detectVendorFromSignals("D-Link DIR-320", "")
        )
    }

    @Test
    fun detectsOpenWrt() {
        assertEquals(
            RouterVendor.OPENWRT,
            VendorRouterDrivers.detectVendorFromSignals("<title>LuCI - OpenWrt</title>", "")
        )
    }

    @Test
    fun detectsMikroTik() {
        assertEquals(
            RouterVendor.MIKROTIK,
            VendorRouterDrivers.detectVendorFromSignals("RouterOS v7", "")
        )
    }

    @Test
    fun detectsFritzBox() {
        assertEquals(
            RouterVendor.FRITZBOX,
            VendorRouterDrivers.detectVendorFromSignals("FRITZ!Box 7590", "")
        )
    }

    @Test
    fun detectsUniFi() {
        assertEquals(
            RouterVendor.UNIFI,
            VendorRouterDrivers.detectVendorFromSignals("UniFi OS", "")
        )
    }

    @Test
    fun detectsTpLink() {
        assertEquals(
            RouterVendor.TP_LINK,
            VendorRouterDrivers.detectVendorFromSignals("TP-Link Archer AX73", "")
        )
    }

    @Test
    fun returnsNullForUnknownRouter() {
        assertNull(VendorRouterDrivers.detectVendorFromSignals("Generic gateway", "Server: nginx"))
    }
}
