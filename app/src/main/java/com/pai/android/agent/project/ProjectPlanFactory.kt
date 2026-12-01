package com.pai.android.agent.project

import com.pai.android.agent.runtime.HybridModelGateway
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manager-модель строит спецификацию проекта: стек, файлы, зависимости,
 * критерии приёмки. Никаких списков языков/ключевых слов здесь нет.
 */
@Singleton
class ProjectPlanFactory @Inject constructor(
    private val gateway: HybridModelGateway
) {

    suspend fun createSpec(goal: String, context: String): ProjectSpec? {
        if (goal.isBlank()) return null
        val prompt = buildString {
            appendLine("Ты — архитектор программных проектов для мобильного агента.")
            appendLine("Проанализируй задачу и верни ТОЛЬКО JSON спецификации проекта.")
            appendLine()
            appendLine("Правила:")
            appendLine("- name: короткое название проекта на языке пользователя, 1–4 слова, без технических деталей.")
            appendLine("  Например, для «создай игру тетрис на html» name = «Тетрис».")
            appendLine("- Выбери стек/язык сам, исходя из задачи; не ограничивайся HTML.")
            appendLine("- files: 1–12 файлов, пути только относительные и безопасные (без .., без / в начале).")
            appendLine("- Для небольшой игры, лендинга или одной страницы предпочитай ОДИН index.html")
            appendLine("  со встроенными <style> и <script>. Не дроби проект на style.css/app.js,")
            appendLine("  если он нормально помещается в один файл.")
            appendLine("- depends_on: пути файлов, чьё содержимое нужно при генерации этого файла.")
            appendLine("- Для веб-проекта обычно index.html, style.css, app.js; для Python — main.py и модули;")
            appendLine("  для Kotlin/Java — исходники и конфигурация. Не создавай лишних файлов.")
            appendLine("- acceptance: 2–8 проверяемых критериев результата.")
            appendLine("- checks: предпочтительные проверки (file_exists, json_parse, html_structure, js_braces, python_compile, manager_review).")
            appendLine()
            appendLine("Формат:")
            appendLine("""
                {"name":"Тетрис","goal":"...","stack":"html/css/js","files":[
                  {"path":"index.html","role":"entry","description":"...","language":"html","depends_on":["style.css","app.js"]},
                  {"path":"style.css","role":"styles","description":"...","language":"css","depends_on":[]},
                  {"path":"app.js","role":"logic","description":"...","language":"javascript","depends_on":[]}
                ],"acceptance":["..."],"checks":["html_structure","js_braces","manager_review"]}
            """.trimIndent())
            appendLine()
            if (context.isNotBlank()) {
                appendLine("КОНТЕКСТ:")
                appendLine(context.take(3000))
                appendLine()
            }
            append("ЗАДАЧА: $goal")
        }
        val result = gateway.runCloud(
            prompt = prompt,
            systemPrompt = "Return only valid JSON for a project specification.",
            maxTokens = 2048
        )
        val text = result.getOrNull() ?: return null
        return ProjectPlanParser.parse(text, goal)?.copy(userGoal = goal)
    }
}
