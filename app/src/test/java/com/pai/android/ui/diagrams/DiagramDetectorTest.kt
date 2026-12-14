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
    fun detectsAllDiagramsAndRemovesOnlyTheirBlocks() {
        val text = """
            Первая:
            ```mermaid
            flowchart TD
              A --> B
            ```
            Между ними.
            ```plantuml
            @startuml
            Alice -> Bob: Hi
            @enduml
            ```
            Конец.
        """.trimIndent()

        val diagrams = DiagramDetector.detectAll(text)
        assertEquals(2, diagrams.size)
        assertEquals(DiagramType.MERMAID, diagrams[0].type)
        assertEquals(DiagramType.PLANTUML, diagrams[1].type)

        var visible = text
        diagrams.asReversed().forEach { visible = visible.removeRange(it.startIndex, it.endIndex) }
        visible = visible.trim()

        assertFalse(visible.contains("flowchart TD"))
        assertFalse(visible.contains("@startuml"))
        assertTrue(visible.contains("Между ними."))
        assertTrue(visible.contains("Конец."))
    }

    @Test
    fun detectsKrokiBackedTypes() {
        fun typeOf(fence: String, body: String): DiagramType =
            DiagramDetector.detect("```$fence\n$body\n```")?.type ?: DiagramType.UNKNOWN

        assertEquals(DiagramType.C4, typeOf("c4", "@startuml\n@enduml"))
        assertEquals(DiagramType.STRUCTURIZR, typeOf("structurizr", "workspace {}"))
        assertEquals(DiagramType.EXCALIDRAW, typeOf("excalidraw", "{}"))
        assertEquals(DiagramType.BPMN, typeOf("bpmn", "<definitions/>"))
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
