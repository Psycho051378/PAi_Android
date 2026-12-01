package com.pai.android.agent.runtime

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * JVM-тест не ловит различия Java regex и Android ICU. Этот тест гоняет
 * статическую инициализацию AgentVariableResolver именно на Android.
 */
@RunWith(AndroidJUnit4::class)
class AgentVariableResolverAndroidTest {

    @Test
    fun resolvesVariablesOnAndroidIcu() {
        val resolved = AgentVariableResolver.resolve(
            mapOf(
                "query" to "search {term}",
                "path" to "{files.path}"
            ),
            mapOf(
                "term" to "weather",
                "files.path" to "out.txt"
            )
        )
        assertEquals("search weather", resolved["query"])
        assertEquals("out.txt", resolved["path"])
    }
}
