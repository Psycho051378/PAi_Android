package com.pai.android.agent.mcp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.pai.android.agent.SkillRegistry
import com.pai.android.agent.SkillResult
import com.pai.android.agent.skills.home.security.SecretCipher
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class McpClientInstrumentedTest {

    @Test
    fun initializesListsAndCallsToolsOverStreamableHttp() = runBlocking {
        val server = MockMcpServer()
        try {
            val client = McpClient(
                McpServerConfig(
                    name = "Mock",
                    url = "http://127.0.0.1:${server.port}/mcp"
                ),
                authValue = ""
            )

            val tools = client.listTools()
            assertEquals(1, tools.size)
            assertEquals("echo", tools.first().name)
            assertTrue(tools.first().inputSchema.contains("\"text\""))

            val result = client.callTool("echo", mapOf("text" to "привет"))
            assertTrue(result.error ?: "", result.success)
            assertTrue(result.output.contains("Echo: привет"))

            val methods = server.requests.map { it.optString("method") }
            assertTrue(methods.contains("initialize"))
            assertTrue(methods.contains("notifications/initialized"))
            assertTrue(methods.contains("tools/list"))
            assertTrue(methods.contains("tools/call"))

            val listRequest = server.requests.last { it.optString("method") == "tools/list" }
            assertEquals("test-session", listRequest.optString("_session"))
        } finally {
            server.close()
        }
    }

    @Test
    fun managerDiscoversAndRegistersMcpSkill() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val server = MockMcpServer()
        val store = McpConfigStore(context, SecretCipher())
        val registry = SkillRegistry()
        val manager = McpClientManager(
            store,
            registry,
            McpImageStore(context),
            McpOAuthManager(context, store, McpOAuthDiscovery())
        )
        val config = store.save(
            name = "MockTest${System.nanoTime().toString().takeLast(6)}",
            url = "http://127.0.0.1:${server.port}/mcp",
            authHeader = "Authorization",
            authValue = "Bearer test-token",
            enabled = true
        )
        try {
            assertTrue(config.authValueEncrypted.isNotBlank())
            assertTrue(!config.authValueEncrypted.contains("test-token"))
            assertEquals("Bearer test-token", store.authValue(config))

            val error = manager.refreshServer(config.id)
            assertNull(error)

            val tool = store.allTools().firstOrNull {
                it.serverId == config.id && it.remoteName == "echo"
            }
            assertNotNull(tool)
            val skill = registry.getAllSkills().firstOrNull { it.name == tool!!.name }
            assertNotNull(skill)
            val result = skill!!.execute(mapOf("text" to "hello"))
            assertTrue(result.toString(), result is SkillResult.Success)
            assertTrue((result as SkillResult.Success).message.contains("Echo: hello"))
        } finally {
            store.delete(config.id)
            manager.invalidate(config.id)
            server.close()
        }
    }

    @Test
    fun modernServerUsesDiscoverWithoutInitialize() = runBlocking {
        val server = MockMcpServer(modern = true)
        try {
            val client = McpClient(
                McpServerConfig(
                    name = "Modern",
                    url = "http://127.0.0.1:${server.port}/mcp"
                ),
                authValue = ""
            )

            val tools = client.listTools()
            assertEquals(1, tools.size)
            val result = client.callTool("echo", mapOf("text" to "modern"))
            assertTrue(result.error ?: "", result.success)
            assertTrue(result.output.contains("Echo: modern"))

            val methods = server.requests.map { it.optString("method") }
            assertTrue(methods.contains("server/discover"))
            assertTrue(!methods.contains("initialize"))
            assertTrue(!methods.contains("notifications/initialized"))

            val listRequest = server.requests.last { it.optString("method") == "tools/list" }
            assertEquals("2026-07-28", listRequest.optString("_protocol"))
            assertEquals("", listRequest.optString("_session"))
            assertEquals("tools/list", listRequest.optString("_methodHeader"))

            val discoverRequest = server.requests.last {
                it.optString("method") == "server/discover"
            }
            assertEquals("server/discover", discoverRequest.optString("_methodHeader"))

            val callRequest = server.requests.last { it.optString("method") == "tools/call" }
            assertEquals("tools/call", callRequest.optString("_methodHeader"))
            assertEquals("echo", callRequest.optString("_nameHeader"))
        } finally {
            server.close()
        }
    }

    /** Минимальный HTTP/1.1 MCP-сервер для одного клиента. */
    private class MockMcpServer(private val modern: Boolean = false) {
        private val socket = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
        val port: Int = socket.localPort
        val requests = CopyOnWriteArrayList<JSONObject>()
        private val worker = thread(isDaemon = true, name = "mock-mcp") {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                runCatching { handle(client) }
            }
        }

        fun close() {
            runCatching { socket.close() }
        }

        private fun handle(client: Socket) {
            client.use { connection ->
                val (headers, body) = readRequest(connection.getInputStream())
                val json = runCatching { JSONObject(body.toString(Charsets.UTF_8)) }
                    .getOrDefault(JSONObject())
                val method = json.optString("method")
                val id = json.optLong("id", -1)
                val request = JSONObject(json.toString())
                if (headers.contains("Mcp-Session-Id: test-session", ignoreCase = true)) {
                    request.put("_session", "test-session")
                }
                val protocol = json.optJSONObject("params")
                    ?.optJSONObject("_meta")
                    ?.optString("io.modelcontextprotocol/protocolVersion")
                    .orEmpty()
                if (protocol.isNotBlank()) request.put("_protocol", protocol)
                Regex("(?im)^Mcp-Method:\\s*(.+)$").find(headers)
                    ?.groupValues?.get(1)?.trim()
                    ?.let { request.put("_methodHeader", it) }
                Regex("(?im)^Mcp-Name:\\s*(.+)$").find(headers)
                    ?.groupValues?.get(1)?.trim()
                    ?.let { request.put("_nameHeader", it) }
                requests += request
                when (method) {
                    "server/discover" -> {
                        if (modern) {
                            respondJson(
                                connection,
                                """{"jsonrpc":"2.0","id":$id,"result":{"resultType":"complete","supportedVersions":["2026-07-28"],"capabilities":{"tools":{}},"_meta":{"io.modelcontextprotocol/serverInfo":{"name":"mock","version":"1"}}}}"""
                            )
                        } else {
                            respondJson(
                                connection,
                                """{"jsonrpc":"2.0","id":$id,"error":{"code":-32601,"message":"method not found"}}"""
                            )
                        }
                    }
                    "initialize" -> {
                        if (modern) {
                            respondJson(
                                connection,
                                """{"jsonrpc":"2.0","id":$id,"error":{"code":-32601,"message":"initialize is not used in this protocol"}}"""
                            )
                        } else {
                            respondJson(
                                connection,
                                """{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":"2024-11-05","capabilities":{"tools":{}},"serverInfo":{"name":"mock","version":"1"}}}""",
                                extraHeaders = "Mcp-Session-Id: test-session\r\n"
                            )
                        }
                    }
                    "notifications/initialized" -> respondEmpty(connection)
                    "tools/list" -> respondJson(
                        connection,
                        """{"jsonrpc":"2.0","id":$id,"result":{"tools":[{"name":"echo","description":"Echo text","inputSchema":{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}}]}}"""
                    )
                    "tools/call" -> {
                        val text = json.optJSONObject("params")
                            ?.optJSONObject("arguments")
                            ?.optString("text")
                            .orEmpty()
                        respondSse(
                            connection,
                            """{"jsonrpc":"2.0","id":$id,"result":{"content":[{"type":"text","text":"Echo: $text"}]}}"""
                        )
                    }
                    else -> respondJson(
                        connection,
                        """{"jsonrpc":"2.0","id":$id,"error":{"code":-32601,"message":"unknown method"}}"""
                    )
                }
            }
        }
    }

    private companion object {
        fun readRequest(input: InputStream): Pair<String, ByteArray> {
            val headerBytes = ByteArrayOutputStream()
            var state = 0
            while (true) {
                val byte = input.read()
                if (byte < 0) break
                headerBytes.write(byte)
                state = when {
                    state == 0 && byte == '\r'.code -> 1
                    state == 1 && byte == '\n'.code -> 2
                    state == 2 && byte == '\r'.code -> 3
                    state == 3 && byte == '\n'.code -> 4
                    else -> 0
                }
                if (state == 4) break
            }
            val headers = headerBytes.toString("UTF-8")
            val length = Regex("(?i)Content-Length:\\s*(\\d+)")
                .find(headers)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val body = ByteArray(length)
            var read = 0
            while (read < length) {
                val count = input.read(body, read, length - read)
                if (count < 0) break
                read += count
            }
            return headers to body
        }

        fun respondJson(socket: Socket, body: String, extraHeaders: String = "") {
            val bytes = body.toByteArray(Charsets.UTF_8)
            val head = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/json\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n" +
                extraHeaders +
                "\r\n"
            socket.getOutputStream().apply {
                write(head.toByteArray(Charsets.UTF_8))
                write(bytes)
                flush()
            }
        }

        fun respondSse(socket: Socket, json: String) {
            val bytes = "event: message\ndata: $json\n\n".toByteArray(Charsets.UTF_8)
            val head = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/event-stream\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n"
            socket.getOutputStream().apply {
                write(head.toByteArray(Charsets.UTF_8))
                write(bytes)
                flush()
            }
        }

        fun respondEmpty(socket: Socket) {
            val head = "HTTP/1.1 202 Accepted\r\n" +
                "Content-Length: 0\r\n" +
                "Connection: close\r\n\r\n"
            socket.getOutputStream().apply {
                write(head.toByteArray(Charsets.UTF_8))
                flush()
            }
        }
    }
}
