package com.pai.android.agent.runtime

import com.pai.android.data.model.AgentStepEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TaskResumePlannerTest {

    private fun step(index: Int, status: AgentStepStatus) = AgentStepEntity(
        id = "step-$index",
        taskId = "task",
        stepIndex = index,
        title = "Шаг $index",
        skill = "test",
        paramsJson = "{}",
        effect = "READ",
        risk = "LOW",
        status = status.name
    )

    @Test
    fun resumesExactlyFromApprovedStep() {
        val steps = listOf(
            step(0, AgentStepStatus.COMPLETED),
            step(1, AgentStepStatus.AWAITING_APPROVAL),
            step(2, AgentStepStatus.PENDING)
        )

        val point = TaskResumePlanner.locate(3, steps, "step-1")

        assertEquals(1, point?.startIndex)
        assertEquals(listOf("step-1"), point?.stepsToReset)
    }

    @Test
    fun doesNotResetEarlierSteps() {
        val steps = listOf(
            step(0, AgentStepStatus.COMPLETED),
            step(1, AgentStepStatus.AWAITING_APPROVAL),
            step(2, AgentStepStatus.PENDING)
        )

        val point = TaskResumePlanner.locate(3, steps, "step-1")

        assertEquals(1, point?.startIndex)
        assertEquals(listOf("step-1"), point?.stepsToReset)
    }

    @Test
    fun refusesToSkipPendingStep() {
        val steps = listOf(
            step(0, AgentStepStatus.COMPLETED),
            step(1, AgentStepStatus.AWAITING_APPROVAL),
            step(2, AgentStepStatus.PENDING)
        )

        // Подтверждение шага 2 не должно пропустить ожидающий шаг 1.
        assertNull(TaskResumePlanner.locate(3, steps, "step-2"))
    }

    @Test
    fun continuesFromFrontierWhenApprovedStepAlreadyCompleted() {
        val steps = listOf(
            step(0, AgentStepStatus.COMPLETED),
            step(1, AgentStepStatus.AWAITING_APPROVAL)
        )

        val point = TaskResumePlanner.locate(2, steps, "step-0")

        assertEquals(1, point?.startIndex)
        assertEquals(listOf("step-1"), point?.stepsToReset)
    }

    @Test
    fun allCompletedTaskResumesAfterLastStep() {
        val steps = listOf(
            step(0, AgentStepStatus.COMPLETED),
            step(1, AgentStepStatus.COMPLETED)
        )

        val point = TaskResumePlanner.locate(2, steps, "step-0")

        assertEquals(2, point?.startIndex)
        assertEquals(emptyList<String>(), point?.stepsToReset)
    }

    @Test
    fun unknownStepCannotResume() {
        val steps = listOf(step(0, AgentStepStatus.COMPLETED))

        assertNull(TaskResumePlanner.locate(3, steps, "missing"))
    }

    @Test
    fun stepOutsidePlanCannotResume() {
        val steps = listOf(
            step(0, AgentStepStatus.COMPLETED),
            step(1, AgentStepStatus.AWAITING_APPROVAL)
        )

        assertNull(TaskResumePlanner.locate(1, steps, "step-1"))
    }
}
