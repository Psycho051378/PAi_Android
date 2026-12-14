package com.pai.android.agent.mcp

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.ui.screens.SkillStoreEntryPoint
import dagger.hilt.android.EntryPointAccessors
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class McpServerInstrumentedTest {

    private var controller: McpServerController? = null

    @After
    fun tearDown() {
        controller?.stop()
    }

    @Test
    fun listsToolsAndServesReadOnlyCalls() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val server = EntryPointAccessors.fromApplication(
            context,
            SkillStoreEntryPoint::class.java
        ).mcpServerController
        controller = server
        val started = server.start(0, exposeLan = false)
        assertTrue(started.isSuccess)
        val status = started.getOrThrow()
        assertTrue(status.port > 0)
        val token = server.currentToken()

        val unauthorized = http(server, token = "", path = "/mcp", body = initializeJson())
        assertEquals(401, unauthorized.first)

        val initialize = http(server, token, "/mcp", initializeJson())
        assertEquals(200, initialize.first)
        val initialized = JSONObject(initialize.second)
        assertEquals("pai-android", initialized.getJSONObject("result")
            .getJSONObject("serverInfo").getString("name"))

        val list = http(server, token, "/mcp", rpc(2, "tools/list", JSONObject()))
        assertEquals(200, list.first)
        val tools = JSONObject(list.second).getJSONObject("result").getJSONArray("tools")
        val names = (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }
        assertTrue(names.contains("pai_context"))
        assertTrue(names.contains("pai_skills"))
        assertTrue(names.contains("pai_call_skill"))

        val call = http(
            server,
            token,
            "/mcp",
            rpc(
                3,
                "tools/call",
                JSONObject().apply {
                    put("name", "pai_skills")
                    put("arguments", JSONObject())
                }
            )
        )
        assertEquals(200, call.first)
        val callJson = JSONObject(call.second)
        val callResult = callJson.getJSONObject("result")
        assertEquals(false, callResult.getBoolean("isError"))
        val content = callResult.getJSONArray("content")
        assertTrue(content.length() > 0)

        val denied = http(
            server,
            token,
            "/mcp",
            rpc(
                4,
                "tools/call",
                JSONObject().apply {
                    put("name", "pai_call_skill")
                    put(
                        "arguments",
                        JSONObject().apply {
                            put("skill", "mcp_server")
                            put("params", JSONObject().put("command", "stop"))
                        }
                    )
                }
            )
        )
        assertEquals(200, denied.first)
        assertTrue(
            JSONObject(denied.second).getJSONObject("result").getBoolean("isError")
        )
    }

    private fun initializeJson(): String = rpc(
        1,
        "initialize",
        JSONObject().apply {
            put("protocolVersion", "2024-11-05")
            put("capabilities", JSONObject())
            put("clientInfo", JSONObject().put("name", "test").put("version", "1"))
        }
    )

    private fun rpc(id: Int, method: String, params: JSONObject): String =
        JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }.toString()

    private fun http(
        server: McpServerController,
        token: String,
        path: String,
        body: String
    ): Pair<Int, String> {
        val connection = URL("http://127.0.0.1:${server.status().port}$path")
            .openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.setRequestProperty("Content-Type", "application/json")
            if (token.isNotBlank()) {
                connection.setRequestProperty("Authorization", "Bearer $token")
            }
            val bytes = body.toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val status = connection.responseCode
            val stream: InputStream = if (status in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream ?: connection.inputStream
            }
            status to stream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
