package com.pai.android.agent.project

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectCheckerTest {

    @Test
    fun validJsonPasses() {
        val result = ProjectChecker.check("data.json", """{"name":"Pai","ok":true}""")
        assertTrue(result.ok)
    }

    @Test
    fun invalidJsonFails() {
        val result = ProjectChecker.check("data.json", """{] this is not valid json""")
        assertFalse(result.ok)
    }

    @Test
    fun htmlNeedsRootAndClosingTag() {
        assertTrue(ProjectChecker.check("index.html", "<html><body>hi</body></html>").ok)
        assertFalse(ProjectChecker.check("index.html", "<div>hi</div>").ok)
    }

    @Test
    fun unbalancedJsFails() {
        val result = ProjectChecker.check("app.js", "function x() { console.log(1);")
        assertFalse(result.ok)
    }

    @Test
    fun placeholdersAreRejected() {
        val result = ProjectChecker.check("app.js", "function x() { /* TODO */ return 1; }")
        assertFalse(result.ok)
    }

    @Test
    fun fakeProviderFallbackIsRejected() {
        val result = ProjectChecker.check(
            "style.css",
            "Это временный ответ (реальный AI недоступен: timeout...). Реализация AI API в процессе."
        )
        assertFalse(result.ok)
    }
}
