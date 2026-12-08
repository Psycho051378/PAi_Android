package com.pai.android.agent.skills.office

import com.google.gson.FieldNamingPolicy
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Типизированная спецификация Office-документа.
 *
 * Планировщик описывает, ЧТО нужно создать/прочитать, а рендерер
 * детерминированно пишет файл и перечитывает его для проверки.
 */
data class DocumentSpec(
    val operation: String = "create",
    val format: String,
    val path: String? = null,
    val title: String? = null,
    val locale: String = "ru",
    val content: DocumentContent = DocumentContent(),
    /** Для edit: заменить содержимое, а не дописывать. */
    val replace: Boolean = false
)

data class DocumentContent(
    val sheets: List<SheetSpec> = emptyList(),
    val sections: List<SectionSpec> = emptyList(),
    val slides: List<SlideSpec> = emptyList(),
    val generate: GenerateSpec? = null,
    val read: ReadSpec = ReadSpec(),
    /** Для xlsx edit: с какого листа/ячейки писать. */
    val sheet: String? = null,
    val startCell: String = "A1"
)

data class SheetSpec(
    val name: String = "Sheet1",
    val columns: List<ColumnSpec> = emptyList(),
    val rows: List<List<Any?>> = emptyList(),
    val rowCount: Int? = null,
    val startCell: String = "A1",
    val freezeHeader: Boolean = true,
    val autoFilter: Boolean = true
)

data class ColumnSpec(
    val header: String,
    val key: String? = null,
    val type: String = "string",
    val width: Int? = null,
    val numberFormat: String? = null
)

data class SectionSpec(
    val heading: String? = null,
    val level: Int = 1,
    val paragraphs: List<String> = emptyList(),
    val bullets: List<String> = emptyList(),
    val numbered: List<String> = emptyList(),
    val table: TableSpec? = null,
    val pageBreak: Boolean = false
)

data class TableSpec(
    val columns: List<String> = emptyList(),
    val rows: List<List<Any?>> = emptyList()
)

data class SlideSpec(
    val layout: String = "bullets",
    val title: String = "",
    val subtitle: String? = null,
    val bullets: List<String> = emptyList(),
    val notes: String? = null
)

data class GenerateSpec(
    val instructions: String = "",
    val rowCount: Int? = null,
    val slideCount: Int? = null,
    val sectionCount: Int? = null
)

data class ReadSpec(
    val sheet: String? = null,
    val range: String? = null,
    val maxRows: Int = 100,
    val slide: Int? = null,
    val includeTables: Boolean = true
)

/**
 * Разбор и сериализация DocumentSpec. Принимает и строгий JSON от
 * планировщика, и legacy-параметры навыка.
 */
object DocumentSpecCodec {

    private val gson: Gson = GsonBuilder()
        .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
        .create()

    private val plainGson = Gson()

    fun parse(raw: Any?): DocumentSpec? {
        val root = when (raw) {
            null -> return null
            is String -> runCatching { JsonParser.parseString(raw) }.getOrNull()
            else -> runCatching { plainGson.toJsonTree(raw) }.getOrNull()
        } ?: return null
        if (!root.isJsonObject) return null
        val obj = root.asJsonObject
        val contentObj = obj.obj("content") ?: obj
        val format = normalizeFormat(
            obj.string("format", "type", "document_type")
                ?: inferFormat(obj, contentObj)
                ?: return null
        ) ?: return null
        val operation = normalizeOperation(
            obj.string("operation", "action") ?: "create"
        ) ?: return null

        val content = DocumentContent(
            sheets = parseSheets(contentObj),
            sections = parseSections(contentObj),
            slides = parseSlides(contentObj),
            generate = parseGenerate(contentObj, obj),
            read = parseRead(contentObj, obj),
            sheet = contentObj.string("sheet", "sheet_name") ?: obj.string("sheet", "sheet_name"),
            startCell = contentObj.string("start_cell", "startCell")
                ?: obj.string("start_cell", "startCell")
                ?: "A1"
        )
        return DocumentSpec(
            operation = operation,
            format = format,
            path = obj.string("path", "output_path", "file_path", "filename")
                ?: obj.string("file"),
            title = obj.string("title", "document_title"),
            locale = obj.string("locale", "language") ?: "ru",
            content = content,
            replace = obj.bool("replace") ?: contentObj.bool("replace") ?: false
        )
    }

