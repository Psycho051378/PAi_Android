package com.pai.android.agent.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaintPolicyTest {

    @Test
    fun `external readers taint the task`() {
        assertTrue(TaintPolicy.collectsUntrusted("web_fetch"))
        assertTrue(TaintPolicy.collectsUntrusted("email"))
        assertTrue(TaintPolicy.collectsUntrusted("delegate"))
        assertTrue(TaintPolicy.collectsUntrusted("tool_web_search"))
        assertFalse(TaintPolicy.collectsUntrusted("weather"))
        assertFalse(TaintPolicy.collectsUntrusted("memory"))
    }

    @Test
    fun `taint forces fresh approval only for external effects`() {
        assertTrue(TaintPolicy.requiresFreshApproval(true, StepEffect.EXTERNAL))
        assertTrue(TaintPolicy.requiresFreshApproval(true, StepEffect.IRREVERSIBLE))
        assertFalse(TaintPolicy.requiresFreshApproval(true, StepEffect.READ))
        assertFalse(TaintPolicy.requiresFreshApproval(true, StepEffect.LOCAL_WRITE))
        assertFalse(TaintPolicy.requiresFreshApproval(false, StepEffect.EXTERNAL))
    }
}
