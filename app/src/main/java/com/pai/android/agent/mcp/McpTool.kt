package com.pai.android.agent.mcp

import com.pai.android.agent.BaseAgentTool
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.agent.ToolResult
import com.pai.android.agent.Intent

/**
 * Инструмент удалённого MCP-сервера в виде AgentTool.
 * В ToolRegistry не регистрируется напрямую: вызовы идут через [McpSkill]
 * и approval-политику супервизора.
 */
class McpTool(
    private val manager: McpClientManager,
    val info: McpToolInfo
) : BaseAgentTool() {

    override val name: String = info.name
    override val description: String =
        "MCP ${info.serverName}: " + info.description.ifBlank { info.remoteName }
    override val parametersSchema: String = info.inputSchema
    override val requiresConfirmation: Boolean = true

    override suspend fun execute(params: Map<String, Any>): ToolResult {
        val args = mutableMapOf<String, Any>()
        params.forEach { (key, value) ->
            when (key) {
                "command" -> {
                    val command = value.toString()
                    if (command != info.name && command != info.remoteName) {
                        args[key] = value
                    }
                }
                "arguments" -> {
                    val nested = value as? Map<*, *>
                    if (nested != null) {
                        nested.forEach { (nestedKey, nestedValue) ->
                            if (nestedKey != null && nestedValue != null) {
                                args[nestedKey.toString()] = nestedValue
                            }
                        }
                    } else {
                        args[key] = value
                    }
                }
                else -> args[key] = value
            }
        }
        return manager.callTool(info, args)
    }
}

/**
 * MCP-инструмент как навык: планировщик видит имя, описание и JSON Schema,
 * а выполнение проходит через AgentTaskRunner и политику подтверждений.
 */
class McpSkill(
    private val tool: McpTool
) : Skill {

    override val name: String = tool.name
    override val description: String = tool.description

    override fun getToolSchema(): String = tool.parametersSchema

    override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean {
        val command = params["command"] as? String ?: return false
        return command.equals(tool.name, ignoreCase = true)
    }

    override suspend fun execute(params: Map<String, Any>): SkillResult =
        when (val result = tool.execute(params)) {
            is ToolResult.Success -> SkillResult.Success(
                message = result.output,
                data = result.data,
                responseType = ResponseType.TEXT
            )
            is ToolResult.Error -> SkillResult.Error(result.error)
            is ToolResult.ConfirmationRequired -> SkillResult.ConfirmationRequired(
                question = result.question,
                params = params
            )
        }
}
