package com.pai.android.ui.diagrams

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagramDetectorTest {

    @Test
    fun detectsD2ByFenceLanguage() {
        val text = """
            ```d2
            user -> agent: question
            agent -> mcp: tool call
            ```
        """.trimIndent()

        assertEquals(DiagramType.D2, DiagramDetector.detect(text)?.type)
    }

    @Test
    fun returnsOffsetsThatRemoveOnlyTheDiagramBlock() {
        val text = """
            Вот схема:
            ```mermaid
            graph TD
              A --> B
            ```
            После диаграммы.
        """.trimIndent()

        val diagram = DiagramDetector.detect(text)
        assertNotNull(diagram)
        val visible = text.removeRange(diagram!!.startIndex, diagram.endIndex).trim()

        assertEquals(
            "Вот схема:\n\nПосле диаграммы.",
            visible
        )
        assertFalse(visible.contains("graph TD"))
    }

    @Test
    fun detectsMermaidByFenceLanguage() {
        val text = """
            Схема проекта:
            ```mermaid
            graph TD
              A --> B
            ```
        """.trimIndent()

        val diagram = DiagramDetector.detect(text)

        assertNotNull(diagram)
        assertEquals(DiagramType.MERMAID, diagram!!.type)
        assertTrue(diagram.code.contains("graph TD"))
    }

    @Test
    fun detectsPlantUmlByFenceLanguageWithoutStartTag() {
        val text = """
            ```plantuml
            Alice -> Bob: Hello
            ```
        """.trimIndent()

        val diagram = DiagramDetector.detect(text)

        assertNotNull(diagram)
        assertEquals(DiagramType.PLANTUML, diagram!!.type)
    }

    @Test
    fun detectsPlantUmlByStartTag() {
        val text = """
            ```text
            @startuml
            Alice -> Bob: Hello
            @enduml
            ```
        """.trimIndent()

        assertEquals(DiagramType.PLANTUML, DiagramDetector.detect(text)?.type)
    }

    @Test
    fun ignoresKotlinClassBlocks() {
        val text = """
            Вот как устроен проект:
            ```kotlin
            class MainActivity : AppCompatActivity() {
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                }
            }
            ```
        """.trimIndent()

        assertNull(DiagramDetector.detect(text))
        assertFalse(DiagramDetector.containsDiagram(text))
    }

    @Test
    fun ignoresUnlabeledKotlinSnippet() {
        val text = """
            ```
            class AgentPlanner {
                fun plan() = steps
            }
            ```
        """.trimIndent()

        assertNull(DiagramDetector.detect(text))
    }

    @Test
    fun ignoresPlainTextMentions() {
        val text = "Класс MainActivity { } и слово graph в тексте — это не диаграмма."

        assertNull(DiagramDetector.detect(text))
    }

    @Test
    fun ignoresUnknownFenceLanguage() {
        val text = """
            ```json
            {"graph": "TD", "class": "Agent"}
            ```
        """.trimIndent()

        assertNull(DiagramDetector.detect(text))
    }
}
