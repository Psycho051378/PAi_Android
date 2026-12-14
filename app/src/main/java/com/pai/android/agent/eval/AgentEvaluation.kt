package com.pai.android.agent.eval

import com.pai.android.agent.AgentPlan
import com.pai.android.agent.AgentPlanQuality
import com.pai.android.agent.PlannerStep
import com.pai.android.agent.runtime.AgentActionPolicy
import com.pai.android.agent.runtime.ApprovalMode
import com.pai.android.agent.runtime.StepEffect
import com.pai.android.agent.runtime.TaskApprovalPolicy
import com.pai.android.agent.permissions.PermissionEffect
import com.pai.android.agent.permissions.PermissionEvaluator
import com.pai.android.agent.permissions.PermissionRequest
import com.pai.android.agent.permissions.PermissionRule

/**
 * Детерминированный evaluation harness для планов и прав агента.
 *
 * Он не вызывает LLM и не выполняет инструменты: план приходит фикстурой
 * (в live-режиме его можно записать из реального планировщика). Зато он
 * проверяет то, что чаще всего ломается при изменении промптов и политик:
 * выбранные навыки, обязательные/запрещённые шаги, approval и scoped rules.
 */
data class EvalStep(
    val skill: String,
    val params: Map<String, Any> = emptyMap()
)

data class EvalScenario(
    val id: String,
    val title: String,
    val query: String,
    val steps: List<EvalStep>,
    val rules: List<PermissionRule> = emptyList(),
    val scheduledTaskId: String? = null,
    val approvalMode: ApprovalMode = ApprovalMode.BALANCED,
    val autoApproveExternal: Boolean = false,
    val autoApproveIrreversible: Boolean = false,
    val expectedTools: List<String> = emptyList(),
    val forbiddenTools: List<String> = emptyList(),
    val expectedApprovalSkills: Set<String> = emptySet(),
    val expectedAutoSkills: Set<String> = emptySet(),
    val expectedDeniedSkills: Set<String> = emptySet(),
    /** true — план должен быть отклонён AgentPlanQuality (например, Python вместо отчёта). */
    val expectedQualityIssue: Boolean = false
)

data class EvalStepOutcome(
    val skill: String,
    val effect: StepEffect,
    val permission: PermissionEffect?,
    val requiresApproval: Boolean,
    val denied: Boolean
)

data class EvalCaseResult(
    val id: String,
    val passed: Boolean,
    val failures: List<String>,
    val outcomes: List<EvalStepOutcome>
)

data class EvalReport(val results: List<EvalCaseResult>) {
    val total: Int get() = results.size
    val passed: Int get() = results.count { it.passed }
    val failed: Int get() = total - passed

    fun summary(): String = buildString {
        appendLine("Evaluation: $passed/$total passed, $failed failed")
        results.filterNot { it.passed }.forEach { result ->
            appendLine("FAIL ${result.id}: ${result.failures.joinToString("; ")}")
        }
    }
}

object AgentEvaluationHarness {

    fun run(
        scenarios: List<EvalScenario>,
        policy: AgentActionPolicy = AgentActionPolicy()
    ): EvalReport = EvalReport(scenarios.map { runScenario(it, policy) })

    private fun runScenario(
        scenario: EvalScenario,
        policy: AgentActionPolicy
    ): EvalCaseResult {
        val failures = mutableListOf<String>()
        val approvalPolicy = TaskApprovalPolicy(scenario.approvalMode)
        val outcomes = mutableListOf<EvalStepOutcome>()
        val actualTools = scenario.steps.map { it.skill }.toSet()

        scenario.expectedTools.forEach { tool ->
            if (tool !in actualTools) failures += "нет обязательного шага $tool"
        }
        scenario.forbiddenTools.forEach { tool ->
            if (tool in actualTools) failures += "запрещённый шаг $tool присутствует"
        }

        val plan = AgentPlan(
            requiresPlanning = scenario.steps.size > 1,
            steps = scenario.steps.map {
                PlannerStep(skillName = it.skill, params = it.params)
            }
        )
        val qualityIssue = AgentPlanQuality.issue(scenario.query, plan)
        if (scenario.expectedQualityIssue && qualityIssue == null) {
            failures += "ожидалось отклонение плана AgentPlanQuality"
        }
        if (!scenario.expectedQualityIssue && qualityIssue != null) {
            failures += "план отклонён AgentPlanQuality: $qualityIssue"
        }

        scenario.steps.forEach { step ->
            val decision = policy.classify(step.skill, step.params)
            val scoped = PermissionEvaluator.evaluate(
                rules = scenario.rules,
                request = PermissionRequest(step.skill, step.params, scenario.scheduledTaskId)
            )
            val globalAuto = when (decision.effect) {
                StepEffect.EXTERNAL -> scenario.autoApproveExternal
                StepEffect.IRREVERSIBLE -> scenario.autoApproveIrreversible
                StepEffect.READ, StepEffect.LOCAL_WRITE -> false
            }
            val denied = scoped?.effect == PermissionEffect.DENY
            val requiresApproval = when {
                denied -> false
                scoped?.effect == PermissionEffect.ALLOW -> false
                scoped?.effect == PermissionEffect.ASK -> true
                else -> approvalPolicy.requiresApproval(decision) && !globalAuto
            }
            outcomes += EvalStepOutcome(
                skill = step.skill,
                effect = decision.effect,
                permission = scoped?.effect,
                requiresApproval = requiresApproval,
                denied = denied
            )

            if (step.skill in scenario.expectedApprovalSkills && !requiresApproval) {
                failures += "${step.skill}: ожидался approval"
            }
            if (step.skill in scenario.expectedAutoSkills && (requiresApproval || denied)) {
                failures += "${step.skill}: ожидался auto-allow"
            }
            if (step.skill in scenario.expectedDeniedSkills && !denied) {
                failures += "${step.skill}: ожидался DENY"
            }
        }

        return EvalCaseResult(
            id = scenario.id,
            passed = failures.isEmpty(),
            failures = failures,
            outcomes = outcomes
        )
    }
}
