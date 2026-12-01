package com.pai.android.agent.runtime

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Проверяет типизированный план до выполнения:
 * известные навыки, непустые аргументы, лимиты, корректные индексы и таймауты.
 */
@Singleton
class AgentPlanValidator @Inject constructor(
    private val policy: AgentActionPolicy
) {

    fun validate(
        plan: TaskPlan,
        availableSkills: Set<String>,
        maxSteps: Int = 12
    ): PlanValidation {
        val errors = mutableListOf<String>()

        if (plan.goal.isBlank()) errors += "Пустая цель задачи"
        if (plan.steps.isEmpty()) errors += "План не содержит шагов"
        if (plan.steps.size > maxSteps) errors += "Слишком много шагов: ${plan.steps.size} > $maxSteps"

        plan.steps.forEachIndexed { index, step ->
            if (step.index != index) {
                errors += "Шаг ${index + 1}: неверный индекс ${step.index}"
            }
            if (step.skill.isBlank()) {
                errors += "Шаг ${index + 1}: не указан навык"
            } else if (step.skill !in availableSkills &&
                step.skill != "ai_chat" &&
                step.skill != "agent_query"
            ) {
                errors += "Шаг ${index + 1}: неизвестный навык '${step.skill}'"
            }
            if (step.skill != "ai_chat" && step.skill != "agent_query" && step.params.isEmpty()) {
                errors += "Шаг ${index + 1}: пустые параметры для '${step.skill}'"
            }
            if (step.timeoutMs !in 1_000L..600_000L) {
                errors += "Шаг ${index + 1}: недопустимый таймаут ${step.timeoutMs} мс"
            }
            if (step.maxAttempts !in 1..5) {
                errors += "Шаг ${index + 1}: недопустимое число попыток ${step.maxAttempts}"
            }

            val decision = policy.classify(step.skill, step.params)
            if (decision.risk == RiskLevel.CRITICAL && !decision.requiresApproval) {
                errors += "Шаг ${index + 1}: критическое действие без обязательного подтверждения"
            }
        }

        return PlanValidation(errors.isEmpty(), errors)
    }
}
