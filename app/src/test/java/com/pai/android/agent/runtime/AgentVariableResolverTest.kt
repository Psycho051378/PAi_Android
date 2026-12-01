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
    fun `leaves unknown tokens intact`() {
        val resolved = AgentVariableResolver.resolve(
            mapOf("query" to "keep {missing}"),
            emptyMap()
        )
        assertEquals("keep {missing}", resolved["query"])
    }
}
