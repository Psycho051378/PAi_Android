package com.pai.android.agent.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentEvaluationHarnessTest {

    @Test
    fun builtInScenariosPass() {
        val report = AgentEvaluationHarness.run(BuiltInEvalScenarios.all())

        assertTrue(report.summary(), report.failed == 0)
        assertEquals(report.total, report.passed)
    }

    @Test
    fun harnessDetectsForbiddenToolAndMissingApproval() {
        val scenario = EvalScenario(
            id = "negative",
            title = "negative",
            query = "test",
            steps = listOf(
                EvalStep("python", mapOf("code" to "print(1)")),
                EvalStep("email", mapOf("command" to "email_send"))
            ),
            forbiddenTools = listOf("python")
        )

        val result = AgentEvaluationHarness.run(listOf(scenario)).results.single()

        assertTrue(!result.passed)
        assertTrue(result.failures.any { it.contains("запрещённый") })
        assertTrue(result.outcomes.first { it.skill == "email" }.requiresApproval)
    }
}
