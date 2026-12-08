package com.pai.android.ui.diagrams

/**
 * Маркеры локальных изображений из MCP: [[mcp-image:/abs/path.png]]
 */
object LocalImageParser {

    private val marker = Regex("""\[\[mcp-image:(.+?)]]""")

    /**
     * Возвращает текст без маркеров и список путей.
     */
    fun extract(text: String): Pair<String, List<String>> {
        val paths = marker.findAll(text)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()
        if (paths.isEmpty()) return text to emptyList()
        val clean = marker.replace(text, "").trim()
        return clean to paths
    }
}
