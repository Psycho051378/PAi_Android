package com.pai.android.agent

import com.pai.android.agent.runtime.ActionDecision
import com.pai.android.agent.runtime.ActionGroup
import com.pai.android.agent.runtime.ApprovalMode
import com.pai.android.agent.runtime.RiskLevel
import com.pai.android.agent.runtime.StepEffect
import com.pai.android.agent.runtime.TaskApprovalPolicy
import com.pai.android.agent.runtime.needsUserApproval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskApprovalPolicyTest {

    private fun decision(
        effect: StepEffect,
        group: ActionGroup
    ) = ActionDecision(
        effect = effect,
        risk = RiskLevel.MEDIUM,
        requiresApproval = effect == StepEffect.EXTERNAL ||
            effect == StepEffect.IRREVERSIBLE,
        reason = "test",
        group = group
    )

    private val read = decision(StepEffect.READ, ActionGroup.READ)
    private val write = decision(StepEffect.LOCAL_WRITE, ActionGroup.LOCAL_WRITE)
    private val external = decision(StepEffect.EXTERNAL, ActionGroup.EXTERNAL)
    private val destructive = decision(StepEffect.IRREVERSIBLE, ActionGroup.DESTRUCTIVE)
    private val code = decision(StepEffect.IRREVERSIBLE, ActionGroup.CODE)

    @Test
    fun askEveryAsksForEverythingExceptReads() {
        val policy = TaskApprovalPolicy(ApprovalMode.ASK_EVERY)
        assertFalse(policy.requiresApproval(read))
        assertTrue(policy.requiresApproval(write))
        assertTrue(policy.requiresApproval(external))
        assertTrue(policy.requiresApproval(destructive))
        assertTrue(policy.requiresApproval(code))
    }

    @Test
    fun balancedAllowsLocalWritesAndAsksForTheRest() {
        val policy = TaskApprovalPolicy(ApprovalMode.BALANCED)
        assertFalse(policy.requiresApproval(read))
        assertFalse(policy.requiresApproval(write))
        assertTrue(policy.requiresApproval(external))
        assertTrue(policy.requiresApproval(destructive))
        assertTrue(policy.requiresApproval(code))
    }

    @Test
    fun fullAutoNeverAsks() {
        val policy = TaskApprovalPolicy(ApprovalMode.FULL_AUTO)
        listOf(read, write, external, destructive, code).forEach {
            assertFalse(policy.requiresApproval(it))
        }
    }

    @Test
    fun storedModeFallsBackToBalanced() {
        assertEquals(
            ApprovalMode.BALANCED,
            TaskApprovalPolicy.fromStored("garbage").mode
        )
        assertEquals(
            ApprovalMode.FULL_AUTO,
            TaskApprovalPolicy.fromStored("full_auto").mode
        )
    }

    @Test
    fun explicitApprovalSkipsOnlyThatStep() {
        val policy = TaskApprovalPolicy(ApprovalMode.BALANCED)
        assertTrue(needsUserApproval(policy, external, false, false))
        assertTrue(needsUserApproval(policy, destructive, false, false))

        // Подтверждённый шаг выполняется без повторного вопроса…
        assertFalse(needsUserApproval(policy, external, false, true))
        // …но разрешение не переносится на другой шаг.
        assertTrue(needsUserApproval(policy, destructive, false, false))
    }

    @Test
    fun globalAutoApprovalCoversDangerousSteps() {
        val policy = TaskApprovalPolicy(ApprovalMode.ASK_EVERY)
        assertFalse(needsUserApproval(policy, read, true, false))
        assertFalse(needsUserApproval(policy, external, true, false))
        assertTrue(needsUserApproval(policy, external, false, false))
    }
}
