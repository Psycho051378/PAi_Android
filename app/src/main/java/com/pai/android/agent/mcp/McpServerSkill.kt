package com.pai.android.agent.mcp

import com.pai.android.agent.Intent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Управление локальным MCP-сервером: статус, запуск, остановка и токен.
 * Сам сервер отдаёт только read-only инструменты; включение LAN требует
 * подтверждения политики.
 */
@Singleton
class McpServerSkill @Inject constructor(
    private val controller: McpServerController
) : Skill {

    override val name: String = "mcp_server"
    override val description: String =
        "Run this phone as an MCP node over HTTP JSON-RPC. start listens on loopback by default; " +
            "bind_lan=true exposes it to the local network and requires approval. stop/status/token " +
            "manage the server. Exposed tools are read-only: pai_context, pai_skills, and " +
            "pai_call_skill (only the explicit MCP read allowlist and policy READ). " +
            "The bearer token is stored encrypted."

    override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean {
        val command = (params["command"] ?: params["action"])?.toString()?.lowercase()
        return command == name || command in COMMANDS
    }

    override fun getToolSchema(): String = """
        {
          "type": "object",
          "properties": {
            "command": {
              "enum": ["start", "stop", "status", "token", "tools"],
              "description": "start/stop the MCP HTTP server; token returns the bearer token for client setup."
            },
            "port": {"type": "integer", "description": "Port 1024-65535 or 0 for an ephemeral port, default 8765."},
            "bind_lan": {"type": "boolean", "description": "Expose on 0.0.0.0 instead of 127.0.0.1; requires approval."}
          },
          "required": ["command"]
        }
    """.trimIndent()

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val command = (params["command"] ?: params["action"])
            ?.toString()?.trim()?.lowercase()
            ?: return SkillResult.Error("Укажите команду mcp_server: start, stop, status, token, tools")
        return when (command) {
            "start" -> start(params)
            "stop" -> stop()
            "status" -> status()
            "token" -> token()
            "tools" -> tools()
            else -> SkillResult.Error("Неизвестная команда mcp_server: $command")
        }
    }

    private fun start(params: Map<String, Any>): SkillResult {
        val port = (params["port"] as? Number)?.toInt()
            ?: params["port"]?.toString()?.toIntOrNull()
            ?: McpServerController.DEFAULT_PORT
        val bindLan = when (val value = params["bind_lan"]) {
            is Boolean -> value
            is Number -> value.toInt() != 0
            else -> value?.toString()?.trim()?.lowercase() in setOf("true", "1", "yes", "on", "lan")
        }
        return controller.start(port, bindLan).fold(
            onSuccess = { state ->
                val endpoint = state.endpoints.firstOrNull()
                    ?: "http://${if (state.bindLan) "<LAN-IP>" else "127.0.0.1"}:${state.port}/mcp"
                SkillResult.Success(
                    "🔌 MCP-сервер запущен\n" +
                        "Endpoint: $endpoint\n" +
                        "Доступ: ${if (state.bindLan) "локальная сеть (0.0.0.0)" else "только loopback"}\n" +
                        "Токен: mcp_server token\n" +
                        "Инструменты: ${controller.tools().joinToString { it.name }}",
                    mapOf(
                        "running" to true,
                        "port" to state.port,
                        "bind_lan" to state.bindLan,
                        "token" to state.tokenMasked
                    ),
                    ResponseType.TEXT
                )
            },
            onFailure = { error ->
                SkillResult.Error(
                    "Не удалось запустить MCP-сервер: ${error.message ?: error.javaClass.simpleName}"
                )
            }
        )
    }

    private fun stop(): SkillResult =
        if (controller.stop()) {
            SkillResult.Success("MCP-сервер остановлен", responseType = ResponseType.TEXT)
        } else {
            SkillResult.Error("MCP-сервер не запущен")
        }

    private fun status(): SkillResult {
        val state = controller.status()
        if (!state.running) {
            return SkillResult.Success(
                "MCP-сервер не запущен. Запуск: mcp_server start",
                mapOf("running" to false),
                ResponseType.TEXT
            )
        }
        val bind = if (state.bindLan) "0.0.0.0" else "127.0.0.1"
        return SkillResult.Success(
            "🔌 MCP-сервер работает\n" +
                "Endpoint: http://$bind:${state.port}/mcp\n" +
                "Запросов: ${state.requests}\n" +
                "Токен: ${state.tokenMasked} (полный: mcp_server token)",
            mapOf(
                "running" to true,
                "port" to state.port,
                "bind_lan" to state.bindLan,
                "requests" to state.requests
            ),
            ResponseType.TEXT
        )
    }

    private fun token(): SkillResult = SkillResult.Success(
        "🔑 MCP bearer token:\n${controller.currentToken()}\n\n" +
            "Передавайте его в заголовке Authorization: Bearer <token>. Никому не показывайте.",
        mapOf("token" to controller.currentToken()),
        ResponseType.TEXT
    )

    private fun tools(): SkillResult {
        val tools = controller.tools()
        val message = buildString {
            appendLine("🧰 MCP-инструменты (${tools.size}):")
            tools.forEach { tool ->
                appendLine("• ${tool.name} — ${tool.description}")
            }
            appendLine()
            append("Все вызовы навыков разрешены только с эффектом READ.")
        }
        return SkillResult.Success(
            message,
            mapOf("count" to tools.size, "tools" to tools.joinToString { it.name }),
            ResponseType.TEXT
        )
    }

    companion object {
        private val COMMANDS = setOf("start", "stop", "status", "token", "tools")
    }
}
