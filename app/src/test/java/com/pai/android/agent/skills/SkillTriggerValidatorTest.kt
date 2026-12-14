package com.pai.android.agent.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillTriggerValidatorTest {

    @Test
    fun `accepts specific Russian and English triggers`() {
        assertTrue(SkillTriggerValidator.isValid("погода"))
        assertTrue(SkillTriggerValidator.isValid("курс валют"))
        assertTrue(SkillTriggerValidator.isValid("weather forecast"))
    }

    @Test
    fun `rejects stop words short strings and built-in names`() {
        assertFalse(SkillTriggerValidator.isValid("навык"))
        assertFalse(SkillTriggerValidator.isValid("skill"))
        assertFalse(SkillTriggerValidator.isValid("ok"))
        assertFalse(SkillTriggerValidator.isValid("123"))
        assertFalse(SkillTriggerValidator.isValid("weather"))
        assertFalse(SkillTriggerValidator.isValid("email"))
    }

    @Test
    fun `deduplicates triggers case-insensitively`() {
        val result = SkillTriggerValidator.validate(
            listOf("Погода", "погода", "weather forecast"),
            "навык погоды"
        )
        assertEquals(listOf("Погода", "weather forecast"), result.triggers)
        assertTrue(result.rejected.contains("weather forecast") == false)
    }

    @Test
    fun `falls back to meaningful words from the goal`() {
        val result = SkillTriggerValidator.validate(listOf("weather", "skill"), "навык прогноза погоды")
        assertNull(result.error)
        assertTrue(result.triggers.any { it.contains("погоды") })
        assertTrue(result.rejected.contains("weather"))
    }

    @Test
    fun `returns error when no safe trigger remains`() {
        val result = SkillTriggerValidator.validate(listOf("weather", "skill"), "навык")
        assertNotNull(result.error)
        assertTrue(result.triggers.isEmpty())
    }

    @Test
    fun `rejects line breaks and too long triggers`() {
        assertFalse(SkillTriggerValidator.isValid("погода\nзавтра"))
        assertFalse(SkillTriggerValidator.isValid("a".repeat(41)))
    }
}
