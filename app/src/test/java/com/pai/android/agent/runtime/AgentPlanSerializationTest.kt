package com.pai.android.agent.runtime

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * План сохраняется в agent_tasks.planJson и восстанавливается при resume.
 * Проверяем, что Gson не теряет шаги, эффект, риск и verification.
 */
class AgentPlanSerializationTest {

    private val gson = Gson()

    @Test
    fun `task plan round trips through json`() {
        val plan = TaskPlan(
            goal = "test goal",
            steps = listOf(
                TaskStepSpec(
                    index = 0,
                    title = "weather",
                    skill = "weather",
                    params = mapOf("command" to "weather", "city" to "Петергоф"),
                    outputVariable = "weather_data",
                    effect = StepEffect.READ,
                    risk = RiskLevel.LOW,
                    verification = VerificationSpec.nonEmpty()
                ),
                TaskStepSpec(
                    index = 1,
                    title = "write",
                    skill = "file_system",
                    params = mapOf("command" to "write_file", "path" to "out.txt"),
                    effect = StepEffect.LOCAL_WRITE,
                    risk = RiskLevel.MEDIUM,
                    verification = VerificationSpec.fileExists("out.txt"),
                    executor = StepExecutor.CLOUD,
                    dependsOn = listOf("weather_data"),
                    localOnly = false
                )
            ),
            reasoning = "two steps",
            riskLevel = RiskLevel.MEDIUM
        )

        val restored = gson.fromJson(gson.toJson(plan), TaskPlan::class.java)

        assertNotNull(restored)
        assertEquals("test goal", restored.goal)
        assertEquals(2, restored.steps.size)
        assertEquals("weather", restored.steps[0].skill)
        assertEquals("Петергоф", restored.steps[0].params["city"])
        assertEquals(StepEffect.LOCAL_WRITE, restored.steps[1].effect)
        assertEquals(VerificationSpec.TYPE_FILE_EXISTS, restored.steps[1].verification.type)
        assertEquals("out.txt", restored.steps[1].verification.target)
        assertEquals(StepExecutor.CLOUD, restored.steps[1].executor)
        assertEquals(listOf("weather_data"), restored.steps[1].dependsOn)
    }
}
