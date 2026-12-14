package com.pai.android.agent.mcp

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.skills.home.security.SecretCipher
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class McpOAuthInstrumentedTest {

    @Test
    fun discoversRegistersAndExchangesCode() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("mcp_servers", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("mcp_oauth_pending", Context.MODE_PRIVATE).edit().clear().commit()
        val server = MockOAuthServer()
        try {
            val store = McpConfigStore(context, SecretCipher())
            val config = store.save(
                name = "OAuth mock",
                url = "http://127.0.0.1:${server.port}/mcp",
                authHeader = "Authorization",
                authValue = null,
                enabled = true,
                oauthEnabled = true,
                oauthScopes = "read-mcp"
            )
            val manager = McpOAuthManager(context, store, McpOAuthDiscovery())

            val start = manager.begin(config.id)
            assertTrue(start.authorizationUrl.contains("code_challenge="))
            assertTrue(start.authorizationUrl.contains("code_challenge_method=S256"))
            assertTrue(start.authorizationUrl.contains("client_id="))

            val result = manager.complete(
                Uri.parse("pai://mcp-oauth?code=test-code&state=${start.state}")
            )

            assertTrue(result.success)
            val saved = store.server(config.id)
            assertNotNull(saved)
            assertEquals("access-123", store.oauthAccessToken(saved!!))
            assertEquals("refresh-456", store.oauthRefreshToken(saved))
            assertTrue(saved.oauthExpiresAt > System.currentTimeMillis())
        } finally {
            server.close()
        }
    }

    /** Минимальный OAuth/OIDC сервер для одного клиента. */
    private class MockOAuthServer {
        private val socket = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
        val port: Int = socket.localPort
        private val base = "http://127.0.0.1:$port"
        private val worker = thread(isDaemon = true, name = "mock-oauth") {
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
                val path = headers.lineSequence().firstOrNull()
                    ?.split(' ')?.getOrNull(1).orEmpty()
                val json = runCatching {
                    if (body.isEmpty()) JSONObject() else JSONObject(body.toString(Charsets.UTF_8))
                }.getOrDefault(JSONObject())
                when {
                    path.startsWith("/.well-known/oauth-protected-resource") -> respond(
                        connection,
                        """{"resource":"$base/mcp","authorization_servers":["$base"],"scopes_supported":["read-mcp"]}"""
                    )
                    path.startsWith("/.well-known/oauth-authorization-server") -> respond(
                        connection,
                        """{"issuer":"$base","authorization_endpoint":"$base/authorize","token_endpoint":"$base/token","registration_endpoint":"$base/register","code_challenge_methods_supported":["S256"]}"""
                    )
                    path == "/register" -> respond(
                        connection,
                        """{"client_id":"client-1","client_secret":"secret-1","token_endpoint_auth_method":"client_secret_post"}""",
                        status = "201 Created"
                    )
                    path == "/token" -> respond(
                        connection,
                        """{"access_token":"access-123","refresh_token":"refresh-456","token_type":"Bearer","expires_in":3600,"scope":"read-mcp"}"""
                    )
                    else -> respond(
                        connection,
                        """{"error":"not_found","path":"$path"}""",
                        status = "404 Not Found"
                    )
                }
            }
        }

        private fun respond(socket: Socket, body: String, status: String = "200 OK") {
            val bytes = body.toByteArray(Charsets.UTF_8)
            val head = "HTTP/1.1 $status\r\n" +
                "Content-Type: application/json\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n"
            socket.getOutputStream().apply {
                write(head.toByteArray(Charsets.UTF_8))
                write(bytes)
                flush()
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
    }
}
