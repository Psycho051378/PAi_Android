package com.pai.android.agent.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentPlanValidatorTest {

    private val validator = AgentPlanValidator(AgentActionPolicy())

    private val available = setOf("weather", "ai_chat", "file_system")

    @Test
    fun `valid plan passes`() {
        val plan = TaskPlan(
            goal = "weather",
            steps = listOf(
                TaskStepSpec(0, "weather", "weather", mapOf("command" to "weather")),
                TaskStepSpec(1, "answer", "ai_chat", emptyMap())
            )
        )
        assertTrue(validator.validate(plan, available).valid)
    }

    @Test
    fun `unknown skill is rejected`() {
        val plan = TaskPlan(
            goal = "test",
            steps = listOf(TaskStepSpec(0, "unknown", "mystery", mapOf("command" to "x")))
        )
        assertFalse(validator.validate(plan, available).valid)
    }

    @Test
    fun `empty parameters for a skill are rejected`() {
        val plan = TaskPlan(
            goal = "test",
            steps = listOf(TaskStepSpec(0, "weather", "weather", emptyMap()))
        )
        assertFalse(validator.validate(plan, available).valid)
    }

    @Test
    fun `non sequential index is rejected`() {
        val plan = TaskPlan(
            goal = "test",
            steps = listOf(TaskStepSpec(3, "weather", "weather", mapOf("command" to "weather")))
        )
        assertFalse(validator.validate(plan, available).valid)
    }

    @Test
    fun `empty plan is rejected`() {
        assertFalse(validator.validate(TaskPlan("test", emptyList()), available).valid)
    }

    @Test
    fun `too many steps are rejected`() {
        val steps = (0 until 13).map {
            TaskStepSpec(it, "chat", "ai_chat", mapOf("query" to "x"))
        }
        assertFalse(validator.validate(TaskPlan("test", steps), available).valid)
    }

    @Test
    fun `unknown dependency is rejected`() {
        val plan = TaskPlan(
            goal = "test",
            steps = listOf(
                TaskStepSpec(
                    0, "chat", "ai_chat", mapOf("query" to "x"),
                    outputVariable = "s1", dependsOn = listOf("missing")
                )
            )
        )
        assertFalse(validator.validate(plan, available).valid)
    }

    @Test
    fun `dependency cycle is rejected`() {
        val plan = TaskPlan(
            goal = "test",
            steps = listOf(
                TaskStepSpec(0, "a", "ai_chat", mapOf("query" to "x"),
                    outputVariable = "a", dependsOn = listOf("b")),
                TaskStepSpec(1, "b", "ai_chat", mapOf("query" to "y"),
                    outputVariable = "b", dependsOn = listOf("a"))
            )
        )
        assertFalse(validator.validate(plan, available).valid)
    }
}
