package com.pai.android.agent.mcp

import com.pai.android.agent.SkillRegistry
import com.pai.android.agent.ToolResult
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Управляет MCP-серверами: кеширует клиентов, обновляет список инструментов
 * и регистрирует их в SkillRegistry как обычные навыки.
 *
 * Dynamic tools use names `mcp_<server>_<tool>`; the agent approval policy
 * treats them as EXTERNAL and asks for confirmation unless the task policy
 * or global setting allows it.
 */
@Singleton
class McpClientManager @Inject constructor(
    private val store: McpConfigStore,
    private val skillRegistry: SkillRegistry,
    private val imageStore: McpImageStore,
    private val oauth: McpOAuthManager
) {
    private val clients = ConcurrentHashMap<String, McpClient>()
    private val registered = linkedMapOf<String, McpSkill>()
    private val refreshMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var started = false

    /** Регистрирует кешированные инструменты и запускает фоновое обновление. */
    @Synchronized
    fun attach() {
        if (started) return
        started = true
        registerCachedTools()
        scope.launch { refreshAll() }
    }

    @Synchronized
    fun registerCachedTools() {
        unregisterAll()
        val enabledIds = store.servers()
            .filter { it.enabled }
            .map { it.id }
            .toSet()
        store.allTools()
            .filter { it.serverId in enabledIds && !it.disabled }
            .forEach { info ->
                val tool = McpTool(this, info)
                val skill = McpSkill(tool)
                runCatching {
                    skillRegistry.register(skill)
                    registered[skill.name] = skill
                }.onFailure {
                    println("McpClientManager: register ${info.name} failed: ${it.message}")
                }
            }
        if (registered.isNotEmpty()) {
            println("McpClientManager: ${registered.size} MCP tool(s) registered")
        }
    }

    @Synchronized
    fun setToolEnabled(info: McpToolInfo, enabled: Boolean) {
        store.setToolEnabled(info.serverId, info.remoteName, enabled)
        registerCachedTools()
    }

    @Synchronized
    private fun unregisterAll() {
        registered.keys.toList().forEach { name ->
            runCatching { skillRegistry.unregister(name) }
        }
        registered.clear()
    }

    /** Обновляет все включённые серверы. Ошибки сохраняются в конфигурации. */
    suspend fun refreshAll(): Map<String, String?> {
        refreshMutex.withLock {
            val results = linkedMapOf<String, String?>()
            val enabled = store.servers().filter { it.enabled }
            for (config in enabled) {
                results[config.id] = refreshServerLocked(config)
            }
            registerCachedTools()
            return results
        }
    }

    /** Обновляет один сервер; возвращает null при успехе или текст ошибки. */
    suspend fun refreshServer(serverId: String): String? {
        refreshMutex.withLock {
            val config = store.server(serverId) ?: return "Сервер не найден"
            val error = refreshServerLocked(config)
            registerCachedTools()
            return error
        }
    }

    private suspend fun refreshServerLocked(config: McpServerConfig): String? {
        return try {
            if (!config.enabled) return null
            val client = clientFor(config)
            val tools = client.listTools()
            val names = mutableSetOf<String>()
            val infos = tools.map { remote ->
                val name = McpProtocol.sanitizeToolName(
                    config.name,
                    remote.name,
                    names,
                    serverKey = config.id
                )
                McpToolInfo(
                    serverId = config.id,
                    serverName = config.name,
                    remoteName = remote.name,
                    name = name,
                    description = remote.description,
                    inputSchema = remote.inputSchema,
                    disabled = remote.name in config.disabledTools.orEmpty()
                )
            }
            store.replaceTools(config.id, infos)
            store.markResult(config.id, null)
            clients[config.id] = client
            println("McpClientManager: ${config.name} -> ${infos.size} tool(s)")
            null
        } catch (e: Exception) {
            val message = friendly(e)
            store.markResult(config.id, message)
            // Старые инструменты могут указывать на другой URL/токен —
            // не отдаём агенту заведомо нерабочие имена.
            store.replaceTools(config.id, emptyList())
            clients.remove(config.id)
            println("McpClientManager: ${config.name} refresh failed: $message")
            message
        }
    }

    /** Проверка соединения без сохранения результата. */
    suspend fun testServer(
        name: String,
        url: String,
        authHeader: String,
        authValue: String?,
        serverId: String? = null
    ): Result<List<McpRemoteTool>> {
        return try {
            val existing = serverId?.let { store.server(it) }
            val staticToken = when {
                authValue != null -> authValue.trim()
                existing != null -> store.authValue(existing)
                else -> ""
            }
            val config = (existing ?: McpServerConfig()).copy(
                id = existing?.id ?: "test",
                name = name.ifBlank { "MCP" },
                url = url.trim().trimEnd('/'),
                authHeader = authHeader.ifBlank { "Authorization" }
            )
            if (!config.url.startsWith("https://") && !config.url.startsWith("http://")) {
                return Result.failure(
                    McpConfigException("URL должен начинаться с https:// или http://")
                )
            }
            val token = if (config.oauthEnabled) {
                val access = oauth.accessToken(config)
                if (access.isBlank()) {
                    return Result.failure(
                        McpConfigException("Требуется OAuth-подключение")
                    )
                }
                "Bearer $access"
            } else {
                staticToken
            }
            val tools = McpClient(config, token).listTools()
            Result.success(tools)
        } catch (e: Exception) {
            Result.failure(Exception(friendly(e)))
        }
    }

    suspend fun callTool(info: McpToolInfo, args: Map<String, Any>): ToolResult {
        val config = store.server(info.serverId)
            ?: return ToolResult.Error("MCP-сервер «${info.serverName}» не найден")
        if (!config.enabled) {
            return ToolResult.Error("MCP-сервер «${config.name}» выключен")
        }
        return try {
            val client = clients[info.serverId] ?: clientFor(config).also {
                clients[info.serverId] = it
            }
            val coerced = McpArgumentCoercer.coerce(info.inputSchema, args)
            val result = client.callTool(info.remoteName, coerced)
            if (result.success) {
                val imageFiles = imageStore.save(result.images)
                val markers = imageFiles.joinToString("\n") {
                    "[[mcp-image:${it.absolutePath}]]"
                }
                val output = listOf(result.output, markers)
                    .filter { it.isNotBlank() }
                    .joinToString("\n\n")
                    .ifBlank { "MCP: готово" }
                val data = mutableMapOf<String, Any>(
                    "mcp_server" to info.serverName,
                    "mcp_tool" to info.remoteName
                )
                if (imageFiles.isNotEmpty()) {
                    data["images"] = imageFiles.map { it.absolutePath }
                }
                ToolResult.Success(output = output, data = data)
            } else {
                ToolResult.Error(
                    result.error ?: "MCP-инструмент вернул ошибку"
                )
            }
        } catch (e: Exception) {
            val message = friendly(e)
            store.markResult(config.id, message)
            clients.remove(config.id)
            ToolResult.Error("MCP «${config.name}»: $message")
        }
    }

    fun invalidate(serverId: String) {
        clients.remove(serverId)
    }

    private suspend fun clientFor(config: McpServerConfig): McpClient {
        val token = if (config.oauthEnabled) {
            val access = oauth.accessToken(config)
            if (access.isBlank()) {
                throw McpConfigException("Требуется OAuth-подключение для «${config.name}»")
            }
            "Bearer $access"
        } else {
            store.authValue(config)
        }
        return McpClient(config, token)
    }

    private fun friendly(error: Throwable): String {
        val message = error.message ?: error.javaClass.simpleName
        return when {
            message.contains("401") || message.contains("403") ->
                "Требуется авторизация MCP — проверьте заголовок и токен"
            message.contains("Failed to connect", ignoreCase = true) ||
                message.contains("timeout", ignoreCase = true) ->
                "Сервер MCP недоступен: $message"
            else -> message.take(300)
        }
    }
}
