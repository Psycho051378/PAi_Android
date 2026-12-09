package com.pai.android.agent.capability

import com.pai.android.agent.Intent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.agent.ToolResult
import com.pai.android.agent.runtime.AgentActionPolicy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityTest {

    private class FakeSkill(
        override val name: String,
        override val description: String = "fake"
    ) : Skill {
        var executed = false

        override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean = true

        override fun getToolSchema(): String =
            """{"type":"object","properties":{},"required":[]}"""

        override suspend fun execute(params: Map<String, Any>): SkillResult {
            executed = true
            return SkillResult.Success("ok", mapOf("value" to 1), ResponseType.TEXT)
        }
    }

    @Test
    fun readSkillIsExecutedWithoutApproval() = runBlocking {
        val skill = FakeSkill("web_fetch")
        val capability = SkillCapability(skill, AgentActionPolicy())

        assertFalse(capability.requiresConfirmationFor(mapOf("url" to "https://example.com")))
        val result = capability.execute(mapOf("url" to "https://example.com"))

        assertTrue(skill.executed)
        assertTrue(result is ToolResult.Success)
        assertEquals("ok", (result as ToolResult.Success).output)
    }

    @Test
    fun externalSkillStopsBeforeExecution() = runBlocking {
        val skill = FakeSkill("email")
        val capability = SkillCapability(skill, AgentActionPolicy())

        assertTrue(capability.requiresConfirmationFor(mapOf("command" to "email_send")))
        val result = capability.execute(mapOf("command" to "email_send"))

        assertFalse("skill must not run before approval", skill.executed)
        assertTrue(result is ToolResult.ConfirmationRequired)
    }
}
