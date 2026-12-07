package com.pai.android.agent.mcp

import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class McpRemoteTool(
    val name: String,
    val description: String,
    val inputSchema: String
)

data class McpCallResult(
    val success: Boolean,
    val output: String,
    val error: String? = null
)

class McpException(message: String, val code: Int? = null) : Exception(message)

private class McpHttpException(val status: Int, message: String) : Exception(message)

/**
 * Минимальный MCP-клиент для Streamable HTTP.
 *
 * Умеет initialize, notifications/initialized, tools/list (с cursor) и
 * tools/call. Ответы принимает как application/json и как text/event-stream.
 * Stdio-транспорт на Android не используется.
 */
class McpClient(
    private val config: McpServerConfig,
    private val authValue: String
) {
    companion object {
        private const val DEFAULT_PROTOCOL = "2024-11-05"
        private const val MAX_TOOLS = 200
        private val JSON = "application/json".toMediaType()
        private val HTTP by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .callTimeout(60, TimeUnit.SECONDS)
                .build()
        }
    }

    private data class Session(
        val sessionId: String?,
        val protocolVersion: String
    )

    private val gson = com.google.gson.Gson()
    private val nextId = AtomicLong(1)
    private val mutex = Mutex()
    private var session: Session? = null

    suspend fun listTools(): List<McpRemoteTool> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val tools = mutableListOf<McpRemoteTool>()
            var cursor: String? = null
            do {
                val params = if (cursor.isNullOrBlank()) emptyMap<String, Any>() else {
                    mapOf("cursor" to cursor!!)
                }
                val result = request("tools/list", params)
                val array = result.optJSONArray("tools") ?: JSONArray()
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val name = item.optString("name").trim()
                    if (name.isEmpty()) continue
                    tools += McpRemoteTool(
                        name = name,
                        description = item.optString("description").trim(),
                        inputSchema = item.optJSONObject("inputSchema")?.toString()
                            ?: """{"type":"object","properties":{}}"""
                    )
                    if (tools.size >= MAX_TOOLS) break
                }
                cursor = result.optString("nextCursor").takeIf { it.isNotBlank() }
            } while (!cursor.isNullOrBlank() && tools.size < MAX_TOOLS)
            tools
        }
    }

    suspend fun callTool(name: String, arguments: Map<String, Any>): McpCallResult =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    val result = request(
                        "tools/call",
                        mapOf("name" to name, "arguments" to arguments)
                    )
                    val isError = result.optBoolean("isError", false)
                    val text = McpProtocol.formatCallResult(result)
                    if (isError) {
                        McpCallResult(false, "", text.ifBlank { "MCP tool returned an error" })
                    } else {
                        McpCallResult(true, text)
                    }
                } catch (e: Exception) {
                    McpCallResult(false, "", e.message ?: e.javaClass.simpleName)
                }
            }
        }

    private suspend fun ensureSession(): Session {
        session?.let { return it }
        val id = nextId.getAndIncrement()
        val body = gson.toJson(
            mapOf(
                "jsonrpc" to "2.0",
                "id" to id,
                "method" to "initialize",
                "params" to mapOf(
                    "protocolVersion" to DEFAULT_PROTOCOL,
                    "capabilities" to emptyMap<String, Any>(),
                    "clientInfo" to mapOf(
                        "name" to "PAI Android",
                        "version" to "0.12.1"
                    )
                )
            )
        )
        val (json, sessionId) = post(body, null, id)
        val error = json.optJSONObject("error")
        if (error != null) {
            throw McpException(
                error.optString("message").ifBlank { "MCP initialize failed" },
                error.optInt("code")
            )
        }
        val result = json.optJSONObject("result")
            ?: throw McpException("MCP initialize returned no result")
        val protocol = result.optString("protocolVersion").ifBlank { DEFAULT_PROTOCOL }
        val created = Session(
            sessionId = sessionId?.takeIf { it.isNotBlank() },
            protocolVersion = protocol
        )
        session = created
        sendInitialized(created)
        return created
    }

    private suspend fun sendInitialized(session: Session) {
        val body = gson.toJson(
            mapOf(
                "jsonrpc" to "2.0",
                "method" to "notifications/initialized"
            )
        )
        runCatching { post(body, session, null) }
    }

    private suspend fun request(method: String, params: Map<String, Any>): JSONObject {
        val firstSession = ensureSession()
        return try {
            doRequest(method, params, firstSession)
        } catch (e: McpHttpException) {
            // Сервер мог потерять сессию после перезапуска.
            if (e.status in 400..404 && firstSession.sessionId != null) {
                session = null
                doRequest(method, params, ensureSession())
            } else {
                throw e
            }
        }
    }

    private suspend fun doRequest(
        method: String,
        params: Map<String, Any>,
        session: Session
    ): JSONObject {
        val id = nextId.getAndIncrement()
        val body = gson.toJson(
            mapOf(
                "jsonrpc" to "2.0",
                "id" to id,
                "method" to method,
                "params" to params
            )
        )
        val (json, _) = post(body, session, id)
        val error = json.optJSONObject("error")
        if (error != null) {
            throw McpException(
                error.optString("message").ifBlank { "MCP error" },
                error.optInt("code")
            )
        }
        return json.optJSONObject("result")
            ?: throw McpException("MCP returned no result for $method")
    }

    private fun post(
        body: String,
        session: Session?,
        expectedId: Long?
    ): Pair<JSONObject, String?> {
        val builder = Request.Builder()
            .url(config.url)
            .post(body.toRequestBody(JSON))
            .header("Accept", "application/json, text/event-stream")
            .header("User-Agent", "PAI-Android-MCP/0.12.1")
        session?.let {
            builder.header("MCP-Protocol-Version", it.protocolVersion)
            it.sessionId?.let { id -> builder.header("Mcp-Session-Id", id) }
        }
        if (authValue.isNotBlank()) {
            builder.header(config.authHeader.ifBlank { "Authorization" }, authValue)
        }
        HTTP.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                val text = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                if (response.code == 401 || response.code == 403) {
                    throw McpHttpException(response.code, "Требуется авторизация MCP (HTTP ${response.code})")
                }
                throw McpHttpException(
                    response.code,
                    "MCP HTTP ${response.code}: ${text.take(300)}"
                )
            }
            val sessionId = response.header("Mcp-Session-Id")
            val contentType = response.header("Content-Type").orEmpty()
            val json = if (contentType.contains("text/event-stream", ignoreCase = true)) {
                val source = response.body?.source()
                    ?: throw McpException("MCP вернул пустой SSE-поток")
                McpProtocol.parseSse(source, expectedId)
            } else {
                val text = response.body?.string().orEmpty()
                if (text.isBlank()) JSONObject() else JSONObject(text)
            }
            return json to sessionId
        }
    }
}
