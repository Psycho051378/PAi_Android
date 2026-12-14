package com.pai.android.agent.mcp

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.pai.android.MainActivity
import com.pai.android.agent.ContextEngine
import com.pai.android.agent.SkillRegistry
import com.pai.android.agent.SkillResult
import com.pai.android.agent.runtime.AgentActionPolicy
import com.pai.android.agent.runtime.StepEffect
import com.pai.android.agent.skills.home.security.SecretCipher
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

/**
 * Небольшой MCP-сервер (Streamable HTTP, JSON-ответы) для доступа к телефону.
 *
 * По умолчанию слушает только loopback; LAN включается явно и требует
 * подтверждения через политику. Авторизация — постоянный bearer-токен,
 * который хранится зашифрованным. Наружу отдаются только инструменты
 * чтения: контекст, список навыков и вызов навыка с эффектом READ.
 */
@Singleton
class McpServerController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val skillRegistry: SkillRegistry,
    private val actionPolicy: AgentActionPolicy,
    private val contextEngine: ContextEngine,
    private val secretVault: com.pai.android.agent.security.SecretVault,
    private val cipher: SecretCipher
) {

    data class Status(
        val running: Boolean,
        val port: Int,
        val bindLan: Boolean,
        val startedAt: Long,
        val requests: Long,
        val lastRequestAt: Long,
        val tokenMasked: String,
        val endpoints: List<String> = emptyList()
    )

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptThread: Thread? = null

    @Volatile
    private var bindLan: Boolean = false

    @Volatile
    private var startedAt: Long = 0L

    @Volatile
    private var token: String = ""

    @Volatile
    private var sessionId: String = ""

    private val requests = AtomicLong(0)

    @Volatile
    private var lastRequestAt: Long = 0L

    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "mcp-server-request").apply { isDaemon = true }
    }

    init {
        token = loadToken()
    }

    @Synchronized
    fun start(port: Int = DEFAULT_PORT, exposeLan: Boolean = false): Result<Status> {
        if (serverSocket != null) {
            return Result.success(status())
        }
        val safePort = if (port == 0) 0 else port.coerceIn(1024, 65535)
        return try {
            val address = if (exposeLan) {
                InetAddress.getByName("0.0.0.0")
            } else {
                InetAddress.getByName("127.0.0.1")
            }
            val socket = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(address, safePort))
            }
            serverSocket = socket
            bindLan = exposeLan
            startedAt = System.currentTimeMillis()
            sessionId = randomHex(16)
            acceptThread = thread(name = "mcp-server-accept", isDaemon = true) {
                acceptLoop(socket)
            }
            postStatusNotification(socket.localPort, exposeLan)
            Result.success(status())
        } catch (e: Exception) {
            serverSocket = null
            Result.failure(e)
        }
    }

    @Synchronized
    fun stop(): Boolean {
        val socket = serverSocket ?: return false
        serverSocket = null
        runCatching { socket.close() }
        acceptThread = null
        bindLan = false
        cancelStatusNotification()
        return true
    }

    fun status(): Status {
        val socket = serverSocket
        val running = socket != null && !socket.isClosed
        val port = socket?.localPort ?: 0
        val hosts = when {
            !running -> emptyList()
            bindLan -> lanAddresses().ifEmpty { listOf("0.0.0.0") }
            else -> listOf("127.0.0.1")
        }
        return Status(
            running = running,
            port = port,
            bindLan = bindLan,
            startedAt = startedAt,
            requests = requests.get(),
            lastRequestAt = lastRequestAt,
            tokenMasked = token.take(4) + "…" + token.takeLast(4),
            endpoints = hosts.map { "http://$it:$port/mcp" }
        )
    }

    /** IPv4-адреса телефона в локальной сети (без loopback). */
    private fun lanAddresses(): List<String> = runCatching {
        val interfaces = java.net.NetworkInterface.getNetworkInterfaces() ?: return emptyList()
        val result = mutableListOf<String>()
        while (interfaces.hasMoreElements()) {
            val network = interfaces.nextElement()
            if (!network.isUp || network.isLoopback) continue
            val addresses = network.inetAddresses
            while (addresses.hasMoreElements()) {
                val address = addresses.nextElement()
                if (address is java.net.Inet4Address &&
                    address.isSiteLocalAddress &&
                    !address.isLoopbackAddress
                ) {
                    address.hostAddress?.let { if (it !in result) result.add(it) }
                }
            }
        }
        result
    }.getOrDefault(emptyList())

    /** Полный токен нужен пользователю для настройки MCP-клиента. */
    fun currentToken(): String = token

    fun tools(): List<McpServerTool> = listOf(
        McpServerTool(
            name = "pai_context",
            description = "Current phone context: time, battery, location, active tasks, notifications summary.",
            inputSchema = """{"type":"object","properties":{}}"""
        ),
        McpServerTool(
            name = "pai_skills",
            description = "List skills available on this phone with short descriptions.",
            inputSchema = """{"type":"object","properties":{}}"""
        ),
        McpServerTool(
            name = "pai_call_skill",
            description = "Call one of the read-only phone skills from the MCP allowlist " +
                "(${MCP_READ_SKILLS.joinToString()}). AgentActionPolicy must also classify the " +
                "call as READ. Write, external and irreversible steps are rejected.",
            inputSchema = """
                {"type":"object","properties":{
                  "skill":{"type":"string"},
                  "params":{"type":"object","additionalProperties":true}
                },"required":["skill"]}
            """.trimIndent()
        )
    )

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (_: Exception) {
                break
            }
            executor.execute { handleClient(client) }
        }
    }

    private fun handleClient(client: Socket) {
        client.use { socket ->
            socket.soTimeout = 20_000
            try {
                val request = readRequest(socket) ?: return
                if (request.path == "/health") {
                    writeJson(socket.getOutputStream(), 200, """{"status":"ok"}""")
                    return
                }
                if (request.path != "/mcp") {
                    writeJson(socket.getOutputStream(), 404, errorJson("Not found"))
                    return
                }
                if (!authorized(request.headers["authorization"].orEmpty())) {
                    writeJson(
                        socket.getOutputStream(),
                        401,
                        errorJson("Unauthorized"),
                        extraHeaders = mapOf("WWW-Authenticate" to "Bearer")
                    )
                    return
                }
                if (request.method != "POST") {
                    writeJson(socket.getOutputStream(), 405, errorJson("Method not allowed"))
                    return
                }
                val payload = request.body.toString(Charsets.UTF_8)
                requests.incrementAndGet()
                lastRequestAt = System.currentTimeMillis()
                val response = handleRpc(payload)
                if (response == null) {
                    writeJson(socket.getOutputStream(), 202, "")
                } else {
                    writeJson(socket.getOutputStream(), 200, response)
                }
            } catch (_: Exception) {
                runCatching {
                    writeJson(socket.getOutputStream(), 500, errorJson("Server error"))
                }
            }
        }
    }

    private data class HttpRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: ByteArray
    )

    private fun readRequest(socket: Socket): HttpRequest? {
        val input = socket.getInputStream()
        val headerBuffer = ByteArrayOutputStream()
        val delimiter = byteArrayOf(13, 10, 13, 10)
        val tail = ArrayDeque<Int>()
        while (headerBuffer.size() < MAX_HEADER) {
            val next = input.read()
            if (next < 0) return null
            headerBuffer.write(next)
            tail.addLast(next)
            while (tail.size > 4) tail.removeFirst()
            if (tail.size == 4 && tail.toByteArray().contentEquals(delimiter)) break
        }
        val headerText = headerBuffer.toString(Charsets.UTF_8.name())
        val lines = headerText.split("\r\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        val requestLine = lines.first().split(' ')
        if (requestLine.size < 2) return null
        val headers = mutableMapOf<String, String>()
        lines.drop(1).forEach { line ->
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase()] =
                    line.substring(colon + 1).trim()
            }
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length < 0 || length > MAX_BODY) return null
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val count = input.read(body, read, length - read)
            if (count < 0) break
            read += count
        }
        if (read < length) return null
        return HttpRequest(
            method = requestLine[0].uppercase(),
            path = requestLine[1].substringBefore('?'),
            headers = headers,
            body = body
        )
    }

    private fun ArrayDeque<Int>.toByteArray(): ByteArray =
        ByteArray(size) { index -> this[index].toByte() }

    private fun handleRpc(raw: String): String? {
        if (raw.isBlank()) return rpcError(null, -32700, "Parse error")
        val request = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return rpcError(null, -32700, "Parse error")
        }
        val id = request.opt("id")
        val method = request.optString("method")
        val params = request.optJSONObject("params") ?: JSONObject()
        return when (method) {
            "notifications/initialized", "notifications/cancelled" -> null
            "initialize" -> rpcResult(
                id,
                JSONObject().apply {
                    put("protocolVersion", supportedProtocol(params.optString("protocolVersion")))
                    put(
                        "capabilities",
                        JSONObject().put("tools", JSONObject().put("listChanged", false))
                    )
                    put(
                        "serverInfo",
                        JSONObject().apply {
                            put("name", "pai-android")
                            put("version", "1.0")
                        }
                    )
                }
            )
            "ping" -> rpcResult(id, JSONObject())
            "tools/list" -> rpcResult(
                id,
                JSONObject().put(
                    "tools",
                    JSONArray().apply {
                        tools().forEach { tool ->
                            put(
                                JSONObject().apply {
                                    put("name", tool.name)
                                    put("description", tool.description)
                                    put("inputSchema", JSONObject(tool.inputSchema))
                                }
                            )
                        }
                    }
                )
            )
            "tools/call" -> {
                val name = params.optString("name")
                val arguments = params.optJSONObject("arguments") ?: JSONObject()
                rpcResult(id, callTool(name, arguments))
            }
            else -> rpcError(id, -32601, "Method not found: $method")
        }
    }

    private suspend fun callToolInternal(name: String, arguments: JSONObject): JSONObject = when (name) {
        "pai_context" -> {
            val text = contextEngine.formatForPrompt().take(MAX_TEXT)
            toolText(text)
        }
        "pai_skills" -> {
            val text = skillRegistry.getAllSkills()
                .sortedBy { it.name }
                .joinToString("\n") { skill ->
                    "${skill.name}: ${skill.description.take(200)}"
                }
                .take(MAX_TEXT)
            toolText(text)
        }
        "pai_call_skill" -> {
            val skillName = arguments.optString("skill").trim()
            if (skillName.isBlank()) {
                toolError("Укажите skill")
            } else if (skillName !in MCP_READ_SKILLS) {
                toolError(
                    "Навык $skillName не входит в read-only allowlist MCP: " +
                        MCP_READ_SKILLS.joinToString()
                )
            } else {
                val skill = skillRegistry.getSkill(skillName)
                if (skill == null) {
                    toolError("Навык не найден: $skillName")
                } else {
                    val params = jsonToMap(arguments.optJSONObject("params") ?: JSONObject())
                    val decision = actionPolicy.classify(skillName, params)
                    if (decision.effect != StepEffect.READ) {
                        toolError(
                            "Навык $skillName классифицирован как ${decision.effect}; " +
                                "MCP-сервер разрешает только READ"
                        )
                    } else {
                        when (val result = skill.execute(params)) {
                            is SkillResult.Success ->
                                toolText(result.message.take(MAX_TEXT))
                            is SkillResult.Error ->
                                toolError(result.message.take(2_000))
                            is SkillResult.ConfirmationRequired ->
                                toolError("Требуется подтверждение пользователя: ${result.question}")
                        }
                    }
                }
            }
        }
        else -> toolError("Неизвестный инструмент: $name")
    }

    private fun callTool(name: String, arguments: JSONObject): JSONObject =
        runBlockingTool(name, arguments)

    private fun runBlockingTool(name: String, arguments: JSONObject): JSONObject =
        kotlinx.coroutines.runBlocking { callToolInternal(name, arguments) }

    private fun toolText(text: String): JSONObject = JSONObject().apply {
        put("isError", false)
        put(
            "content",
            JSONArray().put(
                JSONObject().apply {
                    put("type", "text")
                    put("text", text)
                }
            )
        )
    }

    private fun toolError(message: String): JSONObject = JSONObject().apply {
        put("isError", true)
        put(
            "content",
            JSONArray().put(
                JSONObject().apply {
                    put("type", "text")
                    put("text", message)
                }
            )
        )
    }

    private fun rpcResult(id: Any?, result: JSONObject): String = JSONObject().apply {
        put("jsonrpc", "2.0")
        put("id", id ?: JSONObject.NULL)
        put("result", result)
    }.toString()

    private fun rpcError(id: Any?, code: Int, message: String): String = JSONObject().apply {
        put("jsonrpc", "2.0")
        put("id", id ?: JSONObject.NULL)
        put(
            "error",
            JSONObject().apply {
                put("code", code)
                put("message", message)
            }
        )
    }.toString()

    private fun errorJson(message: String): String =
        JSONObject().put("error", message).toString()

    private fun supportedProtocol(requested: String): String = when (requested) {
        "2024-11-05", "2025-03-26", "2025-06-18" -> requested
        else -> "2024-11-05"
    }

    private fun authorized(header: String): Boolean {
        val expected = "Bearer $token"
        return MessageDigest.isEqual(
            header.toByteArray(Charsets.UTF_8),
            expected.toByteArray(Charsets.UTF_8)
        )
    }

    private fun writeJson(
        output: OutputStream,
        status: Int,
        body: String,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (status) {
            200 -> "OK"
            202 -> "Accepted"
            401 -> "Unauthorized"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            413 -> "Payload Too Large"
            else -> "Error"
        }
        val headers = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Connection: close\r\n")
            if (sessionId.isNotBlank()) append("Mcp-Session-Id: $sessionId\r\n")
            extraHeaders.forEach { (key, value) -> append("$key: $value\r\n") }
            append("\r\n")
        }.toByteArray(Charsets.UTF_8)
        output.write(headers)
        output.write(bytes)
        output.flush()
    }

    private fun jsonToMap(obj: JSONObject): Map<String, Any> {
        val map = mutableMapOf<String, Any>()
        obj.keys().forEach { key ->
            map[key] = jsonValue(obj.get(key))
        }
        return map
    }

    private fun jsonValue(value: Any?): Any = when (value) {
        null, JSONObject.NULL -> ""
        is JSONObject -> jsonToMap(value)
        is JSONArray -> buildList {
            for (index in 0 until value.length()) add(jsonValue(value.get(index)))
        }
        else -> value
    }

    private fun postStatusNotification(port: Int, bindLan: Boolean) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            manager.getNotificationChannel(CHANNEL_ID) == null
        ) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "PAI MCP server",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Показывает, что MCP-сервер телефона запущен"
                    setShowBadge(false)
                }
            )
        }
        val open = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID + 1,
            Intent(context, McpServerStopReceiver::class.java).apply {
                action = McpServerStopReceiver.ACTION_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val host = if (bindLan) {
            lanAddresses().firstOrNull() ?: "0.0.0.0"
        } else {
            "127.0.0.1"
        }
        val endpoint = "http://$host:$port/mcp"
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("PAI MCP-сервер работает")
            .setContentText(endpoint)
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "$endpoint\nТолько read-only инструменты. Токен: Настройки → MCP."
                )
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Остановить", stop)
            .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }
    }

    private fun cancelStatusNotification() {
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }
    }

    private fun loadToken(): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val migrated = secretVault.getOrMigrate(
            com.pai.android.agent.security.SecretVault.MCP_SERVER_TOKEN
        ) {
            prefs.getString(KEY_TOKEN, null)?.let { stored ->
                runCatching { cipher.decrypt(stored) }.getOrNull()
            }
        }
        if (migrated.isNotBlank()) {
            prefs.edit().remove(KEY_TOKEN).apply()
            return migrated
        }
        val generated = randomHex(24)
        secretVault.put(
            com.pai.android.agent.security.SecretVault.MCP_SERVER_TOKEN,
            generated
        )
        prefs.edit().remove(KEY_TOKEN).apply()
        return generated
    }

    private fun randomHex(bytes: Int): String {
        val buffer = ByteArray(bytes)
        SecureRandom().nextBytes(buffer)
        return buffer.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val DEFAULT_PORT = 8765
        private const val MAX_BODY = 1_048_576
        private const val MAX_HEADER = 16_384
        private const val MAX_TEXT = 20_000
        private const val PREFS = "mcp_server"
        private const val KEY_TOKEN = "token"
        private const val CHANNEL_ID = "mcp_server_status"
        private const val NOTIFICATION_ID = 7301

        /**
         * Явный allowlist вместо «все READ-навыки»: новый чувствительный
         * навык не станет доступен по MCP автоматически.
         */
        val MCP_READ_SKILLS = setOf(
            "weather", "location", "app_help", "rag", "data", "office",
            "diagram", "maps", "file_system", "document_analysis"
        )
    }
}

data class McpServerTool(
    val name: String,
    val description: String,
    val inputSchema: String
)
