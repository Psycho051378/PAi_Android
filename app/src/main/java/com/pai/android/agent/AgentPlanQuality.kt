package com.pai.android.agent

import com.pai.android.agent.runtime.OutputKind
import com.pai.android.agent.runtime.ToolCommandAliases

/**
 * Дешёвые детерминированные проверки плана до его выполнения.
 *
 * Планировщик — языковая модель, и она иногда подменяет задачу: например,
 * на просьбу «найди курс и сохрани вывод в файл» предлагает написать
 * Python-скрипт, который якобы сделает всё сам. Такой план нельзя исполнять:
 * пользователь получит код вместо результата.
 *
 * Здесь нет попытки понять весь замысел — только отсекаются явно неверные
 * планы, после чего планировщик получает второй шанс с точным замечанием.
 */
object AgentPlanQuality {

    private val codeTaskWords = listOf(
        "код", "скрипт", "программ", "python", "питон", "kotlin", "java",
        "javascript", "html", "css", "игр", "сайт", "страниц", "приложен",
        "проект", "code", "script", "program", "game", "website", "app",
        "project"
    )

    private val createWords = listOf(
        "сделай", "создай", "напиши", "написать", "сгенерируй", "исправь", "доработ",
        "переделай", "продолж", "додела", "почин", "покажи", "пример",
        "sample", "show", "example", "create", "make", "build", "generate",
        "write", "fix", "continue"
    )

    /** Просит ли пользователь именно код/проект, а не готовый текст. */
    fun isCodeTask(query: String): Boolean {
        val lower = query.lowercase()
        if (hasCodeNegation(lower)) return false
        return createWords.any { lower.contains(it) } &&
            codeTaskWords.any { lower.contains(it) }
    }

    /** Просит ли пользователь сохранить результат в файл. */
    fun requiresFileOutput(query: String): Boolean {
        val lower = query.lowercase()
        val save = listOf(
            "сохрани", "сохранить", "запиши", "записать", "выгрузи", "выгрузить",
            "save", "write", "output", "export"
        ).any { lower.contains(it) }
        val file = lower.contains("файл") ||
            Regex("""\bfile\b""", RegexOption.IGNORE_CASE).containsMatchIn(lower) ||
            lower.contains("to file")
        return save && file
    }

    /** Есть ли в плане шаг записи готового содержимого в файл. */
    fun hasFileWriteStep(plan: AgentPlan): Boolean = plan.steps.any { step ->
        val skill = step.skillName.trim().lowercase().removePrefix("tool_")
        if (skill == "office") {
            val officeAction = (step.params["action"] ?: step.params["command"] ?: "")
                .toString().lowercase()
            return@any officeAction.contains("create") ||
                officeAction.contains("word") ||
                officeAction.contains("excel") ||
                officeAction.contains("pptx")
        }
        val params = ToolCommandAliases.normalize(step.skillName, step.params)
        val command = params["command"]?.toString()?.trim()?.lowercase().orEmpty()
        skill == "file_system" && command in setOf("write_file", "append_file")
    }

    /**
     * План просит модель написать программу, хотя пользователь просил
     * обычный результат. Это главный признак «код вместо отчёта».
     */
    fun hasUnexpectedCodeStep(userQuery: String, plan: AgentPlan): Boolean {
        if (isCodeTask(userQuery)) return false
        return plan.steps.any { step ->
            val skill = step.skillName.trim().lowercase().removePrefix("tool_")
            if (skill == "python" || skill == "project_build") return@any true
            if (skill != "ai_chat") return@any false
            val text = buildString {
                append(step.description)
                append(' ')
                append(step.params["query"]?.toString().orEmpty())
                append(' ')
                append(step.params["goal"]?.toString().orEmpty())
            }.lowercase()
            looksLikeCodeInstruction(text)
        }
    }

    /** Первое нарушение качества плана или null, если план приемлем. */
    fun issue(userQuery: String, plan: AgentPlan): String? {
        if (plan.steps.isEmpty()) return "План не содержит шагов."
        if (!isCodeTask(userQuery) && plan.steps.any { it.expectedOutput == OutputKind.CODE }) {
            return "План помечает шаг как код (expected_output=code), " +
                "хотя пользователь просил обычный текст."
        }
        if (hasUnexpectedCodeStep(userQuery, plan)) {
            return "Пользователь не просил писать код или скрипт. " +
                "Нужен готовый текст результата, а не программа, которая его создаст."
        }
        if (!isCodeTask(userQuery) && requiresFileOutput(userQuery)) {
            if (plan.steps.any {
                    it.skillName.trim().lowercase().removePrefix("tool_") == "agent_query"
                }
            ) {
                return "Для задачи с сохранением результата в файл нельзя использовать " +
                    "непрозрачный agent_query: он может вернуть код. Нужны ai_chat и file_system."
            }
            if (!hasFileWriteStep(plan)) {
                return "Пользователь просит сохранить результат в файл, но в плане нет " +
                    "шага file_system с командой write_file/append_file."
            }
            if (hasInvalidFileContentReference(plan)) {
                return "Содержимое файла ссылается на результат шага, который ещё не " +
                    "выполнен (или не имеет result_as). Сначала подготовь текст, потом записывай файл."
            }
        }
        return null
    }

