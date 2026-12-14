package com.pai.android.agent.skills

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillTestEvaluatorTest {

    private val test = SkillTestCase("Moscow", "temperature")

    @Test
    fun `passes when output contains expected text`() {
        val result = SkillTestEvaluator.evaluate(
            test,
            runOk = true,
            output = "Current temperature: +5",
            error = null
        )
        assertTrue(result.passed)
    }

    @Test
    fun `comparison ignores case and whitespace`() {
        val result = SkillTestEvaluator.evaluate(
            test,
            runOk = true,
            output = "CURRENT\n  TEMPERATURE +5",
            error = null
        )
        assertTrue(result.passed)
    }

    @Test
    fun `fails on execution error or empty output`() {
        assertFalse(
            SkillTestEvaluator.evaluate(test, false, "", "boom").passed
        )
        assertFalse(
            SkillTestEvaluator.evaluate(test, true, "   ", null).passed
        )
    }

    @Test
    fun `fails when expected text is absent`() {
        val result = SkillTestEvaluator.evaluate(
            test,
            runOk = true,
            output = "sunny",
            error = null
        )
        assertFalse(result.passed)
    }
}
