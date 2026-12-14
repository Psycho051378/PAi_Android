package com.pai.android.agent.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpOAuthPkceTest {

    @Test
    fun challengeMatchesRfc7636Example() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"

        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            McpOAuthPkce.challenge(verifier)
        )
    }

    @Test
    fun generatedVerifierIsUrlSafe() {
        val verifier = McpOAuthPkce.verifier()

        assertTrue(verifier.length in 43..128)
        assertTrue(Regex("[A-Za-z0-9_-]+").matches(verifier))
        assertTrue(!verifier.contains("="))
    }
}