    fun toJson(spec: DocumentSpec): String = gson.toJson(spec)

    fun validate(spec: DocumentSpec): String? {
        if (spec.format !in setOf("xlsx", "docx", "pptx")) {
            return "Неподдерживаемый формат: ${spec.format}"
        }
        if (spec.operation !in setOf("create", "read", "append", "edit")) {
            return "Неподдерживаемая операция: ${spec.operation}"
        }
        if (spec.operation == "read" && spec.path.isNullOrBlank()) {
            return "Для чтения нужен path"
        }
        if (spec.operation != "read") {
            val hasContent = when (spec.format) {
                "xlsx" -> spec.content.sheets.isNotEmpty() || spec.content.generate != null
                "docx" -> spec.content.sections.isNotEmpty() || spec.content.generate != null
                "pptx" -> spec.content.slides.isNotEmpty() || spec.content.generate != null
                else -> false
            }
            if (!hasContent) return "Нет содержимого документа"
        }
        spec.content.sheets.forEachIndexed { index, sheet ->
            if (sheet.columns.isEmpty() && sheet.rows.isEmpty() && spec.content.generate == null) {
                return "Лист ${index + 1}: нет колонок и строк"
            }
            val expected = sheet.rowCount
            if (expected != null && sheet.rows.isNotEmpty() && sheet.rows.size != expected) {
                return "Лист ${index + 1}: ожидалось $expected строк, получено ${sheet.rows.size}"
            }
        }
        spec.content.slides.forEachIndexed { index, slide ->
            if (slide.title.isBlank()) return "Слайд ${index + 1}: нет заголовка"
        }
        return null
    }

    fun hasExplicitContent(spec: DocumentSpec): Boolean = when (spec.format) {
        "xlsx" -> spec.content.sheets.any { it.rows.isNotEmpty() || it.columns.isNotEmpty() }
        "docx" -> spec.content.sections.isNotEmpty()
        "pptx" -> spec.content.slides.isNotEmpty()
        else -> false
    }

    fun formatFromName(raw: String?): String? = normalizeFormat(raw.orEmpty())

    private fun normalizeFormat(raw: String): String? = when (raw.trim().lowercase()) {
        "xlsx", "excel", "spreadsheet", "таблица", "эксель" -> "xlsx"
        "docx", "word", "document", "документ", "ворд" -> "docx"
        "pptx", "powerpoint", "presentation", "презентация" -> "pptx"
        else -> null
    }

    private fun normalizeOperation(raw: String): String? = when (raw.trim().lowercase()) {
        "create", "write", "new", "создать" -> "create"
        "read", "open", "прочитать" -> "read"
        "append", "add", "дописать" -> "append"
        "edit", "update", "редактировать" -> "edit"
        else -> null
    }

    private fun inferFormat(obj: JsonObject, content: JsonObject): String? {
        if (obj.has("sheets") || content.has("sheets")) return "xlsx"
        if (obj.has("sections") || content.has("sections")) return "docx"
        if (obj.has("slides") || content.has("slides")) return "pptx"
        val query = obj.string("query", "goal", "description", "instructions").orEmpty()
        return inferFormatFromText(query)
    }

    private fun inferFormatFromText(text: String): String? {
        val lower = text.lowercase()
        return when {
            lower.contains("excel") || lower.contains("xlsx") ||
                lower.contains("таблиц") || lower.contains("spreadsheet") -> "xlsx"
            lower.contains("word") || lower.contains("docx") ||
                lower.contains("документ") || lower.contains("document") -> "docx"
            lower.contains("презентац") || lower.contains("pptx") ||
                lower.contains("powerpoint") || lower.contains("presentation") -> "pptx"
            else -> null
        }
    }

