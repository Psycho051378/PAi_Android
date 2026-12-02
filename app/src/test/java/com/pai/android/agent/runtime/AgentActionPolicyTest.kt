package com.pai.android.agent.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentActionPolicyTest {

    private val policy = AgentActionPolicy()

    @Test
    fun `reading a file needs no approval`() {
        val decision = policy.classify("file_system", mapOf("command" to "read_file", "path" to "a.txt"))
        assertEquals(StepEffect.READ, decision.effect)
        assertFalse(decision.requiresApproval)
    }

    @Test
    fun `sending email requires approval`() {
        val decision = policy.classify("email", mapOf("command" to "email_send"))
        assertEquals(StepEffect.EXTERNAL, decision.effect)
        assertEquals(RiskLevel.HIGH, decision.risk)
        assertTrue(decision.requiresApproval)
    }

    @Test
    fun `deleting a file is irreversible and requires approval`() {
        val decision = policy.classify("file_system", mapOf("command" to "delete", "path" to "a.txt"))
        assertEquals(StepEffect.IRREVERSIBLE, decision.effect)
        assertTrue(decision.requiresApproval)
    }

    @Test
    fun `unknown skill fails closed`() {
        val decision = policy.classify("mystery_skill", emptyMap())
        assertEquals(StepEffect.EXTERNAL, decision.effect)
        assertEquals(RiskLevel.HIGH, decision.risk)
        assertTrue(decision.requiresApproval)
    }

    @Test
    fun `memory update is a local write`() {
        val decision = policy.classify(
            "memory",
            mapOf("command" to "update_fact", "category" to "personal_info", "key" to "name")
        )
        assertEquals(StepEffect.LOCAL_WRITE, decision.effect)
        assertFalse(decision.requiresApproval)
    }

    @Test
    fun `memory delete requires approval`() {
        val decision = policy.classify(
            "memory",
            mapOf("command" to "delete_fact", "category" to "personal_info", "key" to "name")
        )
        assertEquals(StepEffect.IRREVERSIBLE, decision.effect)
        assertEquals(RiskLevel.HIGH, decision.risk)
        assertTrue(decision.requiresApproval)

        // Planner может написать алиас «delete»; он тоже должен требовать подтверждения.
        val alias = policy.classify("memory", mapOf("command" to "delete"))
        assertEquals(StepEffect.IRREVERSIBLE, alias.effect)
        assertTrue(alias.requiresApproval)
    }

    @Test
    fun `skill forge is critical`() {
        val decision = policy.classify("skill_forge", mapOf("goal" to "do something"))
        assertEquals(StepEffect.IRREVERSIBLE, decision.effect)
        assertEquals(RiskLevel.CRITICAL, decision.risk)
        assertTrue(decision.requiresApproval)
    }

    @Test
    fun `ai chat is read only`() {
        val decision = policy.classify("ai_chat", mapOf("query" to "hello"))
        assertEquals(StepEffect.READ, decision.effect)
        assertFalse(decision.requiresApproval)
    }
}
