package com.pai.android.agent.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagramSourceTest {

    @Test
    fun stripsMarkdownFenceAndLanguage() {
        val raw = "```mermaid\nflowchart TD\n  A --> B\n```"

        assertEquals("flowchart TD\n  A --> B", DiagramSource.normalize(raw))
    }

    @Test
    fun validatesMermaidAndPlantUml() {
        assertNull(
            DiagramSource.validate(
                DiagramKind.MERMAID,
                "flowchart TD\n  A[User] --> B[Agent]"
            )
        )
        assertNull(
            DiagramSource.validate(
                DiagramKind.PLANTUML,
                "@startuml\nAlice -> Bob: Hello\n@enduml"
            )
        )
        assertNull(
            DiagramSource.validate(
                DiagramKind.GRAPHVIZ,
                "digraph G { A -> B; }"
            )
        )
        assertNull(DiagramSource.validate(DiagramKind.D2, "user -> agent: question"))
    }

    @Test
    fun validatesKrokiBackedSources() {
        assertNull(DiagramSource.validate(DiagramKind.C4, "@startuml\n@enduml"))
        assertNull(DiagramSource.validate(DiagramKind.STRUCTURIZR, "workspace { model {} }"))
        assertNull(DiagramSource.validate(DiagramKind.EXCALIDRAW, "{\"elements\":[]}"))
        assertNull(DiagramSource.validate(DiagramKind.BPMN, "<definitions/>"))
    }

    @Test
    fun detectsKindFromSource() {
        assertEquals(DiagramKind.MERMAID, DiagramSource.detectKind("flowchart TD\nA --> B"))
        assertEquals(DiagramKind.MERMAID, DiagramSource.detectKind("graph TD\nA --> B"))
        assertEquals(DiagramKind.PLANTUML, DiagramSource.detectKind("@startuml\nA -> B\n@enduml"))
        assertEquals(DiagramKind.GRAPHVIZ, DiagramSource.detectKind("digraph G { A -> B; }"))
        assertNull(DiagramSource.detectKind("class Agent { }"))
    }

    @Test
    fun rejectsKotlinCodeAsMermaid() {
        val error = DiagramSource.validate(
            DiagramKind.MERMAID,
            "class AgentPlanner {\n  fun plan() = steps\n}"
        )

        assertTrue(error != null && error.contains("flowchart"))
    }

    @Test
    fun rejectsUnclosedPlantUml() {
        val error = DiagramSource.validate(
            DiagramKind.PLANTUML,
            "@startuml\nAlice -> Bob: Hello"
        )

        assertTrue(error != null && error.contains("@enduml"))
    }
}
