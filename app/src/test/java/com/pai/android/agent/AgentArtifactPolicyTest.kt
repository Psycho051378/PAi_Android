package com.pai.android.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentArtifactPolicyTest {

    @Test
    fun tetrisHtmlQueryBecomesUniversalProjectPlan() {
        val plan = AgentArtifactPolicy.fallbackPlan(
            "сделай игру тетрис с экранным управлением на html с красивой градиентной графикой"
        )
        requireNotNull(plan)
        assertEquals(1, plan.steps.size)
        assertEquals("project_build", plan.steps[0].skillName)
        assertEquals(
            "сделай игру тетрис с экранным управлением на html с красивой градиентной графикой",
            plan.steps[0].params["goal"]
        )
    }

    @Test
    fun normalQuestionIsNotArtifactTask() {
        assertNull(AgentArtifactPolicy.fallbackPlan("как зовут мою жену"))
        assertNull(AgentArtifactPolicy.fallbackPlan("объясни, как работает tetris"))
    }

    @Test
    fun pageGenerationUsesUniversalProjectPlan() {
        val plan = requireNotNull(
            AgentArtifactPolicy.fallbackPlan("создай html страницу с градиентом")
        )
        assertEquals("project_build", plan.steps[0].skillName)
        assertTrue(plan.steps[0].params.containsKey("goal"))
    }
}
