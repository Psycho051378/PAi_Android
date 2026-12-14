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
        assertEquals(OutputKind.FILE, fileStep.expectedOutput)
        assertTrue(plan.steps.last().skill == "ai_chat")
        assertEquals(OutputKind.TEXT, plan.steps.last().expectedOutput)
        assertTrue(plan.steps.filter { it.skill == "ai_chat" }
            .all { it.expectedOutput == OutputKind.TEXT })
    }

    @Test
    fun `ai chat code instruction is inferred as code`() {
        val plan = factory.fromPlanner(
            goal = "создай игру",
            plan = com.pai.android.agent.AgentPlan(
                requiresPlanning = true,
                steps = listOf(
                    com.pai.android.agent.PlannerStep(
                        skillName = "ai_chat",
                        params = mapOf("query" to "Напиши Python-скрипт игры")
                    )
                )
            )
        )
        assertEquals(OutputKind.CODE, plan.steps.single().expectedOutput)
    }

    @Test
    fun `office document create uses document verification`() {
        val plan = factory.fromPlanner(
            goal = "создай excel",
            plan = com.pai.android.agent.AgentPlan(
                requiresPlanning = true,
                steps = listOf(
                    com.pai.android.agent.PlannerStep(
                        skillName = "office",
                        params = mapOf(
                            "document" to mapOf(
                                "operation" to "create",
                                "format" to "xlsx",
                                "content" to mapOf(
                                    "sheets" to listOf(
                                        mapOf("columns" to listOf("A"), "rows" to listOf(listOf("x")))
                                    )
                                )
                            )
                        )
                    )
                )
            )
        )
        assertEquals(
            VerificationSpec.TYPE_DOCUMENT,
            plan.steps.single().verification.type
        )
    }

    @Test
    fun `office document read stays a read step`() {
        val plan = factory.fromPlanner(
            goal = "прочитай excel",
            plan = com.pai.android.agent.AgentPlan(
                requiresPlanning = true,
                steps = listOf(
                    com.pai.android.agent.PlannerStep(
                        skillName = "office",
                        params = mapOf(
                            "document" to mapOf(
                                "operation" to "read",
                                "format" to "xlsx",
                                "path" to "a.xlsx"
                            )
                        )
                    )
                )
            )
        )
        assertEquals(StepEffect.READ, plan.steps.single().effect)
        assertEquals(
            VerificationSpec.TYPE_NON_EMPTY,
            plan.steps.single().verification.type
        )
    }

    @Test
    fun `audio transcribe file gets a long timeout and text verification`() {
        val plan = factory.fromPlanner(
            goal = "сделай транскрипцию этой записи",
            plan = com.pai.android.agent.AgentPlan(
                requiresPlanning = true,
                steps = listOf(
                    com.pai.android.agent.PlannerStep(
                        skillName = "audio",
                        params = mapOf(
                            "command" to "transcribe_file",
                            "path" to "/storage/emulated/0/Android/data/com.pai.android/files/workspace/audio/a.m4a"
                        )
                    )
                )
            )
        )
        val step = plan.steps.single()
        assertEquals("transcribe_file", step.params["command"])
        assertEquals(StepEffect.EXTERNAL, step.effect)
        assertEquals(RiskLevel.HIGH, step.risk)
        assertEquals(600_000L, step.timeoutMs)
        assertEquals(VerificationSpec.TYPE_NON_EMPTY, step.verification.type)
    }

    @Test
    fun `deep research start verifies a report file`() {
        val plan = factory.fromPlanner(
            goal = "исследуй рынок",
            plan = com.pai.android.agent.AgentPlan(
                requiresPlanning = true,
                steps = listOf(
                    com.pai.android.agent.PlannerStep(
                        skillName = "deep_research",
                        params = mapOf(
                            "action" to "start",
                            "question" to "рынок",
                            "formats" to listOf("md", "html")
                        )
                    )
                )
            )
        )
        assertEquals(
            VerificationSpec.TYPE_DOCUMENT,
            plan.steps.single().verification.type
        )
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
