package com.pai.android.agent.skills.forge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForgePlannerTest {

    private fun draftJson(
        id: String = "Weather Pro",
        code: String = "print('ok')",
        triggers: String = "[\"погода\"]",
        capabilities: String = "[]",
        tests: String = "[{\"input\":\"test\",\"expected_contains\":\"ok\"}]"
    ): String = """
        {
          "id": "$id",
          "name": "Weather Pro",
          "description": "Shows weather",
          "triggers": $triggers,
          "capabilities": $capabilities,
          "code": "$code",
          "tests": $tests,
          "smoke_input": "test"
        }
    """.trimIndent()

    @Test
    fun `parses a valid draft`() {
        val outcome = ForgePlanner.parseDraft("узнать погоду", null, draftJson())
        val draft = outcome.draft
        assertNotNull(draft)
        assertEquals("weather_pro", draft!!.id)
        assertEquals("Weather Pro", draft.name)
        assertEquals(1, draft.tests.size)
        assertEquals("test", draft.tests[0].input)
        assertEquals("ok", draft.tests[0].expectedContains)
        assertEquals(listOf("погода"), draft.triggers)
        assertTrue(draft.capabilities.isEmpty())
    }

    @Test
    fun `strips markdown code fences`() {
        val json = draftJson(code = "```python\\nprint('ok')\\n```")
        val draft = ForgePlanner.parseDraft("погода", null, json).draft
        assertEquals("print('ok')", draft?.code)
    }

    @Test
    fun `parses manifest and script delimited format`() {
        val text = """
            ---MANIFEST---
            {"id":"weather","name":"Weather","description":"d","triggers":["погода"],"capabilities":[],"tests":[{"input":"x","expected_contains":"ok"}]}
            ---SCRIPT---
            ```python
            print('ok')
            ```
        """.trimIndent()
        val draft = ForgePlanner.parseDraft("погода", null, text).draft
        assertNotNull(draft)
        assertEquals("weather", draft!!.id)
        assertEquals("print('ok')", draft.code)
        assertEquals(1, draft.tests.size)
    }

    @Test
    fun `prompts stay source-agnostic`() {
        val draft = ForgePlanner.parseDraft(
            "получить данные из источника X",
            null,
            draftJson()
        ).draft!!
        val generation = ForgePlanner.buildGenerationPrompt(
            goal = "получить данные из источника X",
            nameHint = null,
            research = "official docs"
        )
        val review = ForgePlanner.buildReviewPrompt(
            goal = "получить данные из источника X",
            draft = draft,
            research = "official docs"
        )
        for (name in listOf("LME", "COMEX", "Yahoo", "Stooq")) {
            assertFalse("generation prompt mentions $name", generation.contains(name))
            assertFalse("review prompt mentions $name", review.contains(name))
        }
    }

    @Test
    fun `rejects missing tests`() {
        val json = """
            {"id":"x","name":"X","description":"d","triggers":["x"],"code":"print(1)"}
        """.trimIndent()
        val outcome = ForgePlanner.parseDraft("сделай навык", null, json)
        assertNull(outcome.draft)
        assertTrue(outcome.error!!.contains("тест", ignoreCase = true))
    }

    @Test
    fun `rejects empty or oversized code`() {
        assertNull(ForgePlanner.parseDraft("погода", null, draftJson(code = "")).draft)
        val huge = "x".repeat(20_001)
        val outcome = ForgePlanner.parseDraft("погода", null, draftJson(code = huge))
        assertNull(outcome.draft)
        assertTrue(outcome.error!!.contains("большой", ignoreCase = true))
    }

    @Test
    fun `parses typed parameters and typed tests`() {
        val json = """
            {
              "id": "miles_converter",
              "name": "Miles Converter",
              "description": "converts miles",
              "triggers": ["мили"],
              "capabilities": [],
              "parameters": {
                "type": "object",
                "properties": {
                  "value": {"type": "number"},
                  "from_unit": {"enum": ["miles", "kilometers"]}
                },
                "required": ["value", "from_unit"]
              },
              "code": "print(params['value'])",
              "tests": [
                {
                  "input": "215 miles",
                  "params": {"value": 215, "from_unit": "miles"},
                  "expected_contains": "215"
                }
              ]
            }
        """.trimIndent()
        val draft = ForgePlanner.parseDraft("переведи мили", null, json).draft
        assertNotNull(draft)
        assertTrue(draft!!.parametersSchema.contains("\"value\""))
        assertEquals(1, draft.tests.size)
        assertTrue(draft.tests[0].paramsJson.contains("215"))
    }

    @Test
    fun `rejects an invalid parameters schema`() {
        val json = """
            {
              "id": "bad",
              "name": "Bad",
              "description": "bad",
              "triggers": ["bad"],
              "parameters": [],
              "code": "print(1)",
              "tests": [{"input": "x", "expected_contains": "1"}]
            }
        """.trimIndent()
        val outcome = ForgePlanner.parseDraft("bad", null, json)
        assertNull(outcome.draft)
        assertTrue(outcome.error!!.contains("parameters", ignoreCase = true))
    }

    @Test
    fun `rejects unknown capabilities`() {
        val outcome = ForgePlanner.parseDraft(
            "погода",
            null,
            draftJson(capabilities = "[\"network\",\"root\"]")
        )
        assertNull(outcome.draft)
        assertTrue(outcome.error!!.contains("capability", ignoreCase = true))
    }

    @Test
    fun `rejects when all triggers are reserved and goal has no fallback`() {
        val outcome = ForgePlanner.parseDraft(
            "навык",
            null,
            draftJson(triggers = "[\"weather\",\"skill\"]")
        )
        assertNull(outcome.draft)
        assertNotNull(outcome.error)
    }

    @Test
    fun `uses safe fallback triggers and warns about rejected ones`() {
        val outcome = ForgePlanner.parseDraft(
            "навык погоды",
            null,
            draftJson(triggers = "[\"weather\",\"навык\"]")
        )
        val draft = outcome.draft
        assertNotNull(draft)
        assertTrue(draft!!.triggers.isNotEmpty())
        assertTrue(draft.warnings.any { it.contains("Отброшены") })
    }

    @Test
    fun `review parses true and false`() {
        val good = ForgePlanner.parseReview("""{"matches_goal":true,"reason":"ok"}""")
        assertTrue(good.matches)
        assertNull(good.error)

        val bad = ForgePlanner.parseReview("""{"matches_goal":false,"reason":"не то"}""")
        assertTrue(!bad.matches)
        assertEquals("не то", bad.reason)
    }

    @Test
    fun `review fails closed on malformed JSON`() {
        val outcome = ForgePlanner.parseReview("not json")
        assertNotNull(outcome.error)
        assertTrue(!outcome.matches)
    }

    @Test
    fun `sanitize id keeps snake case and prefixes digits`() {
        assertEquals("weather_pro", ForgePlanner.sanitizeId("Weather Pro"))
        assertEquals("forged_123", ForgePlanner.sanitizeId("123"))
        assertEquals("forged_skill", ForgePlanner.sanitizeId(""))
    }
}
