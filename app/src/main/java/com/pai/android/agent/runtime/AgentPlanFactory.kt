package com.pai.android.agent.runtime

import com.pai.android.agent.AgentPlan
import com.pai.android.agent.PlannerStep
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Превращает план существующего AgentPlanner в типизированный TaskPlan:
 * добавляет класс эффекта, риск, проверку и лимиты.
 */
@Singleton
class AgentPlanFactory @Inject constructor(
    private val policy: AgentActionPolicy
) {

    fun fromPlanner(goal: String, plan: AgentPlan): TaskPlan {
        val steps = plan.steps.mapIndexed { index, step ->
            val decision = policy.classify(step.skillName, step.params)
            TaskStepSpec(
                index = index,
                title = step.description.ifBlank { step.skillName },
                skill = step.skillName,
                params = step.params,
                outputVariable = step.outputVariable,
                effect = decision.effect,
                risk = decision.risk,
                verification = verificationFor(step, decision),
                expectation = defaultExpectation(step, decision),
                timeoutMs = when {
                    step.skillName in setOf("project_build", "project_fix", "project_test") ->
                        600_000L
                    decision.effect == StepEffect.READ -> 90_000L
                    else -> 120_000L
                },
                maxAttempts = if (decision.effect == StepEffect.READ) 2 else 1,
                idempotent = decision.effect == StepEffect.READ
            )
        }
        return TaskPlan(
            goal = goal,
            steps = steps,
            reasoning = plan.reasoning,
            riskLevel = steps.map { it.risk }.maxOrNull() ?: RiskLevel.LOW
        )
    }

    /**
     * Безопасный fallback, если планировщик не дал валидный план:
     * один шаг legacy-движка (внутри него остаются его собственные проверки).
     */
    /**
     * Явный запрос на создание навыка не отдаём на волю планировщика:
     * фиксируем шаг skill_forge и обязательное подтверждение.
     */
    fun forge(goal: String): TaskPlan = TaskPlan(
        goal = goal,
        steps = listOf(
            TaskStepSpec(
                index = 0,
                title = "Создать навык",
                skill = "skill_forge",
                params = mapOf("goal" to goal),
                effect = StepEffect.IRREVERSIBLE,
                risk = RiskLevel.CRITICAL,
                verification = VerificationSpec.always("Навык создан, подписан и зарегистрирован"),
                expectation = "Манифест и скрипт навыка записаны",
                maxAttempts = 1
            )
        ),
        reasoning = "Self-forged skill"
    )

    /**
     * Тривиальный чат: не тратим отдельный вызов LLM на планирование.
     */
    fun chatOnly(goal: String, query: String): TaskPlan = TaskPlan(
        goal = goal,
        steps = listOf(
            TaskStepSpec(
                index = 0,
                title = "Ответить",
                skill = "ai_chat",
                params = mapOf("query" to query),
                effect = StepEffect.READ,
                risk = RiskLevel.LOW,
                verification = VerificationSpec.nonEmpty(),
                expectation = "Непустой ответ AI",
                maxAttempts = 1
            )
        ),
        reasoning = "Тривиальный запрос: сразу ответ"
    )

    fun fallback(goal: String, query: String): TaskPlan = TaskPlan(
        goal = goal,
        steps = listOf(
            TaskStepSpec(
                index = 0,
                title = "Выполнить запрос",
                skill = "agent_query",
                params = mapOf("query" to query),
                effect = StepEffect.READ,
                risk = RiskLevel.MEDIUM,
                verification = VerificationSpec.nonEmpty(),
                expectation = "Непустой ответ агента",
                maxAttempts = 1
            )
        ),
        reasoning = "Fallback: типизированный план не прошёл проверку"
    )

    private fun verificationFor(
        step: PlannerStep,
        decision: ActionDecision
    ): VerificationSpec {
        val path = step.params["path"]?.toString()?.takeIf { it.isNotBlank() }
        return when {
            decision.effect == StepEffect.READ -> VerificationSpec.nonEmpty()
            decision.effect == StepEffect.EXTERNAL || decision.effect == StepEffect.IRREVERSIBLE ->
                VerificationSpec.always("Внешнее действие выполнено после подтверждения")
            path != null -> VerificationSpec.fileExists(path)
            else -> VerificationSpec.nonEmpty()
        }
    }

    private fun defaultExpectation(step: PlannerStep, decision: ActionDecision): String {
        return when (decision.effect) {
            StepEffect.READ -> "Шаг вернёт непустой результат"
            StepEffect.LOCAL_WRITE -> "Локальное изменение выполнено"
            StepEffect.EXTERNAL -> "Внешнее действие выполнено"
            StepEffect.IRREVERSIBLE -> "Необратимое действие выполнено после подтверждения"
        }
    }
}
