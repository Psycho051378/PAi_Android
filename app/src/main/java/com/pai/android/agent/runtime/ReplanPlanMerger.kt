package com.pai.android.agent.runtime

/**
 * Чистая склейка старого и нового плана при replan:
 * завершённые шаги остаются, незапущенные старые помечаются заменёнными,
 * новые шаги получают продолжение индексов.
 */
object ReplanPlanMerger {

    data class Merged(
        val plan: TaskPlan,
        val appendedSteps: List<TaskStepSpec>,
        val replacedIndexes: List<Int>
    )

    fun merge(
        activePlan: TaskPlan,
        proposal: TaskPlan,
        failedIndex: Int
    ): Merged {
        val oldSize = activePlan.steps.size
        val replaced = (failedIndex + 1 until oldSize).toList()
        val appended = proposal.steps.mapIndexed { offset, step ->
            step.copy(index = oldSize + offset)
        }
        val merged = activePlan.copy(
            goal = proposal.goal,
            steps = activePlan.steps + appended,
            reasoning = proposal.reasoning,
            riskLevel = (activePlan.steps + appended)
                .maxOfOrNull { it.risk } ?: activePlan.riskLevel
        )
        return Merged(merged, appended, replaced)
    }
}
