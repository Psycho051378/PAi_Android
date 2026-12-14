package com.pai.android.agent.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpArgumentCoercerTest {

    private val schema = """
        {
          "type": "object",
          "properties": {
            "operations": {
              "type": "array",
              "items": {
                "type": "object",
                "properties": {
                  "cmd": {"type": "string"},
                  "args": {"type": "array", "items": {"type": "string"}}
                },
                "required": ["cmd", "args"]
              }
            },
            "limit": {"type": "integer"},
            "exact": {"type": "boolean"}
          }
        }
    """.trimIndent()

    @Test
    fun parsesOperationsJsonStringIntoArray() {
        val args = mapOf(
            "operations" to """[{"cmd":"search","args":["hf://models"]}]""",
            "limit" to "5",
            "exact" to "true"
        )

        val result = McpArgumentCoercer.coerce(schema, args)

        val operations = result["operations"] as List<*>
        assertEquals(1, operations.size)
        val operation = operations.first() as Map<*, *>
        assertEquals("search", operation["cmd"])
        assertEquals(listOf("hf://models"), operation["args"])
        assertEquals(5, result["limit"])
        assertEquals(true, result["exact"])
    }

    @Test
    fun wrapsSingleOperationObjectIntoArray() {
        val args = mapOf(
            "operations" to mapOf(
                "cmd" to "ls",
                "args" to listOf("hf://models")
            )
        )

        val result = McpArgumentCoercer.coerce(schema, args)

        val operations = result["operations"] as List<*>
        assertEquals(1, operations.size)
        assertEquals("ls", (operations.first() as Map<*, *>)["cmd"])
    }

    @Test
    fun parsesArrayOfJsonObjectStrings() {
        val args = mapOf(
            "operations" to listOf(
                """{"cmd":"find","args":["hf://models"]}""",
                """{"cmd":"cat","args":["hf://models/x"]}"""
            )
        )

        val result = McpArgumentCoercer.coerce(schema, args)

        val operations = result["operations"] as List<*>
        assertEquals(2, operations.size)
        val first = operations.first() as Map<*, *>
        assertEquals("find", first["cmd"])
        assertTrue(first["args"] is List<*>)
    }

    @Test
    fun leavesUnknownArgumentsUntouched() {
        val args = mapOf("unknown" to "value")

        val result = McpArgumentCoercer.coerce(schema, args)

        assertEquals("value", result["unknown"])
    }
}
