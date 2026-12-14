package com.pai.android.agent.skills.office

import com.pai.android.data.model.Message
import com.pai.android.data.repository.AiRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Планировщик содержимого документов.
 *
 * Отделяет понимание запроса от рендеринга: модель возвращает
 * типизированный DocumentSpec/Content, а не свободный текст, который
 * потом приходится угадывать регулярками.
 */
@Singleton
class OfficeContentPlanner @Inject constructor(
    private val aiRepository: AiRepository
) {

    /**
     * Строит документ с нуля по свободному запросу пользователя.
     * Используется, когда планировщик агента не передал готовый DocumentSpec.
     */
    suspend fun plan(
        query: String,
        formatHint: String? = null,
        pathHint: String? = null,
        locale: String = "ru"
    ): DocumentSpec {
        val formatLine = formatHint?.takeIf { it.isNotBlank() }
            ?.let { "Предпочтительный формат: $it. Если запрос явно требует другой — выбери его." }
            ?: "Выбери формат по смыслу запроса: xlsx, docx или pptx."
        val prompt = """
            Ты — планировщик офисных документов мобильного агента.
            Верни ТОЛЬКО JSON-объект DocumentSpec, без markdown и пояснений.

            $formatLine
            Язык содержимого: $locale.

            Схема:
            {
              "operation": "create",
              "format": "xlsx|docx|pptx",
              "path": "необязательный путь",
              "title": "необязательный заголовок",
              "content": {
                "sheets": [
                  {
                    "name": "Название листа",
                    "columns": ["Колонка 1", "Колонка 2"],
                    "row_count": 10,
                    "rows": [[...], [...]]
                  }
                ],
                "sections": [
                  {
                    "heading": "Заголовок раздела",
                    "level": 1,
                    "paragraphs": ["..."],
                    "bullets": ["..."],
                    "table": {"columns": ["..."], "rows": [[...]]}
                  }
                ],
                "slides": [
                  {
                    "layout": "title|bullets",
                    "title": "Заголовок слайда",
                    "subtitle": "Подзаголовок",
                    "bullets": ["..."]
                  }
                ]
              }
            }

            Правила:
            - Для xlsx используй sheets, columns и rows. Первый ряд данных — не заголовок: заголовки задаются в columns.
            - Если пользователь назвал количество строк/организаций/записей, rows.length и row_count должны быть РАВНЫ этому числу. Не сокращай и не добавляй строки.
            - Для docx используй sections с настоящими абзацами и таблицами.
            - Для pptx используй slides с настоящими заголовками и тезисами; слайдов должно быть столько, сколько просили.
            - Пиши реальные данные, а не описания форматирования.
            - Не выдумывай path, если пользователь его не указал.

            ЗАПРОС ПОЛЬЗОВАТЕЛЯ:
            ${query.take(4000)}
        """.trimIndent()
        val parsed = askAndRepair(prompt, formatHint, pathHint, query, null)
        return parsed
    }

    /**
     * Дополняет существующую спецификацию содержимым, если его не хватает.
     * Сохраняет operation/format/path/title исходной спецификации.
     */
    suspend fun fill(
        spec: DocumentSpec,
        query: String
    ): DocumentSpec {
        if (spec.operation == "read") return spec
        if (DocumentSpecCodec.hasExplicitContent(spec) && !needsRowOrSlideFill(spec)) {
            return spec
        }
        val structure = when (spec.format) {
            "xlsx" -> "sheets=${spec.content.sheets.size}, " +
                "columns=${spec.content.sheets.joinToString("; ") { it.columns.joinToString(",") { c -> c.header } }}"
            "docx" -> "sections=${spec.content.sections.size}"
            "pptx" -> "slides=${spec.content.slides.size}"
            else -> ""
        }
        val expectedRows = spec.content.sheets.mapNotNull { it.rowCount }
            .ifEmpty { listOfNotNull(spec.content.generate?.rowCount) }
        val expectedSlides = spec.content.generate?.slideCount
        val prompt = """
            Ты — генератор содержимого офисного документа.
            Верни ТОЛЬКО JSON DocumentSpec с заполненным content, без markdown.

            Формат: ${spec.format}
            Операция: ${spec.operation}
            Язык: ${spec.locale}
            Структура: $structure
            ${if (expectedRows.isNotEmpty()) "Точное число строк данных: ${expectedRows.joinToString(", ")}." else ""}
            ${if (expectedSlides != null) "Точное число слайдов: $expectedSlides." else ""}

            Схема content:
            - xlsx: {"sheets":[{"name":"...","columns":["..."],"row_count":N,"rows":[[...]]}]}
            - docx: {"sections":[{"heading":"...","level":1,"paragraphs":["..."],"bullets":["..."],"table":{"columns":["..."],"rows":[[...]]}}]}
            - pptx: {"slides":[{"layout":"title|bullets","title":"...","subtitle":"...","bullets":["..."]}]}

            Правила:
            - Пиши реальные данные, не описания.
            - Если задано точное число строк/слайдов, верни ровно столько.
            - Сохрани заданные колонки и названия листов, если они есть.
            - Не меняй path и title.

            ИСХОДНЫЙ ЗАПРОС:
            ${query.take(4000)}
        """.trimIndent()
        val generated = askAndRepair(
            prompt = prompt,
            formatHint = spec.format,
            pathHint = spec.path,
            query = query,
            base = spec
        )
        val mergedSheets = generated.content.sheets.mapIndexed { index, sheet ->
            val baseSheet = spec.content.sheets.getOrNull(index)
            if (baseSheet == null) {
                sheet
            } else {
                sheet.copy(
                    name = sheet.name.takeIf { it.isNotBlank() } ?: baseSheet.name,
                    columns = sheet.columns.ifEmpty { baseSheet.columns },
                    rowCount = sheet.rowCount ?: baseSheet.rowCount,
                    startCell = baseSheet.startCell
                )
            }
        }
        return spec.copy(
            content = generated.content.copy(
                sheets = if (mergedSheets.isNotEmpty()) mergedSheets else spec.content.sheets,
                read = spec.content.read,
                sheet = spec.content.sheet ?: generated.content.sheet,
                startCell = spec.content.startCell
            )
        )
    }

    private fun needsRowOrSlideFill(spec: DocumentSpec): Boolean = when (spec.format) {
        "xlsx" -> spec.content.sheets.any { sheet ->
            val expected = sheet.rowCount ?: spec.content.generate?.rowCount
            expected != null && sheet.rows.size != expected
        } || spec.content.sheets.isEmpty()
        "pptx" -> {
            val expected = spec.content.generate?.slideCount
            spec.content.slides.isEmpty() ||
                (expected != null && spec.content.slides.size != expected)
        }
        "docx" -> spec.content.sections.isEmpty()
        else -> false
    }

    private suspend fun askAndRepair(
        prompt: String,
        formatHint: String?,
        pathHint: String?,
        query: String,
        base: DocumentSpec?
    ): DocumentSpec {
        var lastError = ""
        var currentPrompt = prompt
        repeat(2) {
            val raw = ask(currentPrompt, formatHint)
            val parsed = parse(raw, formatHint, pathHint, base)
            if (parsed != null) {
                val error = DocumentSpecCodec.validate(parsed)
                    ?: countError(parsed, base)
                if (error == null) return parsed
                lastError = error
                currentPrompt = buildString {
                    appendLine(prompt)
                    appendLine()
                    appendLine("ИСПРАВЛЕНИЕ: предыдущий JSON отклонён: $lastError")
                    appendLine("Верни исправленный JSON. Не сокращай данные.")
                }
            } else {
                lastError = "не удалось разобрать JSON"
                currentPrompt = buildString {
                    appendLine(prompt)
                    appendLine()
                    appendLine("ИСПРАВЛЕНИЕ: предыдущий ответ не является валидным JSON DocumentSpec.")
                    appendLine("Верни только JSON без markdown.")
                }
            }
        }
        throw IllegalStateException("Не удалось подготовить документ: $lastError")
    }

    private fun countError(spec: DocumentSpec, base: DocumentSpec?): String? {
        val expectedSheetRows = buildList {
            if (base != null) {
                base.content.sheets.forEach { add(it.rowCount) }
                add(base.content.generate?.rowCount)
            }
        }.filterNotNull()
        if (expectedSheetRows.isNotEmpty()) {
            spec.content.sheets.forEachIndexed { index, sheet ->
                val expected = base?.content?.sheets?.getOrNull(index)?.rowCount
                    ?: base?.content?.generate?.rowCount
                    ?: expectedSheetRows.firstOrNull()
                if (expected != null && sheet.rows.size != expected) {
                    return "Лист ${index + 1}: ожидалось $expected строк, получено ${sheet.rows.size}"
                }
            }
        }
        val expectedSlides = base?.content?.generate?.slideCount
            ?: base?.content?.slides?.size?.takeIf { it > 0 }
        if (expectedSlides != null && spec.content.slides.size != expectedSlides) {
            return "Ожидалось $expectedSlides слайдов, получено ${spec.content.slides.size}"
        }
        return null
    }

    private suspend fun ask(prompt: String, formatHint: String?): String? {
        val system = "Return only a valid JSON DocumentSpec. Actual content, not formatting descriptions."
        val response = runCatching {
            aiRepository.sendMessage(
                messages = listOf(Message.createUserMessage("office_plan", prompt)),
                systemPrompt = system,
                memoryContext = ""
            )
        }.getOrNull() ?: return null
        if (!response.isSuccess) return null
        return response.getOrThrow().text.trim()
    }

    private fun parse(
        raw: String?,
        formatHint: String?,
        pathHint: String?,
        base: DocumentSpec?
    ): DocumentSpec? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw
            .replace(Regex("^```(?:json)?\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*```$", RegexOption.IGNORE_CASE), "")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val json = cleaned.substring(start, end + 1)
        val parsed = DocumentSpecCodec.parse(json) ?: return null
        val format = DocumentSpecCodec.formatFromName(formatHint) ?: parsed.format
        val normalized = if (format != parsed.format) parsed.copy(format = format) else parsed
        return normalized.copy(
            path = normalized.path?.takeIf { it.isNotBlank() } ?: pathHint,
            operation = base?.operation ?: normalized.operation,
            title = normalized.title ?: base?.title,
            locale = base?.locale ?: normalized.locale
        )
    }
}
