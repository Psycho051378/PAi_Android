package com.pai.android.agent.skills

/**
 * Чистая нормализация запросов к OfficeSkill: действие, расширение,
 * безопасный относительный путь и количество строк для Excel.
 */
object OfficeRequests {

    val CREATE_ACTIONS = setOf("word_create", "excel_create", "pptx_create")

    fun normalizeAction(raw: String): String? = when (raw.trim().lowercase()) {
        "word_create", "create_word", "word", "docx_create", "create_docx" -> "word_create"
        "excel_create", "create_excel", "excel", "xlsx_create", "create_xlsx",
        "spreadsheet_create" -> "excel_create"
        "pptx_create", "create_pptx", "presentation_create", "powerpoint_create" -> "pptx_create"
        "word_read", "read_word", "docx_read" -> "word_read"
        "excel_read", "read_excel", "xlsx_read" -> "excel_read"
        else -> null
    }

    fun inferAction(query: String): String {
        val lower = query.lowercase()
        val wantsRead = lower.contains("прочитай") || lower.contains("открой") ||
            lower.contains("read") || lower.contains("open")
        if (wantsRead) {
            return when {
                lower.contains("docx") || lower.contains("word") ||
                    lower.contains("документ") -> "word_read"
                lower.contains("xlsx") || lower.contains("excel") ||
                    lower.contains("таблиц") -> "excel_read"
                else -> "word_read"
            }
        }
        return when {
            lower.contains("презентац") || lower.contains("pptx") ||
                lower.contains("powerpoint") -> "pptx_create"
            lower.contains("excel") || lower.contains("xlsx") ||
                lower.contains("таблиц") -> "excel_create"
            else -> "word_create"
        }
    }

    fun extensionFor(action: String): String = when (action) {
        "word_create", "word_read" -> "docx"
        "excel_create", "excel_read" -> "xlsx"
        "pptx_create" -> "pptx"
        else -> "docx"
    }

    /** Убирает `..` и абсолютные корни из относительного пути в workspace. */
    fun sanitizeRelativePath(raw: String): String = raw.replace('\\', '/')
        .split('/')
        .filter { it.isNotBlank() && it != "." && it != ".." }
        .joinToString("/")

    /**
     * Сколько строк данных просит пользователь. Поддерживает
     * «10 выдуманными организациями», «10 organizations», «20 rows».
     */
    fun requestedRowCount(query: String): Int? = Regex(
        """\b(\d{1,3})\s+(?:\S+\s+){0,2}(?:организац|компан|строк|запис|organizations?|companies|rows?|records?)""",
        RegexOption.IGNORE_CASE
    ).find(query)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..100 }
}
