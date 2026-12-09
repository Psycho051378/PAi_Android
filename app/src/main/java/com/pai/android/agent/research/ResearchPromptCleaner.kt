package com.pai.android.agent.research

import java.util.Locale

/**
 * Чистит пользовательский промпт от инструкций вида «составь интерактивный
 * отчёт в html», чтобы в заголовке и поисковых запросах осталась тема.
 */
object ResearchPromptCleaner {

    private val instructionVerbs = listOf(
        "изучи", "исследуй", "проанализируй", "составь", "сделай", "подготовь",
        "напиши", "создай", "оформи", "сформируй", "проведи", "собери",
        "please", "make", "create", "write", "build", "produce", "generate",
        "prepare", "analyze", "investigate", "research"
    )

    private val instructionPhrases = listOf(
        "интерактивный отчёт", "интерактивный отчет", "interactive report",
        "в формате html", "в формате хтмл", "in html", "html-отчёт", "html-отчет",
        "html report", "отчёт в html", "отчет в html", "report in html",
        "верни отчёт", "верни отчет", "return the report"
    )

    private val stopWords = setOf(
        "какие", "какова", "каковы", "какой", "каким", "какая", "какое", "что",
        "как", "чем", "кто", "где", "когда", "почему", "зачем", "насколько",
        "ли", "же", "бы", "не", "ни", "на", "в", "во", "с", "со", "по", "и",
        "а", "но", "о", "об", "от", "до", "из", "у", "к", "ко", "за", "над",
        "под", "про", "без", "для", "при", "через", "после", "перед", "около",
        "более", "менее", "так", "также", "только", "уже", "ещё", "еще", "это",
        "его", "её", "ее", "их", "они", "она", "оно", "мы", "вы", "the", "and",
        "for", "with", "from", "that", "this", "are", "was", "were", "what",
        "which", "who", "how", "why", "when", "where", "of", "to", "in", "on",
        "at", "by", "is", "be", "or", "an", "as", "it", "its", "their", "into",
        "about", "over", "under", "between", "during", "should", "could", "would",
        "will", "can", "may", "might", "do", "does", "did", "has", "have", "had",
        "есть", "был", "была", "было", "были", "будет", "будут", "может", "могут",
        "является", "являются", "имеет", "имеют", "называется", "называют",
        "происходит", "происходят", "составляет", "составляют", "достигает",
        "достигают", "растёт", "растет", "растут", "снижается", "снижаются",
        "вырос", "выросла", "выросли", "упал", "упала", "упали", "ожидается",
        "ожидаются", "наблюдается", "наблюдаются", "совпадают", "расходятся",
        "отличаются", "зависит", "зависят", "влияет", "влияют", "определяют",
        "определяет", "показывают", "показывает"
    )

    private val genericTerms = setOf(
        "цена", "цены", "цен", "стоимость", "стоимости", "price", "prices",
        "рынок", "рынка", "рынке", "market", "динамика", "динамику", "динамики",
        "dynamics", "прогноз", "прогнозы", "прогноза", "forecast", "forecasts",
        "2024", "2025", "2026", "2027", "2028", "год", "года", "году", "гг",
        "year", "years", "report", "отчёт", "отчет", "анализ", "analysis",
        "данные", "оценки", "темпы", "роста", "снижения", "изменения",
        "значения", "абсолютные", "процентные", "ожидаемые", "возможные",
        "основные", "ключевые", "фактическая", "фактические"
    )

    private val acronyms = mapOf(
        "ddr5" to "DDR5", "ddr4" to "DDR4", "ddr3" to "DDR3", "ddr" to "DDR",
        "dram" to "DRAM", "hbm" to "HBM", "ssd" to "SSD", "hdd" to "HDD",
        "gpu" to "GPU", "cpu" to "CPU", "api" to "API", "html" to "HTML",
        "pdf" to "PDF", "usb" to "USB", "nvme" to "NVMe", "pcie" to "PCIe",
        "ai" to "AI", "ии" to "ИИ"
    )

