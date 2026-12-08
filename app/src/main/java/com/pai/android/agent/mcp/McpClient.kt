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

data class McpImageBlock(
    val mimeType: String,
    val data: String
)

data class McpCallResult(
    val success: Boolean,
    val output: String,
    val error: String? = null,
    val images: List<McpImageBlock> = emptyList()
)

class McpException(
    message: String,
    val code: Int? = null,
    val data: JSONObject? = null
) : Exception(message)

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
        private const val MODERN_PROTOCOL = "2026-07-28"
        private const val DEFAULT_LEGACY_PROTOCOL = "2024-11-05"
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
        val protocolVersion: String,
        val modern: Boolean
    )

    private data class Discovery(
        val modern: Boolean,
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
                    val images = McpProtocol.extractImages(result)
                    if (isError) {
                        McpCallResult(
                            success = false,
                            output = "",
                            error = text.ifBlank { "MCP tool returned an error" },
                            images = images
                        )
                    } else {
                        McpCallResult(true, text, images = images)
                    }
                } catch (e: Exception) {
                    McpCallResult(false, "", e.message ?: e.javaClass.simpleName)
                }
            }
        }

    private suspend fun ensureSession(): Session {
        session?.let { return it }
        val discovery = runCatching { discover() }
            .getOrElse { error ->
                if (isDiscoverUnsupported(error)) null else throw error
            }
        if (discovery?.modern == true) {
            val created = Session(
                sessionId = null,
                protocolVersion = discovery.protocolVersion,
                modern = true
            )
            session = created
            return created
        }
        val created = initializeLegacy(discovery?.protocolVersion)
        session = created
        return created
    }

    /**
     * Новые серверы (2026-07-28+) отвечают на server/discover без initialize
     * и без Mcp-Session-Id. Старые вернут method-not-found — тогда ниже
     * включается legacy initialize.
     */
    private suspend fun discover(): Discovery? {
        val id = nextId.getAndIncrement()
        val body = gson.toJson(
            mapOf(
                "jsonrpc" to "2.0",
                "id" to id,
                "method" to "server/discover",
                "params" to mapOf("_meta" to clientMeta(MODERN_PROTOCOL))
            )
        )
        val (json, _) = post(
            body = body,
            session = null,
            expectedId = id,
            protocolVersion = MODERN_PROTOCOL
        )
        val error = json.optJSONObject("error")
        if (error != null) {
            throw McpException(
                error.optString("message").ifBlank { "server/discover failed" },
                error.optInt("code"),
                error.optJSONObject("data")
            )
        }
        val result = json.optJSONObject("result") ?: return null
        val versions = result.optJSONArray("supportedVersions") ?: return null
        val supported = (0 until versions.length())
            .mapNotNull { versions.optString(it).takeIf(String::isNotBlank) }
        if (MODERN_PROTOCOL in supported) {
            return Discovery(modern = true, protocolVersion = MODERN_PROTOCOL)
        }
        val legacy = supported
            .filter { it != MODERN_PROTOCOL }
            .maxOrNull()
            ?: return null
        return Discovery(modern = false, protocolVersion = legacy)
    }

    private fun isDiscoverUnsupported(error: Throwable): Boolean {
        if (error is McpHttpException) {
            return error.status in setOf(400, 404, 405, 406, 501)
        }
        if (error is McpException) {
            val message = error.message.orEmpty().lowercase()
            return error.code == -32601 ||
                message.contains("method not found") ||
                message.contains("unknown method") ||
                message.contains("not implemented")
        }
        return false
    }

    private suspend fun initializeLegacy(preferredVersion: String?): Session {
        val versions = linkedSetOf<String>()
        preferredVersion?.takeIf { it.isNotBlank() }?.let(versions::add)
        versions.add(DEFAULT_LEGACY_PROTOCOL)
        var lastError: Exception? = null
        var index = 0
        while (index < versions.size) {
            val version = versions.elementAt(index)
            try {
                return doInitialize(version)
            } catch (e: McpException) {
                lastError = e
                if (e.code != -32022) throw e
                val supported = e.data?.optJSONArray("supported")
                if (supported != null) {
                    for (i in 0 until supported.length()) {
                        supported.optString(i)
                            .takeIf { it.isNotBlank() && it != MODERN_PROTOCOL }
                            ?.let(versions::add)
                    }
                }
            }
            index++
        }
        throw lastError ?: McpException("MCP initialize failed")
    }

    private suspend fun doInitialize(version: String): Session {
        val id = nextId.getAndIncrement()
        val body = gson.toJson(
            mapOf(
                "jsonrpc" to "2.0",
                "id" to id,
                "method" to "initialize",
                "params" to mapOf(
                    "protocolVersion" to version,
                    "capabilities" to emptyMap<String, Any>(),
                    "clientInfo" to mapOf(
                        "name" to "PAI Android",
                        "version" to "0.12.1"
                    )
                )
            )
        )
        val (json, sessionId) = post(
            body = body,
            session = null,
            expectedId = id,
            protocolVersion = version
        )
        val error = json.optJSONObject("error")
        if (error != null) {
            throw McpException(
                error.optString("message").ifBlank { "MCP initialize failed" },
                error.optInt("code"),
                error.optJSONObject("data")
            )
        }
        val result = json.optJSONObject("result")
            ?: throw McpException("MCP initialize returned no result")
        val protocol = result.optString("protocolVersion").ifBlank { version }
        val created = Session(
            sessionId = sessionId?.takeIf { it.isNotBlank() },
            protocolVersion = protocol,
            modern = false
        )
        sendInitialized(created)
        return created
    }

    private suspend fun sendInitialized(session: Session) {
        if (session.modern) return
        val body = gson.toJson(
            mapOf(
                "jsonrpc" to "2.0",
                "method" to "notifications/initialized"
            )
        )
        runCatching { post(body, session, null) }
    }

    private fun clientMeta(version: String): Map<String, Any> = mapOf(
        "io.modelcontextprotocol/protocolVersion" to version,
        "io.modelcontextprotocol/clientInfo" to mapOf(
            "name" to "PAI Android",
            "version" to "0.12.1"
        ),
        "io.modelcontextprotocol/clientCapabilities" to emptyMap<String, Any>()
    )

    private suspend fun request(method: String, params: Map<String, Any>): JSONObject {
        val firstSession = ensureSession()
        return try {
            doRequest(method, params, firstSession)
        } catch (e: McpHttpException) {
            // Сервер мог потерять сессию после перезапуска или обновиться.
            if (e.status in 400..404) {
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
        val effectiveParams = if (session.modern) {
            withClientMeta(params, session.protocolVersion)
        } else {
            params
        }
        val body = gson.toJson(
            mapOf(
                "jsonrpc" to "2.0",
                "id" to id,
                "method" to method,
                "params" to effectiveParams
            )
        )
        val (json, _) = post(body, session, id)
        val error = json.optJSONObject("error")
        if (error != null) {
            throw McpException(
                error.optString("message").ifBlank { "MCP error" },
                error.optInt("code"),
                error.optJSONObject("data")
            )
        }
        return json.optJSONObject("result")
            ?: throw McpException("MCP returned no result for $method")
    }

    private fun withClientMeta(params: Map<String, Any>, version: String): Map<String, Any> {
        val existing = params["_meta"] as? Map<*, *>
        val existingMap = existing?.entries
            ?.filter { it.key != null }
            ?.associate { it.key.toString() to (it.value ?: "") }
            .orEmpty()
        val merged = existingMap + clientMeta(version)
        return params + ("_meta" to merged)
    }

    private fun post(
        body: String,
        session: Session?,
        expectedId: Long?,
        protocolVersion: String? = session?.protocolVersion
    ): Pair<JSONObject, String?> {
        val builder = Request.Builder()
            .url(config.url)
            .post(body.toRequestBody(JSON))
            .header("Accept", "application/json, text/event-stream")
            .header("User-Agent", "PAI-Android-MCP/0.12.1")
        protocolVersion?.let { builder.header("MCP-Protocol-Version", it) }
        if (session?.modern == true || protocolVersion == MODERN_PROTOCOL) {
            val payload = runCatching { JSONObject(body) }.getOrNull()
            val method = payload?.optString("method").orEmpty()
            if (method.isNotBlank()) {
                builder.header("Mcp-Method", method)
                val name = when (method) {
                    "tools/call", "prompts/get" ->
                        payload?.optJSONObject("params")?.optString("name")
                    "resources/read" ->
                        payload?.optJSONObject("params")?.optString("uri")
                    else -> null
                }
                if (!name.isNullOrBlank()) {
                    builder.header("Mcp-Name", McpProtocol.encodeHeaderValue(name))
                }
            }
        }
        session?.sessionId?.let { id -> builder.header("Mcp-Session-Id", id) }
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
