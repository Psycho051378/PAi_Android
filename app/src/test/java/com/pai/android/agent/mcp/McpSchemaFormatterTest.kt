package com.pai.android.agent.mcp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpSchemaFormatterTest {

    private val hfFsLike = """
        {
          "${'$'}schema": "https://json-schema.org/draft/2020-12/schema",
          "type": "object",
          "title": "hf_fs",
          "properties": {
            "operations": {
              "type": "array",
              "minItems": 1,
              "maxItems": 30,
              "items": {
                "type": "object",
                "properties": {
                  "cmd": {"type": "string", "enum": ["ls", "cat", "search"]},
                  "args": {"type": "array", "items": {"type": "string"}}
                },
                "required": ["cmd", "args"],
                "additionalProperties": false
              }
            }
          },
          "required": ["operations"],
          "additionalProperties": false
        }
    """.trimIndent()

    @Test
    fun keepsArrayStructureForPlanner() {
        val compact = McpSchemaFormatter.compact(hfFsLike, 2000)

        assertTrue(compact.contains("\"operations\""))
        assertTrue(compact.contains("\"type\":\"array\""))
        assertTrue(compact.contains("\"items\""))
        assertTrue(compact.contains("\"cmd\""))
        assertTrue(compact.contains("\"enum\""))
        assertTrue(compact.contains("\"maxItems\":30"))
        assertTrue(compact.contains("\"required\""))
        assertFalse(compact.contains("${'$'}schema"))
        assertFalse(compact.contains("\"title\""))
        assertTrue(compact.length <= 2000)
    }

    @Test
    fun respectsSizeLimit() {
        val huge = """{"type":"object","properties":{""" +
            (1..200).joinToString(",") { "\"p$it\":{\"type\":\"string\",\"description\":\"${"x".repeat(200)}\"}" } +
            "}}"

        val compact = McpSchemaFormatter.compact(huge, 800)

        assertTrue(compact.length <= 801)
    }
}