    fun distill(raw: String): String {
        if (raw.isBlank()) return ""
        val sentences = raw.replace('\r', '\n')
            .split(Regex("(?<=[.!?])\\s+|\\n+"))
            .map { it.trim() }
            .filter { it.isNotBlank() }
        val kept = mutableListOf<String>()
        for (sentence in sentences) {
            var value = sentence
            val instructionTail = Regex(
                "\\s+(?=(?:and|и)\\s+(?:make|create|write|build|generate|prepare|produce|" +
                    "составь|сделай|подготовь|напиши|создай|оформи))",
                RegexOption.IGNORE_CASE
            )
            val split = value.split(instructionTail, limit = 2)
            if (split.size > 1) value = split.first().trim()
            if (value.isBlank()) continue
            val lower = value.lowercase()
            if (instructionPhrases.any { lower.contains(it) }) continue
            val verb = instructionVerbs.firstOrNull {
                lower == it || lower.startsWith("$it ") ||
                    lower.startsWith("$it,") || lower.startsWith("$it:")
            }
            if (verb != null) {
                value = value.substring(verb.length)
                    .trim()
                    .trimStart(',', ':', '-', '—', ' ')
                if (value.isBlank()) continue
                val rest = value.lowercase()
                if (rest.length < 8 || instructionPhrases.any { rest.contains(it) }) continue
            }
            kept += value
        }
        var result = if (kept.isNotEmpty()) kept.joinToString(" ") else raw

        val clauses = result.split(Regex("[,;]\\s*"))
        val topical = clauses.filterNot { clause ->
            val lower = clause.lowercase().trim()
            instructionPhrases.any { lower.contains(it) } ||
                instructionVerbs.any { lower == it || lower.startsWith("$it ") }
        }
        if (topical.isNotEmpty()) result = topical.joinToString(", ")

        result = result.replace(
            Regex(
                "^(?:" + instructionVerbs.joinToString("|") + ")\\s+",
                RegexOption.IGNORE_CASE
            ),
            ""
        )
        result = result.trim()
            .trimEnd('.', '!', '?', ',', ';', ':', ' ', '—', '-')
            .replace(Regex("\\s+"), " ")
            .trim('"', '«', '»')
        return beautify(result).take(180).ifBlank { raw.take(120).trim() }
    }

    fun topicTerms(raw: String): List<String> =
        distill(raw).lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 && it !in stopWords }
            .distinct()

    /** Ключевые слова для поисковой строки: без служебных слов и годов. */
    fun searchTerms(raw: String): List<String> =
        topicTerms(raw)
            .filter { it !in genericTerms && it.length >= 3 }
            .distinct()
            .sortedWith(
                compareByDescending<String> { term ->
                    term.any { it in 'a'..'z' }
                }.thenByDescending { it.length }
            )

    /**
     * Доменные слова, по которым проверяем релевантность источника.
     * Годы, «прогноз» и «цена» сами по себе слишком общие.
     */
    fun strongTerms(raw: String): List<String> {
        val base = topicTerms(raw).filter {
            it !in stopWords && it !in genericTerms && it.length >= 2
        }
        val expanded = base.flatMap { term ->
            when (term) {
                "ddr", "ddr3", "ddr4", "ddr5" ->
                    listOf(term, "ddr", "ddr4", "ddr5", "dram", "memory", "память")
                "dram" -> listOf("dram", "ddr", "memory", "память")
                "hbm" -> listOf("hbm", "dram", "memory", "память")
                "memory" -> listOf("memory", "dram", "ddr", "память")
                "память", "памяти" -> listOf("память", "памяти", "memory", "dram", "ddr")
                else -> listOf(term)
            }
        }.distinct()
        return expanded.ifEmpty { base }.ifEmpty { topicTerms(raw) }
    }

    fun matchesTopic(text: String, question: String, minHits: Int = 1): Boolean {
        val strong = strongTerms(question)
        if (strong.isEmpty()) return true
        val lower = text.lowercase()
        return strong.count { lower.contains(it) } >= minHits
    }

    fun isArtifactText(text: String): Boolean {
        val lower = text.lowercase()
        return listOf(
            "assistant_", "confidence:", "assistant_behavior", "data_quality",
            "system prompt", "prompt injection", "unverified numbers"
        ).any { lower.contains(it) }
    }

    fun compactQuery(raw: String, maxLength: Int = 110): String {
        var value = distill(raw)
            .replace(Regex("^[^\\p{L}\\p{N}]+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        val cut = value.indexOfFirst { it == ':' || it == '—' }
        if (cut > 20) value = value.take(cut).trim()
        if (value.length > maxLength) {
            value = value.take(maxLength).substringBeforeLast(' ').trim()
        }
        return value.trim().trimEnd(',', ';', ':', '.', '?', '!')
    }

    private fun beautify(value: String): String {
        var result = value.replace(
            Regex("(?i)\\b(ddr[0-9]|ddr|dram|hbm|ssd|hdd|gpu|cpu|api|html|pdf|usb|nvme|pcie|ai|ии)\\b")
        ) { match -> acronyms[match.value.lowercase()] ?: match.value }
        // Частая ошибка после удаления глагола: «динамику» → «динамика».
        result = result.replace(Regex("^динамику\\b", RegexOption.IGNORE_CASE), "динамика")
        result = result.replace(Regex("^цену\\b", RegexOption.IGNORE_CASE), "цена")
        if (result.isNotEmpty()) {
            result = result.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
            }
        }
        return result
    }
}
