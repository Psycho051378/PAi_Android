package com.pai.android.agent.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkEgressPolicyTest {

    @Test
    fun `network skills are blocked only when the switch is off`() {
        assertTrue(NetworkEgressPolicy.allows("web_search", networkEnabled = true))
        assertFalse(NetworkEgressPolicy.allows("web_search", networkEnabled = false))
        assertFalse(NetworkEgressPolicy.allows("mcp_some_tool", networkEnabled = false))
        assertFalse(NetworkEgressPolicy.allows("ext_converter", networkEnabled = false))
    }

    @Test
    fun `local skills stay available with network off`() {
        assertTrue(NetworkEgressPolicy.allows("file_system", networkEnabled = false))
        assertTrue(NetworkEgressPolicy.allows("data", networkEnabled = false))
        assertTrue(NetworkEgressPolicy.allows("vision", networkEnabled = false))
        assertTrue(NetworkEgressPolicy.allows("memory", networkEnabled = false))
    }
}
