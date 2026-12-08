package com.pai.android.agent.skills

/**
 * Поддерживаемые агентом языки диаграмм.
 */
enum class DiagramKind(
    val fence: String,
    val extension: String,
    val aliases: List<String>
) {
    MERMAID("mermaid", "mmd", listOf("mermaid", "mmd")),
    PLANTUML("plantuml", "puml", listOf("plantuml", "puml", "uml")),
    GRAPHVIZ("dot", "dot", listOf("graphviz", "dot")),
    D2("d2", "d2", listOf("d2")),
    C4("c4plantuml", "puml", listOf("c4", "c4plantuml")),
    STRUCTURIZR("structurizr", "dsl", listOf("structurizr")),
    EXCALIDRAW("excalidraw", "excalidraw", listOf("excalidraw")),
    BPMN("bpmn", "bpmn", listOf("bpmn"));

    companion object {
        fun from(value: String?): DiagramKind? {
            val normalized = value?.trim()?.lowercase() ?: return null
            return values().firstOrNull { kind -> normalized in kind.aliases }
        }
    }
}

/**
 * Нормализация и дешёвая проверка исходника диаграммы до рендеринга.
 * Не заменяет рендерер, но отсекает ответы вида «вот диаграмма» без кода.
 */
object DiagramSource {

    private const val MAX_SOURCE_CHARS = 30_000

    /**
     * Пытается определить язык по самому исходнику. Нужен для render/validate,
     * когда type не передан.
     */
    fun detectKind(raw: String): DiagramKind? {
        val source = normalize(raw)
        val first = source.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("%%") }
            ?.lowercase()
            ?: return null
        if (source.contains("\"elements\"") && source.contains("excalidraw", ignoreCase = true)) {
            return DiagramKind.EXCALIDRAW
        }
        if (source.contains("<bpmn", ignoreCase = true) ||
            source.contains("<definitions", ignoreCase = true)
        ) {
            return DiagramKind.BPMN
        }
        return when {
            first.startsWith("@start") -> DiagramKind.PLANTUML
            first.startsWith("graph td") || first.startsWith("graph tb") ||
                first.startsWith("graph bt") || first.startsWith("graph lr") ||
                first.startsWith("graph rl") || first.startsWith("flowchart ") ||
                first.startsWith("sequencediagram") || first.startsWith("classdiagram") ||
                first.startsWith("statediagram") || first.startsWith("erdiagram") ||
                first.startsWith("journey") || first.startsWith("gantt") ||
                first.startsWith("pie") || first.startsWith("gitgraph") ||
                first.startsWith("mindmap") || first.startsWith("timeline") ||
                first.startsWith("quadrantchart") || first.startsWith("xychart") ||
                first.startsWith("c4context") || first.startsWith("c4container") ->
                DiagramKind.MERMAID
            first.startsWith("digraph") || first.startsWith("strict digraph") ||
                first.startsWith("graph") || first.startsWith("strict graph") ->
                DiagramKind.GRAPHVIZ
            else -> null
        }
    }

    fun normalize(raw: String): String {
        var text = raw.trim().removePrefix("﻿").trim()
        if (text.startsWith("```")) {
            text = text.removePrefix("```")
                .trimStart()
                .removePrefix("mermaid")
                .removePrefix("plantuml")
                .removePrefix("puml")
                .removePrefix("dot")
                .removePrefix("graphviz")
                .removePrefix("d2")
                .trim()
            val closing = text.lastIndexOf("```")
            if (closing >= 0) text = text.substring(0, closing).trim()
        }
        return text
    }

    /**
     * Возвращает текст ошибки или null, если исходник выглядит корректно.
     */
    fun validate(kind: DiagramKind, code: String): String? {
        val source = normalize(code)
        if (source.isBlank()) return "Пустой исходник диаграммы"
        if (source.length > MAX_SOURCE_CHARS) {
            return "Диаграмма слишком большая: ${source.length} символов (максимум $MAX_SOURCE_CHARS)"
        }
        return when (kind) {
            DiagramKind.MERMAID -> validateMermaid(source)
            DiagramKind.PLANTUML, DiagramKind.C4 -> validatePlantUml(source)
            DiagramKind.GRAPHVIZ -> validateGraphviz(source)
            DiagramKind.D2 -> null
            DiagramKind.STRUCTURIZR -> if (source.contains("workspace", ignoreCase = true)) {
                null
            } else {
                "Structurizr DSL должен содержать блок workspace { ... }"
            }
            DiagramKind.EXCALIDRAW -> if (source.contains("\"elements\"")) {
                null
            } else {
                "Excalidraw должен быть JSON-объектом с полем elements"
            }
            DiagramKind.BPMN -> if (source.contains("<bpmn", ignoreCase = true) ||
                source.contains("<definitions", ignoreCase = true)
            ) {
                null
            } else {
                "BPMN должен содержать XML-элемент <bpmn> или <definitions>"
            }
        }
    }

    private fun validateMermaid(source: String): String? {
        val first = source.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("%%") }
            ?.lowercase()
            ?: return "В диаграмме Mermaid нет кода"
        val allowed = listOf(
            "graph ", "flowchart ", "sequencediagram", "classdiagram",
            "statediagram", "erdiagram", "journey", "gantt", "pie",
            "gitgraph", "mindmap", "timeline", "quadrantchart", "xychart",
            "c4context", "c4container", "architecture-beta", "block-beta",
            "packet-beta"
        )
        if (allowed.none { first.startsWith(it) }) {
            return "Mermaid должен начинаться с flowchart/graph/sequenceDiagram/classDiagram и т.п., а не с «${first.take(40)}»"
        }
        return null
    }

    private fun validatePlantUml(source: String): String? {
        val lower = source.lowercase()
        if (!lower.contains("@start")) {
            return "PlantUML должен начинаться с @startuml (или @startmindmap/@startgantt)"
        }
        if (!lower.contains("@end")) {
            return "В PlantUML не хватает завершающего @enduml"
        }
        return null
    }

    private fun validateGraphviz(source: String): String? {
        val first = source.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("//") && !it.startsWith("#") }
            ?.lowercase()
            ?: return "В Graphviz нет кода"
        if (!first.startsWith("digraph") && !first.startsWith("graph") &&
            !first.startsWith("strict digraph") && !first.startsWith("strict graph")
        ) {
            return "Graphviz должен начинаться с digraph или graph"
        }
        return null
    }
}
