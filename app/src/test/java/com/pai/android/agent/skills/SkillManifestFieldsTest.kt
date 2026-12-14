package com.pai.android.agent.skills

import org.junit.Assert.assertEquals
import org.junit.Test

class SkillManifestFieldsTest {

    @Test
    fun `keeps explicit manifest id`() {
        assertEquals("weather", SkillManifestFields.resolveId("weather", "file_name"))
    }

    @Test
    fun `falls back to file name for old manifests without id`() {
        assertEquals("weather", SkillManifestFields.resolveId("", "weather"))
        assertEquals("weather", SkillManifestFields.resolveId(null, "weather"))
    }

    @Test
    fun `trims whitespace`() {
        assertEquals("weather", SkillManifestFields.resolveId("  weather  ", "fallback"))
    }

    @Test
    fun `human name falls back to id`() {
        assertEquals("Погода", SkillManifestFields.resolveName("Погода", "weather"))
        assertEquals("weather", SkillManifestFields.resolveName("", "weather"))
        assertEquals("weather", SkillManifestFields.resolveName(null, "weather"))
    }
}
