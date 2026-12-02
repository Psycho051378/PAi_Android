package com.pai.android.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProactiveRelevanceAdvisorTest {

    @Test
    fun parsesSuppressedKeys() {
        assertEquals(
            setOf("calendar:1", "geo:2"),
            ProactiveRelevanceAdvisor.parseSuppressed(
                """{"suppress":["calendar:1","geo:2"]}"""
            )
        )
        assertEquals(
            emptySet<String>(),
            ProactiveRelevanceAdvisor.parseSuppressed("""{"suppress":[]}""")
        )
    }

    @Test
    fun rejectsMalformedOutput() {
        assertNull(ProactiveRelevanceAdvisor.parseSuppressed("no json"))
        assertNull(ProactiveRelevanceAdvisor.parseSuppressed("""{"suppress":"bad"}"""))
    }
}
