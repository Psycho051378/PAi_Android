package com.pai.android.agent.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class AgentVariableResolverTest {

    @Test
    fun `resolves simple and field references`() {
        val resolved = AgentVariableResolver.resolve(
            mapOf(
                "query" to "result: {search}",
                "path" to "{files.path}"
            ),
            mapOf(
                "search" to "found data",
                "files.path" to "out.txt"
            )
        )
        assertEquals("result: found data", resolved["query"])
        assertEquals("out.txt", resolved["path"])
    }

    @Test
    fun `keeps nested document structure and resolves strings inside`() {
        val resolved = AgentVariableResolver.resolve(
            mapOf(
                "document" to mapOf(
                    "operation" to "create",
                    "format" to "xlsx",
                    "content" to mapOf(
                        "sheets" to listOf(
                            mapOf(
                                "columns" to listOf("A", "B"),
                                "row_count" to 2,
                                "rows" to listOf(
                                    listOf(1, "one"),
                                    listOf(2, "{second}")
                                )
                            )
                        )
                    )
                )
            ),
            mapOf("second" to "two")
        )

        val document = resolved["document"] as Map<*, *>
        assertEquals("xlsx", document["format"])
        val sheets = (document["content"] as Map<*, *>)["sheets"] as List<*>
        val sheet = sheets.first() as Map<*, *>
        assertEquals(2, sheet["row_count"])
        val rows = sheet["rows"] as List<*>
        assertEquals("two", (rows[1] as List<*>)[1])
    }

    @Test
    fun `leaves unknown tokens intact`() {
        val resolved = AgentVariableResolver.resolve(
            mapOf("query" to "keep {missing}"),
            emptyMap()
        )
        assertEquals("keep {missing}", resolved["query"])
    }
}
