package com.pai.android.agent.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillSignatureTest {

    private val secret = "test-secret".toByteArray()

    private fun manifest(
        name: String = "Weather",
        triggers: List<String> = listOf("погода"),
        expected: String = "ok"
    ) = SkillManifest(
        id = "weather",
        name = name,
        version = "1.0.0",
        description = "Shows weather",
        author = "PAi self-forged",
        instructions = "show weather",
        type = "python",
        mainScript = "weather.py",
        triggers = triggers,
        enabled = false,
        sha256 = SkillSignature.sha256("print('ok')"),
        tests = listOf(SkillTestCase("test", expected)),
        capabilities = emptyList()
    )

    @Test
    fun `signs and verifies a manifest`() {
        val original = manifest()
        val signature = SkillSignature.hmacHex(secret, SkillSignature.payload(original))
        assertTrue(SkillSignature.verify(secret, original, signature))
    }

    @Test
    fun `detects changes in name triggers and tests`() {
        val original = manifest()
        val signature = SkillSignature.hmacHex(secret, SkillSignature.payload(original))

        assertFalse(SkillSignature.verify(secret, original.copy(name = "Other"), signature))
        assertFalse(
            SkillSignature.verify(secret, original.copy(triggers = listOf("weather")), signature)
        )
        assertFalse(
            SkillSignature.verify(secret, original.copy(tests = listOf(SkillTestCase("x", "y"))), signature)
        )
    }

    @Test
    fun `rejects blank and wrong signatures`() {
        val original = manifest()
        assertFalse(SkillSignature.verify(secret, original, ""))
        assertFalse(SkillSignature.verify(secret, original, "deadbeef"))
        assertFalse(SkillSignature.verify("other".toByteArray(), original, "deadbeef"))
    }

    @Test
    fun `sha256 is stable`() {
        assertEquals(SkillSignature.sha256("abc"), SkillSignature.sha256("abc"))
        assertTrue(SkillSignature.sha256("abc").matches(Regex("[0-9a-f]{64}")))
    }
}
