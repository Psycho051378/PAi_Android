package com.pai.android.agent.runtime

import com.pai.android.data.model.AgentStepEntity

/** Точка точного продолжения задачи после подтверждения шага. */
data class TaskResumePoint(
    val startIndex: Int,
    /** Шаги, у которых нужно снять статус ожидания перед запуском. */
    val stepsToReset: List<String>
)

/**
 * Ищет шаг, который пользователь подтвердил, в сохранённом журнале.
 *
 * Продолжать задачу можно только с него: перезапуск плана с нуля повторил бы
 * уже выполненные действия, а продолжение с более раннего шага — их дублировало.
 */
object TaskResumePlanner {

    fun locate(
        planStepCount: Int,
        steps: List<AgentStepEntity>,
        approvedStepId: String
    ): TaskResumePoint? {
        if (planStepCount <= 0 || steps.isEmpty()) return null
        val approvedIndex = steps.indexOfFirst { it.id == approvedStepId }
        if (approvedIndex < 0 || approvedIndex >= planStepCount) return null

        // Граница выполнения: первый шаг, который ещё не завершён и не пропущен.
        // Нельзя «перепрыгнуть» через невыполненный шаг: подтверждение одного
        // действия не разрешает пропустить предыдущие.
        val frontier = steps.indexOfFirst {
            it.status != AgentStepStatus.COMPLETED.name &&
                it.status != AgentStepStatus.SKIPPED.name
        }
        if (frontier >= 0 && approvedIndex > frontier) return null
        val startIndex = if (frontier >= 0) maxOf(approvedIndex, frontier) else steps.size
        if (startIndex > planStepCount) return null

        val toReset = steps.drop(startIndex)
            .filter { it.status == AgentStepStatus.AWAITING_APPROVAL.name }
            .map { it.id }
        return TaskResumePoint(startIndex = startIndex, stepsToReset = toReset)
    }
}
