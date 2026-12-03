package com.pai.android.agent.tools

import com.pai.android.agent.AppLaunchSkill
import com.pai.android.agent.BaseAgentTool
import com.pai.android.agent.SkillResult
import com.pai.android.agent.ToolResult

/**
 * Инструмент управления приложениями.
 * Обёртка над AppLaunchSkill для ToolRegistry.
 */
class LaunchAppTool(
    private val appLaunchSkill: AppLaunchSkill
) : BaseAgentTool() {
    override val name: String = "launch_app"
    override val description: String =
        "Search, launch, inspect and manage Android apps by name or package: list/search, launch, info, app settings, uninstall, store page"
    override val parametersSchema: String = """
        {
            "type": "object",
            "properties": {
                "command": {
                    "type": "string",
                    "enum": ["launch", "list", "search", "info", "settings", "uninstall", "store"],
                    "description": "launch — open an app; list/search — find installed apps; info — package/version info; settings — open app settings; uninstall — open system uninstall confirmation; store — open store page"
                },
                "app_name": {
                    "type": "string",
                    "description": "App name in any language or package name"
                },
                "package_name": {
                    "type": "string",
                    "description": "Android package name, e.g. com.android.settings"
                },
                "query": {
                    "type": "string",
                    "description": "Original user request or search term"
                },
                "limit": {
                    "type": "integer",
                    "description": "Maximum results for list/search"
                }
            },
            "required": ["command"]
        }
    """.trimIndent()
    override val requiresConfirmation: Boolean = false

    override fun requiresConfirmationFor(params: Map<String, Any>): Boolean {
        val command = params["command"].toString().lowercase()
        return command in setOf("uninstall", "delete")
    }

    override suspend fun execute(params: Map<String, Any>): ToolResult {
        val effective = if (params["command"] == null) {
            params + ("command" to "launch")
        } else {
            params
        }
        return when (val result = appLaunchSkill.execute(effective)) {
            is SkillResult.Success -> ToolResult.Success(result.message, result.data)
            is SkillResult.Error -> ToolResult.Error(result.message)
            is SkillResult.ConfirmationRequired -> ToolResult.Error("Требуется подтверждение")
        }
    }
}
