package com.pai.android.agent.capability

import com.pai.android.agent.AgentTool
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.agent.ToolResult
import com.pai.android.agent.runtime.AgentActionPolicy

/**
 * Единая единица работы для ReAct-исполнителя: инструмент или навык.
 * Суб-агент получает CapabilityScope, а не глобальные реестры.
 */
interface Capability {
    val name: String
    val description: String
    val parametersSchema: String?

    fun requiresConfirmationFor(params: Map<String, Any>): Boolean = false

    suspend fun execute(params: Map<String, Any>): ToolResult
}

class ToolCapability(private val tool: AgentTool) : Capability {
    override val name: String = tool.name
    override val description: String = tool.description
    override val parametersSchema: String? = tool.parametersSchema

    override fun requiresConfirmationFor(params: Map<String, Any>): Boolean =
        tool.requiresConfirmationFor(params)

    override suspend fun execute(params: Map<String, Any>): ToolResult =
        tool.execute(params)
}

/**
 * Адаптер навыка. Approval-политика проверяется до выполнения, чтобы
 * суб-агент не мог молча выполнить внешнее или необратимое действие.
 */
class SkillCapability(
    private val skill: Skill,
    private val policy: AgentActionPolicy
) : Capability {
    override val name: String = skill.name
    override val description: String = skill.description
    override val parametersSchema: String? = skill.getToolSchema()

    override fun requiresConfirmationFor(params: Map<String, Any>): Boolean =
        policy.classify(skill.name, params).requiresApproval

    override suspend fun execute(params: Map<String, Any>): ToolResult {
        if (requiresConfirmationFor(params)) {
            return ToolResult.ConfirmationRequired(
                question = "Навык '${skill.name}' требует подтверждения пользователя",
                confirmAction = skill.name
            )
        }
        return when (val result = skill.execute(params)) {
            is SkillResult.Success -> ToolResult.Success(result.message, result.data)
            is SkillResult.Error -> ToolResult.Error(result.message, recoverable = true)
            is SkillResult.ConfirmationRequired -> ToolResult.ConfirmationRequired(
                question = result.question,
                confirmAction = skill.name
            )
        }
    }
}
