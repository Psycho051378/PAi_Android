package com.pai.android.agent.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SkillManifestCodecTest {

    private val manifest = SkillManifest(
        id = "weather",
        name = "Погода",
        version = "1.2.0",
        description = "Shows weather",
        author = "PAi self-forged",
        instructions = "show weather",
        type = "python",
        mainScript = "weather.py",
        triggers = listOf("погода", "weather"),
        skip_words = listOf("пожалуйста"),
        timeout = 45,
        params = mapOf("city" to "string"),
        enabled = false,
        sha256 = "abc",
        parametersSchema = """{"type":"object","properties":{"city":{"type":"string"}},"required":["city"]}""",
        tests = listOf(
            SkillTestCase(
                "Moscow",
                "temperature",
                """{"city":"Moscow"}"""
            )
        ),
        capabilities = listOf("network"),
        signature = "sig"
    )

    @Test
    fun `round trips all fields`() {
        val json = SkillManifestCodec.toJson(manifest)
        val parsed = SkillManifestCodec.fromJson(json)
        assertNotNull(parsed)
        assertEquals(manifest, parsed)
    }

    @Test
    fun `falls back to file name when id is missing`() {
        val parsed = SkillManifestCodec.fromJson(
            """{"name":"Old skill","instructions":"x","type":"python","mainScript":"old.py"}""",
            fallbackId = "old"
        )
        assertNotNull(parsed)
        assertEquals("old", parsed!!.id)
        assertEquals("Old skill", parsed.name)
        assertFalse(parsed.enabled.not())
    }

    @Test
    fun `old manifests get empty new fields`() {
        val parsed = SkillManifestCodec.fromJson(
            """{"id":"old","name":"Old","instructions":"x"}""",
            fallbackId = "ignored"
        )!!
        assertEquals(emptyList<SkillTestCase>(), parsed.tests)
        assertEquals(emptyList<String>(), parsed.capabilities)
        assertEquals("", parsed.signature)
        assertEquals("php", parsed.type)
        assertEquals(30, parsed.timeout)
    }

    @Test
    fun `returns null without id or fallback`() {
        assertNull(SkillManifestCodec.fromJson("""{"name":"x"}""", fallbackId = ""))
    }
}
