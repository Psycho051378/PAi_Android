package com.pai.android.data.graph

import com.pai.android.data.model.GraphQueryPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryGraphQueryParserTest {

    private fun plan(query: String): GraphQueryPlan =
        requireNotNull(MemoryGraphQueryParser.plan(query)) { "No plan for: $query" }

    @Test
    fun wifeNameQueryBuildsSpousePath() {
        val plan = plan("Как зовут мою жену?")
        assertTrue(plan.paths.contains(listOf("spouse")))
        assertEquals(MemoryAttributeKeys.NAME, plan.attribute)
    }

    @Test
    fun wifeAddressQueryBuildsSpousePath() {
        val plan = plan("Где живёт жена?")
        assertTrue(plan.paths.contains(listOf("spouse")))
        assertEquals(MemoryAttributeKeys.ADDRESS, plan.attribute)
    }

    @Test
    fun motherInLawHasDirectAndSpousePaths() {
        val plan = plan("Как зовут свекровь?")
        assertTrue(plan.paths.contains(listOf("mother_in_law")))
        assertTrue(plan.paths.contains(listOf("spouse", "mother")))
        assertEquals(MemoryAttributeKeys.NAME, plan.attribute)
    }

    @Test
    fun stepDaughterHasStepchildPath() {
        val plan = plan("Как зовут падчерицу?")
        assertTrue(plan.paths.any { it == listOf("stepchild") || it == listOf("spouse", "daughter") })
        assertEquals(MemoryAttributeKeys.NAME, plan.attribute)
    }

    @Test
    fun possessiveChainIsReversed() {
        val wifeMother = plan("Как зовут маму жены?")
        assertTrue(wifeMother.paths.contains(listOf("spouse", "mother")))
        assertTrue(wifeMother.paths.contains(listOf("mother_in_law")))

        val brotherWife = plan("Как зовут жену брата?")
        assertTrue(brotherWife.paths.contains(listOf("brother", "spouse")))
    }

    @Test
    fun unknownTermFallsThroughToLlm() {
        assertNull(MemoryGraphQueryParser.plan("Кто моя свояченица?"))
        assertTrue(MemoryGraphQueryParser.isGraphQuestion("Кто моя свояченица?"))
    }
}
