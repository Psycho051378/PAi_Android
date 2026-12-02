package com.pai.android.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentPlanQualityTest {

    private val fileQuery = "найди курс доллара и евро, сравни и сохрани вывод в файл"

    private fun plan(vararg steps: PlannerStep) = AgentPlan(
        requiresPlanning = true,
        steps = steps.toList()
    )

    @Test
    fun `save to file is detected`() {
        assertTrue(AgentPlanQuality.requiresFileOutput(fileQuery))
        assertTrue(AgentPlanQuality.requiresFileOutput("save the report to file report.md"))
        assertFalse(AgentPlanQuality.requiresFileOutput("сохрани это в памяти"))
        assertFalse(AgentPlanQuality.requiresFileOutput("найди курс доллара"))
    }

    @Test
    fun `code generation step is rejected for a text task`() {
        val bad = plan(
            PlannerStep(
                skillName = "ai_chat",
                params = mapOf("query" to "Напиши Python-скрипт, который найдёт курс и сохранит отчёт"),
                outputVariable = "report"
            ),
            PlannerStep(
                skillName = "file_system",
                params = mapOf(
                    "command" to "write_file",
                    "path" to "report.md",
                    "content" to "{report}"
                ),
                outputVariable = "saved"
            )
        )
        assertNotNull(AgentPlanQuality.issue(fileQuery, bad))
    }

    @Test
    fun `save task without a file step is rejected`() {
        val bad = plan(
            PlannerStep(
                skillName = "web_search",
                params = mapOf("command" to "web_search", "query" to "курс доллара"),
                outputVariable = "rates"
            ),
            PlannerStep(
                skillName = "ai_chat",
                params = mapOf("query" to "Сравни курсы: {rates}"),
                outputVariable = "report"
            )
        )
        assertNotNull(AgentPlanQuality.issue(fileQuery, bad))
    }

    @Test
    fun `proper text and file plan is accepted`() {
        val good = plan(
            PlannerStep(
                skillName = "web_search",
                params = mapOf("command" to "web_search", "query" to "курс доллара"),
                outputVariable = "rates"
            ),
            PlannerStep(
                skillName = "ai_chat",
                params = mapOf("query" to "Подготовь готовый текст отчёта: {rates}"),
                outputVariable = "report"
            ),
            PlannerStep(
                skillName = "file_system",
                params = mapOf(
                    "command" to "write_file",
                    "path" to "report.md",
                    "content" to "{report}"
                ),
                outputVariable = "saved"
            )
        )
        assertNull(AgentPlanQuality.issue(fileQuery, good))
    }

    @Test
    fun `file content reference without a prepared result is rejected`() {
        val bad = plan(
            PlannerStep(
                skillName = "ai_chat",
                params = mapOf("query" to "Подготовь текст отчёта"),
                outputVariable = null
            ),
            PlannerStep(
                skillName = "file_system",
                params = mapOf(
                    "command" to "write_file",
                    "path" to "report.md",
                    "content" to "{report}"
                ),
                outputVariable = "saved"
            )
        )
        assertNotNull(AgentPlanQuality.issue(fileQuery, bad))
    }

    @Test
    fun `typed code step is rejected for a text task`() {
        val bad = plan(
            PlannerStep(
                skillName = "ai_chat",
                params = mapOf("query" to "Подготовь результат"),
                expectedOutput = com.pai.android.agent.runtime.OutputKind.CODE
            )
        )
        assertNotNull(AgentPlanQuality.issue(fileQuery, bad))
    }

    @Test
    fun `legacy agent query is rejected for a file task`() {
        val bad = plan(
            PlannerStep(
                skillName = "agent_query",
                params = mapOf("query" to fileQuery),
                outputVariable = "legacy"
            ),
            PlannerStep(
                skillName = "file_system",
                params = mapOf(
                    "command" to "write_file",
                    "path" to "report.md",
                    "content" to "{legacy}"
                ),
                outputVariable = "saved"
            )
        )
        assertNotNull(AgentPlanQuality.issue(fileQuery, bad))
    }

    @Test
    fun `web search and output path are detected`() {
        assertTrue(AgentPlanQuality.needsWebSearch(fileQuery))
        assertTrue(AgentPlanQuality.suggestOutputPath(fileQuery).endsWith(".md"))
        assertEquals("rates.csv", AgentPlanQuality.suggestOutputPath("сохрани данные в файл rates.csv"))
    }

    @Test
    fun `project build is rejected for a report task`() {
        val bad = plan(
            PlannerStep(
                skillName = "project_build",
                params = mapOf("goal" to "найди курс и сохрани в файл"),
                outputVariable = "project"
            )
        )
        assertNotNull(AgentPlanQuality.issue(fileQuery, bad))
    }

    @Test
    fun `explicit no-code request is a text task`() {
        val query = "напиши отчёт без кода, сохрани в файл"
        assertFalse(AgentPlanQuality.isCodeTask(query))
        val good = plan(
            PlannerStep(
                skillName = "ai_chat",
                params = mapOf("query" to "Подготовь текст отчёта"),
                outputVariable = "report"
            ),
            PlannerStep(
                skillName = "file_system",
                params = mapOf(
                    "command" to "write_file",
                    "path" to "report.md",
                    "content" to "{report}"
                ),
                outputVariable = "saved"
            )
        )
        assertNull(AgentPlanQuality.issue(query, good))
    }

    @Test
    fun `code request may contain a code step`() {
        val query = "создай игру тетрис на html"
        val codePlan = plan(
            PlannerStep(
                skillName = "ai_chat",
                params = mapOf("query" to "Напиши HTML и JavaScript код игры"),
                outputVariable = "code"
            )
        )
        assertNull(AgentPlanQuality.issue(query, codePlan))
    }
}
