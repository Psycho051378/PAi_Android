package com.pai.android.agent.skills

import org.junit.Assert.assertEquals
import org.junit.Test

class SkillQueryResolverTest {

    @Test
    fun `uses the original query when planner repeated a test input`() {
        assertEquals(
            "переведи 215 миль в километры",
            SkillQueryResolver.resolve(
                rawQuery = "10 miles",
                originalQuery = "переведи 215 миль в километры",
                testInputs = listOf("10 miles", "5 km")
            )
        )
    }

    @Test
    fun `uses original when planner copied an example from the description`() {
        assertEquals(
            "переведи 215 миль в километры",
            SkillQueryResolver.resolve(
                rawQuery = "10 miles",
                originalQuery = "переведи 215 миль в километры",
                testInputs = emptyList(),
                description = "Converts miles to km. Example: 10 miles = 16.09 km"
            )
        )
    }

    @Test
    fun `keeps a real user query even if it resembles a test input`() {
        assertEquals(
            "10 miles",
            SkillQueryResolver.resolve(
                rawQuery = "10 miles",
                originalQuery = "10 miles",
                testInputs = listOf("10 miles")
            )
        )
    }

    @Test
    fun `falls back to original when raw query is blank`() {
        assertEquals(
            "переведи 215 миль",
            SkillQueryResolver.resolve("", "переведи 215 миль", emptyList())
        )
    }

    @Test
    fun `keeps raw query when original is unavailable`() {
        assertEquals(
            "215 miles",
            SkillQueryResolver.resolve("215 miles", "", listOf("10 miles"))
        )
    }
}