    /**
     * content файловой записи может ссылаться только на уже выполненные шаги.
     * Иначе в файл попадёт буквальная строка "{report}".
     */
    private fun hasInvalidFileContentReference(plan: AgentPlan): Boolean {
        val definedBefore = mutableSetOf<String>()
        val variable = Regex("""[{]([A-Za-z_][A-Za-z0-9_]*)(?:\.[A-Za-z_][A-Za-z0-9_]*)?[}]""")
        for (step in plan.steps) {
            val skill = step.skillName.trim().lowercase().removePrefix("tool_")
            if (skill == "file_system") {
                val params = ToolCommandAliases.normalize(step.skillName, step.params)
                val command = params["command"]?.toString()?.trim()?.lowercase().orEmpty()
                if (command in setOf("write_file", "append_file")) {
                    val content = params["content"]?.toString().orEmpty()
                    val referenced = variable.findAll(content)
                        .map { it.groupValues[1] }
                        .toList()
                    if (referenced.any { it !in definedBefore }) return true
                }
            }
            step.outputVariable?.takeIf { it.isNotBlank() }?.let { definedBefore += it }
        }
        return false
    }

    private fun looksLikeCodeInstruction(text: String): Boolean {
        if (hasCodeNegation(text)) return false
        val asksToWrite = listOf(
            "напиши", "создай", "сгенерируй", "подготовь код", "write", "generate", "create"
        ).any { text.contains(it) }
        if (!asksToWrite) return false
        return codeTaskWords.any { text.contains(it) }
    }

    private fun hasCodeNegation(text: String): Boolean = listOf(
        "не пиши код", "без кода", "не нужен код", "not code", "no code"
    ).any { text.contains(it) }

    /** Нужны ли для запроса актуальные данные из интернета. */
    fun needsWebSearch(query: String): Boolean {
        val lower = query.lowercase()
        val markers = listOf(
            "проанализиру", "анализ", "анализиру",
            "прогноз", "спрогнозиру",
            "найди", "поищи", "искать", "найти", "поиск",
            "проверь", "проверить", "проверя",
            "узнать", "узнай", "выясни", "выяснить",
            "посмотри", "смотреть",
            "сравни", "сравнение", "сравнить",
            "новости", "последние", "актуальн",
            "сегодня", "сейчас", "текущ",
            "статистик", "данные", "показател",
            "курс", "котировк", "рынок", "рынк",
            "акци", "ценн", "обстановк",
            "ставк", "инфляци", "валюта",
            "доллар", "евро", "биткоин",
            "погод",
            "рейтинг", "топ", "лучш",
            "сколько сто", "какой сегод", "какая сегод",
            "отзыв", "рекоменду",
            "что дума", "кто тако",
            "analyze", "analysis",
            "forecast", "predict",
            "search", "find", "look up",
            "check", "verify",
            "compare", "comparison",
            "news", "latest", "current",
            "today", "now",
            "stock", "market", "price",
            "rate", "exchange",
            "weather",
            "what is", "how to", "why did",
            "review", "recommend",
            "who is", "tell me about"
        )
        return markers.any { lower.contains(it) }
    }

    /** Имя файла из запроса или безопасное имя по умолчанию. */
    fun suggestOutputPath(query: String): String {
        val quoted = Regex("""[`"']([^`"']+\.[A-Za-z0-9]{1,8})[`"']""")
            .find(query)?.groupValues?.getOrNull(1)
        val named = Regex(
            """(?:в|into|to)\s+(?:файл|file)\s+([\p{L}\p{N}_./\\-]+\.[A-Za-z0-9]{1,8})""",
            RegexOption.IGNORE_CASE
        ).find(query)?.groupValues?.getOrNull(1)
        val withExtension = Regex(
            """([\p{L}\p{N}_\-]+\.(?:txt|md|markdown|json|csv|html))""",
            RegexOption.IGNORE_CASE
        ).find(query)?.value
        val candidate = quoted ?: named ?: withExtension
        if (!candidate.isNullOrBlank()) {
            return candidate.trim().trim('`', '"', '\'')
        }
        val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date())
        return "report_$date.md"
    }
}
