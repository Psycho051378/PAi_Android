package com.pai.android.ui.diagrams

/**
 * Найденная в сообщении диаграмма.
 *
 * startIndex/endIndex указывают на весь блок вместе с открывающими и
 * закрывающими ```, чтобы UI мог убрать его из текста и показать карточку.
 */
data class DetectedDiagram(
    val code: String,
    val type: DiagramType,
    val startIndex: Int,
    val endIndex: Int
)

/**
 * Утилита для обнаружения диаграмм в тексте сообщения.
 *
 * Диаграммой считается только блок в тройных бэктиках с явным языком
 * (mermaid/plantuml/dot/d2) или с явным DSL-маркером. Произвольный текст и
 * блоки кода на Kotlin/Java диаграммами не считаются.
 */
object DiagramDetector {

    /**
     * Проверяет, содержит ли текст диаграмму.
     */
    fun containsDiagram(text: String): Boolean {
        return detect(text) != null
    }

    /**
     * Находит все блоки диаграмм в тексте.
     */
    fun detectAll(text: String): List<DetectedDiagram> {
        var inCodeBlock = false
        var language = ""
        var blockStart = 0
        var offset = 0
        val result = mutableListOf<DetectedDiagram>()
        val codeBuilder = StringBuilder()

        for (line in text.split('\n')) {
            val lineStart = offset
            val lineEnd = offset + line.length
            val trimmed = line.trim()
            if (trimmed.startsWith("```")) {
                if (!inCodeBlock) {
                    inCodeBlock = true
                    language = trimmed.removePrefix("```")
                        .trim()
                        .substringBefore(' ')
                        .lowercase()
                    blockStart = lineStart
                    codeBuilder.clear()
                } else {
                    inCodeBlock = false
                    val code = codeBuilder.toString().trim()
                    val type = typeFor(code, language)
                    if (type != DiagramType.UNKNOWN) {
                        result += DetectedDiagram(
                            code = code,
                            type = type,
                            startIndex = blockStart,
                            endIndex = lineEnd
                        )
                    }
                }
            } else if (inCodeBlock) {
                codeBuilder.appendLine(line)
            }
            offset = lineEnd + 1
        }
        return result
    }

    /**
     * Находит первый блок диаграммы в тексте.
     */
    fun detect(text: String): DetectedDiagram? = detectAll(text).firstOrNull()

    /**
     * Извлекает код диаграммы из текста.
     */
    fun extractDiagramCode(text: String): String? = detect(text)?.code

    /**
     * Определяет тип диаграммы в тексте.
     */
    fun detectDiagramType(text: String): DiagramType =
        detect(text)?.type ?: DiagramType.UNKNOWN

    /**
     * Извлекает заголовок/описание диаграммы (первая строка комментария).
     */
    fun extractDiagramDescription(code: String): String {
        val lines = code.lines()
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("%%") || trimmed.startsWith("//") || trimmed.startsWith("#")) {
                val description = trimmed.substring(2).trim()
                if (description.isNotEmpty()) {
                    return description
                }
            }
            if (trimmed.startsWith("title") && trimmed.contains(":")) {
                return trimmed.substringAfter(":").trim()
            }
        }
        return "Диаграмма"
    }

    private fun typeFor(code: String, language: String): DiagramType {
        if (code.isBlank()) return DiagramType.UNKNOWN
        return when (language) {
            "mermaid" -> DiagramType.MERMAID
            "plantuml", "puml", "uml" -> DiagramType.PLANTUML
            "dot", "graphviz" -> DiagramType.GRAPHVIZ
            "d2" -> DiagramType.D2
            "c4", "c4plantuml" -> DiagramType.C4
            "structurizr" -> DiagramType.STRUCTURIZR
            "excalidraw" -> DiagramType.EXCALIDRAW
            "bpmn" -> DiagramType.BPMN
            else -> DiagramType.fromCode(code)
        }
    }
}
