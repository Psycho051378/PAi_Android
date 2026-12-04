package com.pai.android.agent

import com.pai.android.agent.runtime.StepEffect
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalPolicyTest {

    @Test
    fun `read and local writes never need approval`() {
        assertTrue(ApprovalPolicy.autoApprove(StepEffect.READ, false, false))
        assertTrue(ApprovalPolicy.autoApprove(StepEffect.LOCAL_WRITE, false, false))
    }

    @Test
    fun `external needs its own switch`() {
        assertFalse(ApprovalPolicy.autoApprove(StepEffect.EXTERNAL, false, true))
        assertTrue(ApprovalPolicy.autoApprove(StepEffect.EXTERNAL, true, false))
    }

    @Test
    fun `irreversible needs the dangerous switch`() {
        assertFalse(ApprovalPolicy.autoApprove(StepEffect.IRREVERSIBLE, true, false))
        assertTrue(ApprovalPolicy.autoApprove(StepEffect.IRREVERSIBLE, false, true))
    }
}
