package com.pai.android.ui.diagrams

/**
 * Типы диаграмм, поддерживаемые приложением.
 */
enum class DiagramType {
    /** Mermaid диаграммы (https://mermaid.js.org/) */
    MERMAID,

    /** Graphviz диаграммы (DOT формат) */
    GRAPHVIZ,

    /** PlantUML диаграммы (UML, последовательности и др.) */
    PLANTUML,

    /** D2 диаграммы (https://d2lang.com/) */
    D2,

    /** C4 через PlantUML (Kroki c4plantuml) */
    C4,

    /** Structurizr DSL */
    STRUCTURIZR,

    /** Excalidraw JSON */
    EXCALIDRAW,

    /** BPMN XML */
    BPMN,

    /** Неизвестный тип диаграммы */
    UNKNOWN;

    companion object {
        /**
         * Определяет тип диаграммы по её коду.
         *
         * Проверяются только явные маркеры DSL в начале блока. Раньше здесь
         * было правило «есть class и { -> PlantUML», из-за которого обычный
         * Kotlin/Java-код в ответе агента принимался за диаграмму.
         */
        fun fromCode(code: String): DiagramType {
            val firstLine = code.lineSequence()
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                .orEmpty()
            if (firstLine.isEmpty()) return UNKNOWN
            return when {
                firstLine.startsWith("@startuml") ||
                    firstLine.startsWith("@startmindmap") ||
                    firstLine.startsWith("@startsalt") ||
                    firstLine.startsWith("@startgantt") ||
                    firstLine.startsWith("@startjson") ||
                    firstLine.startsWith("@startyaml") ||
                    firstLine.startsWith("@startwbs") -> PLANTUML

                firstLine.startsWith("digraph") ||
                    firstLine.startsWith("strict digraph") -> GRAPHVIZ

                firstLine.startsWith("flowchart ") ||
                    firstLine.startsWith("graph ") ||
                    firstLine.startsWith("sequenceDiagram") ||
                    firstLine.startsWith("classDiagram") ||
                    firstLine.startsWith("stateDiagram") ||
                    firstLine.startsWith("erDiagram") ||
                    firstLine.startsWith("journey") ||
                    firstLine.startsWith("gantt") ||
                    firstLine.startsWith("pie") ||
                    firstLine.startsWith("gitGraph") ||
                    firstLine.startsWith("mindmap") ||
                    firstLine.startsWith("timeline") ||
                    firstLine.startsWith("quadrantChart") ||
                    firstLine.startsWith("xychart") -> MERMAID

                else -> UNKNOWN
            }
        }
    }
}
