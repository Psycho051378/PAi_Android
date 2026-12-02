package com.pai.android.agent.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentPlanFactoryTest {

    private val factory = AgentPlanFactory(AgentActionPolicy())

    @Test
    fun `file fallback does not use opaque agent query`() {
        val plan = factory.fallbackFor(
            goal = "найди курс доллара и евро, сохрани вывод в файл",
            query = "найди курс доллара и евро, сохрани вывод в файл"
        )

        assertFalse(plan.steps.any { it.skill == "agent_query" })
        assertTrue(plan.steps.any { it.skill == "ai_chat" })
        val fileStep = plan.steps.first { it.skill == "file_system" }
        assertEquals("write_file", fileStep.params["command"])
        assertEquals("{report}", fileStep.params["content"])
        assertTrue(fileStep.params["path"].toString().endsWith(".md"))
        assertEquals(VerificationSpec.TYPE_FILE_EXISTS, fileStep.verification.type)
        assertTrue(plan.steps.last().skill == "ai_chat")
    }

    @Test
    fun `ordinary fallback stays on legacy agent query`() {
        val plan = factory.fallbackFor(
            goal = "ответь на вопрос",
            query = "ответь на вопрос"
        )
        assertEquals(listOf("agent_query"), plan.steps.map { it.skill })
    }
}
