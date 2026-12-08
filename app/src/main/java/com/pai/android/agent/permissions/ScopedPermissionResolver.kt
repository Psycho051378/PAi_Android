package com.pai.android.agent.permissions

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ScopedPermissionResolver @Inject constructor(
    private val store: ScopedPermissionStore
) {
    fun decide(
        skill: String,
        params: Map<String, Any>,
        scheduledTaskId: String? = null
    ): PermissionDecision? = PermissionEvaluator.evaluate(
        rules = store.activeRules(),
        request = PermissionRequest(skill, params, scheduledTaskId)
    )

    fun suggest(
        skill: String,
        params: Map<String, Any>,
        scheduledTaskId: String? = null
    ): PermissionSuggestion? = PermissionEvaluator.suggest(
        PermissionRequest(skill, params, scheduledTaskId)
    )

    fun rules(): List<PermissionRule> = store.rules()
}
