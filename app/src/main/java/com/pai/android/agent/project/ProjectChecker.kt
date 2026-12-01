package com.pai.android.agent.project

import org.json.JSONArray
import org.json.JSONObject

/**
 * Статические проверки файлов проекта. Полноценные компиляторы есть не для
 * всех языков на телефоне, поэтому checker даёт базовую структурную проверку,
 * а глубокую приёмку делает manager-модель.
 */
object ProjectChecker {

    fun check(path: String, content: String): ProjectCheckResult {
        val issues = mutableListOf<String>()
        if (content.isBlank()) {
            return ProjectCheckResult(path, false, listOf("Файл пустой"))
        }
        if (content.length < 10) {
            issues += "Подозрительно короткий файл (${content.length} символов)"
        }
        if (Regex("(?i)\\b(TODO|FIXME|your code here|implement this)\\b").containsMatchIn(content)) {
            issues += "В файле осталась заглушка/маркер незавершённой реализации"
        }
        if (content.contains("Это временный ответ") ||
            content.contains("реальный AI недоступен") ||
            content.contains("Реализация AI API в процессе")
        ) {
            issues += "Файл содержит служебную заглушку ошибки AI-провайдера"
        }

        when (path.substringAfterLast('.', "").lowercase()) {
            "json" -> {
                val trimmed = content.trim()
                if (!(trimmed.startsWith("{") && trimmed.endsWith("}")) &&
                    !(trimmed.startsWith("[") && trimmed.endsWith("]"))
                ) {
                    issues += "JSON должен начинаться и заканчиваться парой { } или [ ]"
                }
                val parsed = runCatching {
                    if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed)
                }
                if (parsed.isFailure) issues += "Некорректный JSON: ${parsed.exceptionOrNull()?.message}"
            }
            "html", "htm" -> {
                val lower = content.lowercase()
                if (!lower.contains("<html")) issues += "Нет корневого элемента <html>"
                if (!lower.contains("</html>")) issues += "Нет закрывающего </html>"
            }
            "css" -> checkBalanced(content, '{', '}', "CSS", issues)
            "js", "mjs", "javascript" ->
                checkBalanced(content, '{', '}', "JavaScript", issues)
            "py", "python" -> checkPython(path, content, issues)
            "kt", "kotlin", "java" ->
                checkBalanced(content, '{', '}', "Kotlin/Java", issues)
            "xml" -> {
                if (!content.contains("<") || !content.contains(">")) {
                    issues += "XML не содержит тегов"
                }
            }
        }
        return ProjectCheckResult(path, issues.isEmpty(), issues)
    }

    private fun checkBalanced(
        content: String,
        open: Char,
        close: Char,
        label: String,
        issues: MutableList<String>
    ) {
        var depth = 0
        var inString: Char? = null
        var escaped = false
        var i = 0
        while (i < content.length) {
            val ch = content[i]
            if (inString != null) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == inString) inString = null
                i++
                continue
            }
            // Комментарии не должны влиять на баланс скобок.
            if (ch == '/' && i + 1 < content.length) {
                val next = content[i + 1]
                if (next == '/') {
                    i = content.indexOf('\n', i).let { if (it < 0) content.length else it + 1 }
                    continue
                }
                if (next == '*') {
                    val end = content.indexOf("*/", i + 2)
                    i = if (end < 0) content.length else end + 2
                    continue
                }
            }
            if (ch == '"' || ch == '\'') {
                inString = ch
                i++
                continue
            }
            when (ch) {
                open -> depth++
                close -> {
                    depth--
                    if (depth < 0) {
                        issues += "$label: лишняя закрывающая скобка '$close'"
                        return
                    }
                }
            }
            i++
        }
        if (depth != 0) issues += "$label: несбалансированные скобки ($depth)"
    }

    private fun checkPython(path: String, content: String, issues: MutableList<String>) {
        try {
            val python = com.chaquo.python.Python.getInstance()
            val builtins = python.getModule("builtins")
            builtins.callAttr("compile", content, path, "exec")
        } catch (e: Throwable) {
            // На JVM/без запущенного Python проверка недоступна — это не делаем
            // ложной ошибкой файла; manager-review всё равно выполнится.
            val message = e.message.orEmpty()
            if (message.contains("SyntaxError") || message.contains("IndentationError")) {
                issues += "Python syntax error: ${message.take(400)}"
            }
        }
    }
}
