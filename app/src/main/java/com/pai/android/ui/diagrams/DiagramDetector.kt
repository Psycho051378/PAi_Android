package com.pai.android.ui.diagrams

/**
 * Найденная в сообщении диаграмма.
 */
data class DetectedDiagram(
    val code: String,
    val type: DiagramType
)

/**
 * Утилита для обнаружения диаграмм в тексте сообщения.
 *
 * Диаграммой считается только блок в тройных бэктиках с явным языком
 * (mermaid/plantuml/dot) или с явным DSL-маркером. Произвольный текст и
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
     * Находит первый блок диаграммы в тексте.
     */
    fun detect(text: String): DetectedDiagram? {
        var inCodeBlock = false
        var language = ""
        val codeBuilder = StringBuilder()

        for (line in text.lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("```")) {
                if (!inCodeBlock) {
                    inCodeBlock = true
                    language = trimmed.removePrefix("```")
                        .trim()
                        .substringBefore(' ')
                        .lowercase()
                    codeBuilder.clear()
                } else {
                    inCodeBlock = false
                    val code = codeBuilder.toString().trim()
                    val type = typeFor(code, language)
                    if (type != DiagramType.UNKNOWN) {
                        return DetectedDiagram(code, type)
                    }
                }
                continue
            }
            if (inCodeBlock) {
                codeBuilder.appendLine(line)
            }
        }
        return null
    }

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
            else -> DiagramType.fromCode(code)
        }
    }
}
