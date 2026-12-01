package com.pai.android.agent.project

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectPlanParserTest {

    @Test
    fun parsesAndOrdersProjectFiles() {
        val spec = ProjectPlanParser.parse(
            jsonText = """
                {"name":"Тетрис","goal":"Tetris game","stack":"html/css/js","files":[
                  {"path":"app.js","role":"logic","language":"javascript","depends_on":[]},
                  {"path":"index.html","role":"entry","depends_on":["style.css","app.js"]},
                  {"path":"style.css","role":"styles","depends_on":[]}
                ],"acceptance":["game runs"],"checks":["html_structure"]}
            """.trimIndent(),
            fallbackGoal = "fallback"
        )
        assertNotNull(spec)
        assertEquals("Tetris game", spec!!.goal)
        assertEquals("Тетрис", spec.name)
        assertEquals("Тетрис", spec.displayName())
        val paths = spec.files.map { it.path }
        assertTrue(paths.indexOf("app.js") < paths.indexOf("index.html"))
        assertTrue(paths.indexOf("style.css") < paths.indexOf("index.html"))
        assertEquals("html", spec.files.first { it.path == "index.html" }.language)
    }

    @Test
    fun rejectsTraversalAndDuplicatePaths() {
        assertNull(
            ProjectPlanParser.parse(
                """{"files":[{"path":"../secret.txt"}]}""",
                "goal"
            )
        )
        assertNull(
            ProjectPlanParser.parse(
                """{"files":[{"path":"a.txt"},{"path":"a.txt"}]}""",
                "goal"
            )
        )
    }

    @Test
    fun rejectsUnknownDependencyAndCycle() {
        assertNull(
            ProjectPlanParser.parse(
                """{"files":[{"path":"a.txt","depends_on":["missing.txt"]}]}""",
                "goal"
            )
        )
        assertNull(
            ProjectPlanParser.parse(
                """{"files":[
                  {"path":"a.txt","depends_on":["b.txt"]},
                  {"path":"b.txt","depends_on":["a.txt"]}
                ]}""",
                "goal"
            )
        )
    }

    @Test
    fun supportsNonHtmlStacks() {
        val spec = requireNotNull(
            ProjectPlanParser.parse(
                """{"goal":"Bot","stack":"python","files":[
                  {"path":"main.py","role":"entry","description":"entry point"},
                  {"path":"bot/handlers.py","role":"logic","depends_on":["main.py"]}
                ]}""",
                "fallback"
            )
        )
        assertEquals("python", spec.files.first { it.path == "main.py" }.language)
        assertEquals("python", spec.files.first { it.path == "bot/handlers.py" }.language)
    }
}