    private fun parseSheets(content: JsonObject): List<SheetSpec> {
        val array = content.array("sheets") ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val columns = parseColumns(obj)
            val rows = parseRows(obj.array("rows", "data"), columns)
            SheetSpec(
                name = obj.string("name", "title", "sheet") ?: "Sheet1",
                columns = columns,
                rows = rows,
                rowCount = obj.int("row_count", "rowCount", "count"),
                startCell = obj.string("start_cell", "startCell") ?: "A1",
                freezeHeader = obj.bool("freeze_header", "freezeHeader") ?: true,
                autoFilter = obj.bool("auto_filter", "autoFilter") ?: true
            )
        }
    }

    private fun parseColumns(sheet: JsonObject): List<ColumnSpec> {
        val array = sheet.array("columns", "headers") ?: return emptyList()
        return array.mapNotNull { element ->
            when {
                element.isJsonPrimitive -> ColumnSpec(element.asString)
                element.isJsonObject -> {
                    val obj = element.asJsonObject
                    val header = obj.string("header", "name", "title", "label")
                        ?: return@mapNotNull null
                    ColumnSpec(
                        header = header,
                        key = obj.string("key", "field"),
                        type = obj.string("type") ?: "string",
                        width = obj.int("width"),
                        numberFormat = obj.string("number_format", "numberFormat", "format")
                    )
                }
                else -> null
            }
        }
    }

    private fun parseRows(array: JsonArray?, columns: List<ColumnSpec>): List<List<Any?>> {
        if (array == null) return emptyList()
        return array.map { row ->
            when {
                row.isJsonArray -> row.asJsonArray.map { primitive(it) }
                row.isJsonObject -> {
                    val obj = row.asJsonObject
                    if (columns.isNotEmpty()) {
                        columns.map { column ->
                            primitive(obj.get(column.key ?: column.header))
                        }
                    } else {
                        obj.entrySet().map { primitive(it.value) }
                    }
                }
                else -> listOf(primitive(row))
            }
        }
    }

    private fun parseSections(content: JsonObject): List<SectionSpec> {
        val array = content.array("sections") ?: return legacySections(content)
        return array.mapNotNull { element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            SectionSpec(
                heading = obj.string("heading", "title", "name"),
                level = (obj.int("level") ?: 1).coerceIn(1, 9),
                paragraphs = obj.strings("paragraphs", "text", "content"),
                bullets = obj.strings("bullets"),
                numbered = obj.strings("numbered"),
                table = obj.obj("table")?.let { table ->
                    TableSpec(
                        columns = table.strings("columns", "headers"),
                        rows = parseRows(
                            table.array("rows", "data"),
                            table.strings("columns", "headers").map { ColumnSpec(it) }
                        )
                    )
                },
                pageBreak = obj.bool("page_break", "pageBreak") ?: false
            )
        }
    }

    private fun legacySections(content: JsonObject): List<SectionSpec> {
        val paragraphs = content.strings("paragraphs")
        val bullets = content.strings("bullets")
        val numbered = content.strings("numbered")
        val tables = content.array("tables")
        if (paragraphs.isEmpty() && bullets.isEmpty() && numbered.isEmpty() && tables == null) {
            return emptyList()
        }
        val tableSpecs = tables?.mapNotNull { element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            TableSpec(
                columns = obj.strings("header", "columns"),
                rows = parseRows(
                    obj.array("cells", "rows"),
                    obj.strings("header", "columns").map { ColumnSpec(it) }
                )
            )
        }.orEmpty()
        return listOf(
            SectionSpec(
                heading = content.string("heading1"),
                level = 1,
                paragraphs = paragraphs,
                bullets = bullets,
                numbered = numbered,
                table = tableSpecs.firstOrNull()
            )
        )
    }

    private fun parseSlides(content: JsonObject): List<SlideSpec> {
        val array = content.array("slides") ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            SlideSpec(
                layout = obj.string("layout") ?: "bullets",
                title = obj.string("title", "heading") ?: "",
                subtitle = obj.string("subtitle"),
                bullets = obj.strings("bullets", "points"),
                notes = obj.string("notes")
            )
        }
    }

    private fun parseGenerate(content: JsonObject, root: JsonObject): GenerateSpec? {
        val element = content.get("generate") ?: root.get("generate")
        if (element != null && element.isJsonPrimitive) {
            return GenerateSpec(instructions = element.asString)
        }
        val obj = element?.takeIf { it.isJsonObject }?.asJsonObject
        if (obj == null) {
            val query = root.string("query", "goal", "description", "prompt")
            return query?.let {
                GenerateSpec(
                    instructions = it,
                    rowCount = root.int("row_count", "rowCount"),
                    slideCount = root.int("slide_count", "slideCount", "slides"),
                    sectionCount = root.int("section_count", "sectionCount")
                )
            }
        }
        return GenerateSpec(
            instructions = obj.string("instructions", "query", "prompt", "description")
                ?: root.string("query", "goal", "description").orEmpty(),
            rowCount = obj.int("row_count", "rowCount", "rows"),
            slideCount = obj.int("slide_count", "slideCount", "slides"),
            sectionCount = obj.int("section_count", "sectionCount", "sections")
        )
    }

    private fun parseRead(content: JsonObject, root: JsonObject): ReadSpec {
        val obj = content.obj("read") ?: root.obj("read")
        return ReadSpec(
            sheet = obj?.string("sheet", "sheet_name")
                ?: content.string("sheet", "sheet_name")
                ?: root.string("sheet", "sheet_name"),
            range = obj?.string("range") ?: root.string("range"),
            maxRows = (obj?.int("max_rows", "maxRows")
                ?: root.int("max_rows", "maxRows") ?: 100).coerceIn(1, 1000),
            slide = obj?.int("slide") ?: root.int("slide"),
            includeTables = obj?.bool("include_tables", "includeTables") ?: true
        )
    }

    private fun primitive(element: JsonElement?): Any? {
        if (element == null || element.isJsonNull) return null
        if (!element.isJsonPrimitive) return element.toString()
        val primitive = element.asJsonPrimitive
        return when {
            primitive.isBoolean -> primitive.asBoolean
            primitive.isNumber -> {
                val value = primitive.asDouble
                if (value % 1.0 == 0.0 && value >= Int.MIN_VALUE && value <= Int.MAX_VALUE) {
                    value.toInt()
                } else {
                    value
                }
            }
            else -> primitive.asString
        }
    }

    private fun JsonObject.string(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key ->
            get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotBlank() }
        }

    private fun JsonObject.int(vararg keys: String): Int? =
        keys.firstNotNullOfOrNull { key ->
            val element = get(key) ?: return@firstNotNullOfOrNull null
            if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) return@firstNotNullOfOrNull null
            runCatching { element.asInt }.getOrNull()
        }

    private fun JsonObject.bool(vararg keys: String): Boolean? =
        keys.firstNotNullOfOrNull { key ->
            val element = get(key) ?: return@firstNotNullOfOrNull null
            if (!element.isJsonPrimitive || !element.asJsonPrimitive.isBoolean) {
                return@firstNotNullOfOrNull null
            }
            element.asBoolean
        }

    private fun JsonObject.obj(vararg keys: String): JsonObject? =
        keys.firstNotNullOfOrNull { key ->
            get(key)?.takeIf { it.isJsonObject }?.asJsonObject
        }

    private fun JsonObject.array(vararg keys: String): JsonArray? =
        keys.firstNotNullOfOrNull { key ->
            get(key)?.takeIf { it.isJsonArray }?.asJsonArray
        }

    private fun JsonObject.strings(vararg keys: String): List<String> {
        val element = keys.firstNotNullOfOrNull { get(it) } ?: return emptyList()
        return when {
            element.isJsonArray -> element.asJsonArray.mapNotNull { item ->
                if (item.isJsonPrimitive) item.asString.takeIf { it.isNotBlank() } else null
            }
            element.isJsonPrimitive -> listOf(element.asString).filter { it.isNotBlank() }
            else -> emptyList()
        }
    }
}
