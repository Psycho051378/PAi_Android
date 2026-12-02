package com.pai.android.agent.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HybridPlanParserTest {

    private val skills = setOf("web_search", "weather", "ai_chat")

    @Test
    fun parsesGraphAndKeepsSynthesisLast() {
        val result = HybridPlanParser.parse(
            jsonText = """
                {"goal":"test","steps":[
                  {"id":"s2","kind":"cloud","goal":"analyze","depends_on":["s1"]},
                  {"id":"s1","kind":"tool","skill":"web_search","goal":"search","params":{"query":"x"},"depends_on":[]},
                  {"id":"s3","kind":"synthesis","goal":"compose","depends_on":["s1","s2"]}
                ]}
            """.trimIndent(),
            fallbackGoal = "fallback",
            knownSkills = skills,
            localAvailable = true
        )
        assertNotNull(result)
        assertEquals(listOf("s1", "s2", "s3"), result!!.steps.map { it.id })
        assertEquals("synthesis", result.steps.last().kind)
    }

    @Test
    fun addsSynthesisWhenPlannerForgotIt() {
        val result = HybridPlanParser.parse(
            jsonText = """
                {"steps":[
                  {"id":"s1","kind":"cloud","goal":"answer"}
                ]}
            """.trimIndent(),
            fallbackGoal = "goal",
            knownSkills = skills,
            localAvailable = true
        )
        assertNotNull(result)
        assertEquals("synthesis", result!!.steps.last().kind)
        assertTrue(result.steps.last().dependsOn.contains("s1"))
    }

    @Test
    fun keepsExpectedOutputFromTheManager() {
        val result = HybridPlanParser.parse(
            jsonText = """
                {"steps":[
                  {"id":"s1","kind":"cloud","goal":"answer","output":"text"},
                  {"id":"s2","kind":"synthesis","goal":"compose","output":"text"}
                ]}
            """.trimIndent(),
            fallbackGoal = "goal",
            knownSkills = skills,
            localAvailable = true
        )
        assertNotNull(result)
        assertEquals("text", result!!.steps.first().output)
    }

    @Test
    fun rejectsCycle() {
        val result = HybridPlanParser.parse(
            jsonText = """
                {"steps":[
                  {"id":"s1","kind":"cloud","goal":"a","depends_on":["s2"]},
                  {"id":"s2","kind":"cloud","goal":"b","depends_on":["s1"]}
                ]}
            """.trimIndent(),
            fallbackGoal = "goal",
            knownSkills = skills,
            localAvailable = true
        )
        assertNull(result)
    }

    @Test
    fun rejectsUnknownTool() {
        val result = HybridPlanParser.parse(
            jsonText = """
                {"steps":[
                  {"id":"s1","kind":"tool","skill":"hack","goal":"x"},
                  {"id":"s2","kind":"synthesis","goal":"answer","depends_on":["s1"]}
                ]}
            """.trimIndent(),
            fallbackGoal = "goal",
            knownSkills = skills,
            localAvailable = true
        )
        assertNull(result)
    }

    @Test
    fun localStepFallsBackToCloudWhenLocalMissing() {
        val result = HybridPlanParser.parse(
            jsonText = """
                {"steps":[
                  {"id":"s1","kind":"local","goal":"extract"},
                  {"id":"s2","kind":"synthesis","goal":"answer","depends_on":["s1"]}
                ]}
            """.trimIndent(),
            fallbackGoal = "goal",
            knownSkills = skills,
            localAvailable = false
        )
        assertNotNull(result)
        assertEquals("cloud", result!!.steps.first().kind)
    }

    @Test
    fun privateLocalStepDoesNotLeakToCloud() {
        val result = HybridPlanParser.parse(
            jsonText = """
                {"steps":[
                  {"id":"s1","kind":"local","goal":"extract private","local_only":true},
                  {"id":"s2","kind":"synthesis","goal":"answer","depends_on":["s1"]}
                ]}
            """.trimIndent(),
            fallbackGoal = "goal",
            knownSkills = skills,
            localAvailable = false
        )
        assertNull(result)
    }
}
