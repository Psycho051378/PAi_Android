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
        val stepIds = plan.steps.map { it.outputVariable ?: "step${it.index}" }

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
            step.dependsOn.forEach { dependency ->
                if (dependency == stepIds[index]) {
                    errors += "Шаг ${index + 1}: зависит от самого себя"
                } else if (dependency !in stepIds) {
                    errors += "Шаг ${index + 1}: неизвестная зависимость '$dependency'"
                }
            }

            val decision = policy.classify(step.skill, step.params)
            if (decision.risk == RiskLevel.CRITICAL && !decision.requiresApproval) {
                errors += "Шаг ${index + 1}: критическое действие без обязательного подтверждения"
            }
        }

        if (errors.isEmpty() && hasDependencyCycle(plan)) {
            errors += "Граф шагов содержит цикл зависимостей"
        }

        return PlanValidation(errors.isEmpty(), errors)
    }

    private fun hasDependencyCycle(plan: TaskPlan): Boolean {
        val byId = plan.steps.associateBy { it.outputVariable ?: "step${it.index}" }
        val state = mutableMapOf<String, Int>()

        fun visit(id: String): Boolean {
            when (state[id]) {
                1 -> return true
                2 -> return false
            }
            val step = byId[id] ?: return false
            state[id] = 1
            if (step.dependsOn.any { visit(it) }) return true
            state[id] = 2
            return false
        }

        return plan.steps.any { visit(it.outputVariable ?: "step${it.index}") }
    }
}
