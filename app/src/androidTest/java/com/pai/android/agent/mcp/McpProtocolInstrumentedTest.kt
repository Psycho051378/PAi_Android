package com.pai.android.agent.mcp

import androidx.test.ext.junit.runners.AndroidJUnit4
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class McpProtocolInstrumentedTest {

    @Test
    fun parsesSseResponseWithMatchingId() {
        val stream = Buffer().writeUtf8(
            "event: message\n" +
                "data: {\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"tools\":[]}}\n\n"
        )

        val json = McpProtocol.parseSse(stream, 7L)

        assertEquals(7L, json.getLong("id"))
        assertTrue(json.has("result"))
    }

    @Test
    fun parsesMultilineSseData() {
        val stream = Buffer().writeUtf8(
            "data: {\"jsonrpc\":\"2.0\",\n" +
                "data: \"id\":3,\"result\":{\"ok\":true}}\n\n"
        )

        val json = McpProtocol.parseSse(stream, 3L)

        assertEquals(3L, json.getLong("id"))
        assertTrue(json.getJSONObject("result").getBoolean("ok"))
    }

    @Test
    fun skipsNotificationsUntilMatchingResponse() {
        val stream = Buffer().writeUtf8(
            "data: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/tools/list_changed\"}\n\n" +
                "data: {\"jsonrpc\":\"2.0\",\"id\":9,\"result\":{\"ok\":true}}\n\n"
        )

        val json = McpProtocol.parseSse(stream, 9L)

        assertEquals(9L, json.getLong("id"))
    }

    @Test
    fun throwsWhenSseHasNoResponse() {
        val stream = Buffer().writeUtf8(
            "data: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/message\"}\n\n"
        )

        assertThrows(McpException::class.java) {
            McpProtocol.parseSse(stream, 1L)
        }
    }

    @Test
    fun extractsImageBlocksFromContent() {
        val result = JSONObject().put(
            "content",
            JSONArray()
                .put(JSONObject().put("type", "text").put("text", "ok"))
                .put(
                    JSONObject().put("type", "image")
                        .put("mimeType", "image/png")
                        .put("data", "aGVsbG8=")
                )
        )

        val images = McpProtocol.extractImages(result)

        assertEquals(1, images.size)
        assertEquals("image/png", images.first().mimeType)
        assertEquals("aGVsbG8=", images.first().data)
    }

    @Test
    fun formatsTextImageAndResourceContent() {
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", "Готово"))
            .put(JSONObject().put("type", "image").put("mimeType", "image/png"))
            .put(
                JSONObject().put("type", "resource").put(
                    "resource",
                    JSONObject().put("uri", "file:///a.txt").put("text", "Содержимое")
                )
            )
        val result = JSONObject().put("content", content)

        val text = McpProtocol.formatCallResult(result)

        assertTrue(text.contains("untrusted data"))
        assertTrue(text.contains("Готово"))
        assertTrue(text.contains("image/png"))
        assertTrue(text.contains("Содержимое"))
    }

    @Test
    fun capsHugeToolResults() {
        val huge = "x".repeat(20_000)
        val result = JSONObject().put(
            "content",
            JSONArray().put(JSONObject().put("type", "text").put("text", huge))
        )

        val text = McpProtocol.formatCallResult(result)

        assertTrue(text.length < 6_500)
        assertTrue(text.contains("[MCP result truncated]"))
    }

    @Test
    fun formatsStructuredContentFallback() {
        val result = JSONObject().put(
            "structuredContent",
            JSONObject().put("temperature", 21.5)
        )

        assertTrue(McpProtocol.formatCallResult(result).contains("21.5"))
    }

    @Test
    fun encodesOnlyUnsafeHeaderValues() {
        assertEquals("echo", McpProtocol.encodeHeaderValue("echo"))
        assertEquals(
            "=?base64?0L/RgNC40LLQtdGC?=",
            McpProtocol.encodeHeaderValue("привет")
        )
        assertEquals(
            "=?base64?PT9iYXNlNjQ/YWJjPz0=?=",
            McpProtocol.encodeHeaderValue("=?base64?abc?=")
        )
    }

    @Test
    fun sanitizesToolNamesAndHandlesCollisions() {
        val used = mutableSetOf<String>()
        val first = McpProtocol.sanitizeToolName("My Server", "search/web", used)
        val second = McpProtocol.sanitizeToolName("My Server", "search/web", used)

        assertEquals("mcp_my_server_search_web", first)
        assertEquals("mcp_my_server_search_web_2", second)
        assertTrue(Regex("[A-Za-z0-9_-]{1,64}").matches(first))
        assertTrue(first.length <= 64)
    }

    @Test
    fun longNamesAreTruncatedToProviderLimit() {
        val name = McpProtocol.sanitizeToolName(
            "server-" + "x".repeat(100),
            "tool-" + "y".repeat(100),
            mutableSetOf()
        )

        assertTrue(name.length <= 64)
        assertTrue(Regex("[A-Za-z0-9_-]{1,64}").matches(name))
    }
}
