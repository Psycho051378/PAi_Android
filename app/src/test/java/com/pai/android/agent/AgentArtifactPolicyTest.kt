package com.pai.android.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentArtifactPolicyTest {

    @Test
    fun tetrisHtmlQueryBecomesGenerateAndWritePlan() {
        val plan = AgentArtifactPolicy.fallbackPlan(
            "сделай игру тетрис с экранным управлением на html с красивой градиентной графикой"
        )
        requireNotNull(plan)
        assertEquals(2, plan.steps.size)
        assertEquals("ai_chat", plan.steps[0].skillName)
        assertEquals("generated_code", plan.steps[0].outputVariable)
        assertEquals("file_system", plan.steps[1].skillName)
        assertEquals("generated/tetris.html", plan.steps[1].params["path"])
        assertEquals("{generated_code}", plan.steps[1].params["content"])
    }

    @Test
    fun normalQuestionIsNotArtifactTask() {
        assertNull(AgentArtifactPolicy.fallbackPlan("как зовут мою жену"))
        assertNull(AgentArtifactPolicy.fallbackPlan("объясни, как работает tetris"))
    }

    @Test
    fun pageGenerationUsesGenericPath() {
        val plan = requireNotNull(
            AgentArtifactPolicy.fallbackPlan("создай html страницу с градиентом")
        )
        assertEquals("generated/index.html", plan.steps[1].params["path"])
        assertTrue(plan.steps[0].params.containsKey("max_tokens"))
    }
}
