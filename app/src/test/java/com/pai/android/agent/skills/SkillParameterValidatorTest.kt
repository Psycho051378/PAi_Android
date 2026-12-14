package com.pai.android.agent.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillParameterValidatorTest {

    private val converterSchema = """
        {
          "type": "object",
          "properties": {
            "value": {"type": "number"},
            "from_unit": {"enum": ["miles", "kilometers"]},
            "to_unit": {"enum": ["miles", "kilometers"]}
          },
          "required": ["value", "from_unit", "to_unit"]
        }
    """.trimIndent()

    @Test
    fun `accepts a matching typed payload`() {
        val result = SkillParameterValidator.validate(
            converterSchema,
            mapOf("value" to 215, "from_unit" to "miles", "to_unit" to "kilometers")
        )
        assertTrue(result.message(), result.ok)
    }

    @Test
    fun `reports missing required fields`() {
        val result = SkillParameterValidator.validate(
            converterSchema,
            mapOf("value" to 215)
        )
        assertFalse(result.ok)
        assertEquals(setOf("from_unit", "to_unit"), result.missing.toSet())
    }

    @Test
    fun `reports wrong types and enum values`() {
        val result = SkillParameterValidator.validate(
            converterSchema,
            mapOf("value" to "abc", "from_unit" to "metres", "to_unit" to "miles")
        )
        assertFalse(result.ok)
        assertTrue(result.invalid.any { it.contains("value") })
        assertTrue(result.invalid.any { it.contains("from_unit") })
    }

    @Test
    fun `blank schema means untyped and accepts anything`() {
        assertTrue(SkillParameterValidator.validate("", mapOf("query" to "hello")).ok)
    }

    @Test
    fun `rejects malformed schema`() {
        assertTrue(SkillParameterValidator.validateSchema("{}") == null)
        assertTrue(SkillParameterValidator.validateSchema("""{"type":"array"}""") != null)
        assertTrue(
            SkillParameterValidator.validateSchema(
                """{"type":"object","required":["x"],"properties":{}}"""
            ) != null
        )
        assertNull(SkillParameterValidator.validateSchema(converterSchema))
    }
}
