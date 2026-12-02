package com.pai.android.agent.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class ReplanPlanMergerTest {

    private fun step(index: Int, title: String) = TaskStepSpec(
        index = index,
        title = title,
        skill = "ai_chat"
    )

    @Test
    fun appendsNewStepsAndKeepsCompletedHistory() {
        val active = TaskPlan(
            goal = "old",
            steps = listOf(step(0, "done"), step(1, "failed"), step(2, "old remaining"))
        )
        val proposal = TaskPlan(
            goal = "new",
            steps = listOf(step(0, "recovery"), step(1, "synthesis"))
        )
        val merged = ReplanPlanMerger.merge(active, proposal, failedIndex = 1)

        assertEquals(listOf(2), merged.replacedIndexes)
        assertEquals(listOf(3, 4), merged.appendedSteps.map { it.index })
        assertEquals(5, merged.plan.steps.size)
        assertEquals("new", merged.plan.goal)
        assertEquals("recovery", merged.plan.steps[3].title)
        assertEquals("done", merged.plan.steps[0].title)
    }

    @Test
    fun replacesRemainingStepsWhenFirstFails() {
        val active = TaskPlan(goal = "g", steps = listOf(step(0, "a"), step(1, "b")))
        val proposal = TaskPlan(goal = "g2", steps = listOf(step(0, "r")))
        val merged = ReplanPlanMerger.merge(active, proposal, failedIndex = 0)
        assertEquals(listOf(1), merged.replacedIndexes)
        assertEquals(3, merged.plan.steps.size)
    }
}
