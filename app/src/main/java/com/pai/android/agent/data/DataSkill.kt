package com.pai.android.agent.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.pai.android.agent.Intent as AgentIntent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Локальные данные и документы: CSV, JSON, SQLite, PDF, XLSX.
 *
 * Работает только с файлами внутри каталогов приложения. SQLite открывается
 * в режиме read-only и разрешает только SELECT/WITH/PRAGMA/EXPLAIN.
 * Тяжёлый разбор выполняет доверенный Python-модуль data_tools.
 */
@Singleton
class DataSkill @Inject constructor(
    @ApplicationContext private val context: Context
) : Skill {

    override val name: String = "data"
    override val description: String =
        "Inspect and transform local data files inside the app workspace: CSV (info/read/query " +
            "with SQL over table `data`, write from rows), JSON (read by dotted key, write), SQLite " +
            "(schema and read-only SELECT/WITH/PRAGMA/EXPLAIN), PDF (text extraction, info, merge, " +
            "split, extract pages, rotate), and XLSX sheet reading. Never accesses files outside " +
            "the app directories. Large results are truncated; save derived data to the workspace " +
            "instead of pasting it into chat."

    private val gson = Gson()

    @Volatile
    private var pythonInited = false

    override fun canHandle(intent: AgentIntent, query: String, params: Map<String, Any>): Boolean {
        val command = (params["command"] ?: params["action"])?.toString()?.lowercase()
        return command == name || command in COMMANDS
    }

    override fun getToolSchema(): String = """
        {
          "type": "object",
          "properties": {
            "command": {
              "enum": ["csv_info", "csv_read", "csv_query", "csv_profile", "csv_anomalies", "csv_chart", "csv_write", "json_read", "json_write", "sqlite_schema", "sqlite_query", "pdf_read", "pdf_info", "pdf_merge", "pdf_extract_pages", "pdf_split", "pdf_rotate", "xlsx_read"],
              "description": "csv_query runs SQL with the CSV loaded as table `data`; csv_profile computes column stats; csv_anomalies finds IQR outliers; csv_chart writes an SVG. sqlite_query is read-only. PDF merge/split/extract/rotate write new files; pdf_read extracts text."
            },
            "path": {"type": "string", "description": "File path inside the app workspace."},
            "paths": {"type": "array", "items": {"type": "string"}, "description": "Input PDF paths for pdf_merge."},
            "output": {"type": "string", "description": "Output file for PDF/CSV chart operations, or output folder for pdf_split."},
            "degrees": {"type": "integer", "description": "Rotation degrees for pdf_rotate: 90, 180 or 270."},
            "x": {"type": "string", "description": "CSV chart X column, default first column."},
            "y": {"type": "string", "description": "CSV chart Y numeric column; default first numeric column."},
            "chart_type": {"type": "string", "enum": ["bar", "line"], "description": "CSV chart type, default bar."},
            "delimiter": {"type": "string", "description": "CSV delimiter, default auto-detect (, ; tab |)."},
            "limit": {"type": "integer", "description": "Max result rows, default 50, cap 200."},
            "offset": {"type": "integer", "description": "CSV data row offset, default 0."},
            "sql": {"type": "string", "description": "SELECT for csv_query or read-only SQL for sqlite_query."},
            "params": {"type": "array", "items": {}, "description": "SQL bind parameters."},
            "key": {"type": "string", "description": "Dotted JSON key path for json_read."},
            "data": {"type": "string", "description": "JSON value for json_write (object/array as a JSON string)."},
            "rows": {"type": "array", "items": {}, "description": "Rows (lists or objects) for csv_write."},
            "sheet": {"type": "string", "description": "XLSX sheet name; default first sheet."},
            "pages": {"type": "string", "description": "PDF pages: 1-3,5; default first 50."},
            "max_chars": {"type": "integer", "description": "Max extracted text characters, default 20000."},
            "max_rows": {"type": "integer", "description": "Max XLSX rows, default 50, cap 200."}
          },
          "required": ["command"]
        }
    """.trimIndent()

    override suspend fun execute(params: Map<String, Any>): SkillResult = withContext(Dispatchers.IO) {
        val command = (params["command"] ?: params["action"])
            ?.toString()?.trim()?.lowercase()
            ?: return@withContext SkillResult.Error("Укажите команду data")
        if (command == name || command !in COMMANDS) {
            return@withContext SkillResult.Error(
                "Неизвестная команда data: $command. Доступны: ${COMMANDS.joinToString()}"
            )
        }
        try {
            val request = buildRequest(command, params)
            val raw = runPython(gson.toJson(request))
            val root = JsonParser.parseString(raw).takeIf { it.isJsonObject }?.asJsonObject
                ?: return@withContext SkillResult.Error("data_tools вернул некорректный ответ")
            if (root.string("status") != "ok") {
                return@withContext SkillResult.Error(
                    "Ошибка data: ${root.string("error").ifBlank { "неизвестная" }}"
                )
            }
            formatResult(command, root, params)
        } catch (e: Exception) {
            SkillResult.Error("Ошибка data: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun buildRequest(command: String, params: Map<String, Any>): Map<String, Any> {
        val request = mutableMapOf<String, Any>("command" to command)
        when (command) {
            "csv_info", "csv_read", "csv_query", "csv_profile", "csv_anomalies" -> {
                request["path"] = existingFile(params).absolutePath
                stringParam(params, "delimiter")?.let { request["delimiter"] = it }
                intParam(params, "limit")?.let { request["limit"] = it }
                intParam(params, "offset")?.let { request["offset"] = it }
            }
            "csv_chart" -> {
                request["path"] = existingFile(params).absolutePath
                stringParam(params, "delimiter")?.let { request["delimiter"] = it }
                stringParam(params, "x")?.let { request["x"] = it }
                stringParam(params, "y")?.let { request["y"] = it }
                stringParam(params, "chart_type")?.let { request["chart_type"] = it }
                request["output"] = outputFile(params).absolutePath
            }
            "csv_write" -> {
                request["path"] = outputFile(params).absolutePath
                request["rows"] = params["rows"]
                    ?: throw IllegalArgumentException("Укажите rows для csv_write")
                stringParam(params, "delimiter")?.let { request["delimiter"] = it }
            }
            "json_read" -> {
                request["path"] = existingFile(params).absolutePath
                stringParam(params, "key")?.let { request["key"] = it }
                intParam(params, "max_chars")?.let { request["max_chars"] = it }
            }
            "json_write" -> {
                request["path"] = outputFile(params).absolutePath
                val data = params["data"] ?: params["json"]
                    ?: throw IllegalArgumentException("Укажите data для json_write")
                request["data"] = data
            }
            "sqlite_schema", "sqlite_query" -> {
                request["path"] = existingFile(params).absolutePath
                if (command == "sqlite_query") {
                    request["sql"] = stringParam(params, "sql")
                        ?: throw IllegalArgumentException("Укажите sql")
                    @Suppress("UNCHECKED_CAST")
                    (params["params"] as? List<Any>)?.let { request["params"] = it }
                    intParam(params, "limit")?.let { request["limit"] = it }
                }
            }
            "pdf_read" -> {
                request["path"] = existingFile(params).absolutePath
                stringParam(params, "pages")?.let { request["pages"] = it }
                intParam(params, "max_chars")?.let { request["max_chars"] = it }
            }
            "pdf_info" -> {
                request["path"] = existingFile(params).absolutePath
            }
            "pdf_merge" -> {
                val inputs = stringListParam(params, "paths")
                if (inputs.isEmpty()) {
                    throw IllegalArgumentException("Укажите paths — список PDF")
                }
                request["paths"] = inputs.map { path ->
                    existingFile(mapOf("path" to path)).absolutePath
                }
                request["output"] = outputFile(params).absolutePath
            }
            "pdf_extract_pages" -> {
                request["path"] = existingFile(params).absolutePath
                request["pages"] = stringParam(params, "pages")
                    ?: throw IllegalArgumentException("Укажите pages")
                request["output"] = outputFile(params).absolutePath
            }
            "pdf_split" -> {
                request["path"] = existingFile(params).absolutePath
                stringParam(params, "pages")?.let { request["pages"] = it }
                request["output"] = outputDirectory(params).absolutePath
            }
            "pdf_rotate" -> {
                request["path"] = existingFile(params).absolutePath
                stringParam(params, "pages")?.let { request["pages"] = it }
                request["degrees"] = intParam(params, "degrees")
                    ?: throw IllegalArgumentException("Укажите degrees: 90, 180 или 270")
                request["output"] = outputFile(params).absolutePath
            }
            "xlsx_read" -> {
                request["path"] = existingFile(params).absolutePath
                stringParam(params, "sheet")?.let { request["sheet"] = it }
                intParam(params, "max_rows")?.let { request["max_rows"] = it }
            }
        }
        if (command == "csv_query") {
            request["sql"] = stringParam(params, "sql")
                ?: throw IllegalArgumentException("Укажите sql")
            @Suppress("UNCHECKED_CAST")
            (params["params"] as? List<Any>)?.let { request["params"] = it }
        }
        return request
    }

    private fun formatResult(
        command: String,
        root: JsonObject,
        params: Map<String, Any>
    ): SkillResult {
        val data = mutableMapOf<String, Any>()
        val message = when (command) {
            "csv_info" -> {
                val columns = root.stringList("columns")
                val total = root.int("total_rows")
                data["columns"] = columns
                data["total_rows"] = total
                "📊 CSV: $total строк, ${columns.size} колонок\n" +
                    "Колонки: ${columns.joinToString(", ")}"
            }
            "csv_read" -> {
                val table = tableMessage(root)
                val columns = root.stringList("columns")
                data["columns"] = columns
                data["total_rows"] = root.int("total_rows")
                "📄 CSV (${root.int("total_rows")} строк):\n$table"
            }
            "csv_query" -> {
                data["columns"] = root.stringList("columns")
                "🔎 SQL по CSV:\n" + tableMessage(root)
            }
            "csv_profile" -> {
                val columns = root.getAsJsonArray("columns") ?: JsonArray()
                data["rows"] = root.int("rows")
                data["columns"] = columns.toString()
                buildString {
                    appendLine("📊 Профиль CSV: ${root.int("rows")} строк, ${columns.size()} колонок")
                    columns.forEach { element ->
                        val column = element.asJsonObject
                        append("• ${column.string("column")} [${column.string("type")}]: ")
                        append("null ${column.int("nulls")}, уникальных ${column.int("distinct")}")
                        if (column.string("type") == "number") {
                            append(
                                ", min ${column.get("min")}, max ${column.get("max")}, " +
                                    "mean ${column.get("mean")}"
                            )
                        }
                        appendLine()
                    }
                }.trim()
            }
            "csv_anomalies" -> {
                val findings = root.getAsJsonArray("findings") ?: JsonArray()
                data["findings"] = findings.toString()
                buildString {
                    appendLine("📊 Аномалии CSV: ${findings.size()}")
                    findings.take(20).forEach { element ->
                        val finding = element.asJsonObject
                        appendLine(
                            "• строка ${finding.int("row")}, ${finding.string("column")} = " +
                                "${finding.get("value")} (ожидалось ${finding.get("expected_range")})"
                        )
                    }
                    if (findings.size() == 0) append("Аномалий не найдено")
                }.trim()
            }
            "csv_chart" -> {
                data["path"] = root.string("path")
                data["points"] = root.int("points")
                "📈 График сохранён: ${root.string("path")} " +
                    "(${root.int("points")} точек, ${root.string("chart_type")})"
            }
            "csv_write", "json_write" -> {
                data["path"] = root.string("path")
                data["size"] = root.long("size")
                "✅ Сохранено: ${root.string("path")} (${root.long("size")} Б)"
            }
            "json_read" -> {
                val value = root.string("value")
                data["truncated"] = root.boolean("truncated")
                data["type"] = root.string("type")
                buildString {
                    appendLine("🧾 JSON (${root.string("type")}):")
                    append(value)
                    if (root.boolean("truncated")) appendLine().append("… вывод обрезан")
                }.trim()
            }
            "sqlite_schema" -> {
                val tables = root.getAsJsonArray("tables") ?: JsonArray()
                data["table_count"] = tables.size()
                buildString {
                    appendLine("🗄 SQLite: таблиц/представлений ${tables.size()}")
                    tables.forEach { element ->
                        val table = element.asJsonObject
                        appendLine("• ${table.string("name")}")
                        val columns = table.getAsJsonArray("columns") ?: JsonArray()
                        columns.forEach { columnElement ->
                            val column = columnElement.asJsonObject
                            appendLine(
                                "   ${column.string("name")} ${column.string("type")}" +
                                    if (column.boolean("pk")) " · PK" else ""
                            )
                        }
                    }
                }.trim()
            }
            "sqlite_query" -> {
                data["columns"] = root.stringList("columns")
                "🔎 SQLite:\n" + tableMessage(root)
            }
            "pdf_read" -> {
                val text = root.string("text")
                data["pages"] = root.getAsJsonArray("pages")?.toString().orEmpty()
                data["page_count"] = root.int("page_count")
                data["truncated"] = root.boolean("truncated")
                buildString {
                    appendLine(
                        "📕 PDF: страниц ${root.int("page_count")}, " +
                            "извлечено ${root.intList("pages").size}"
                    )
                    appendLine()
                    append(text.ifBlank { "(текст не найден — возможно, скан)" })
                    if (root.boolean("truncated")) appendLine().append("… текст обрезан")
                }.trim()
            }
            "pdf_info" -> {
                data["page_count"] = root.int("page_count")
                data["encrypted"] = root.boolean("encrypted")
                data["metadata"] = root.get("metadata")?.toString().orEmpty()
                "📕 PDF: страниц ${root.int("page_count")}" +
                    if (root.boolean("encrypted")) ", зашифрован" else ""
            }
            "pdf_merge" -> {
                data["path"] = root.string("path")
                data["page_count"] = root.int("page_count")
                data["size"] = root.long("size")
                "📕 PDF сохранён: ${root.string("path")} " +
                    "(${root.long("size")} Б, страниц ${root.int("page_count")})"
            }
            "pdf_extract_pages", "pdf_rotate" -> {
                data["path"] = root.string("path")
                data["pages"] = root.getAsJsonArray("pages")?.toString().orEmpty()
                data["size"] = root.long("size")
                "📕 PDF сохранён: ${root.string("path")} " +
                    "(${root.long("size")} Б, страниц ${root.intList("pages").size})"
            }
            "pdf_split" -> {
                data["path"] = root.string("path")
                val files = root.stringList("files")
                data["files"] = files
                "📕 PDF разбит на ${files.size} файлов в ${root.string("path")}:\n" +
                    files.joinToString("\n") { "• $it" }
            }
            "xlsx_read" -> {
                val sheets = root.stringList("sheets")
                data["sheet"] = root.string("sheet")
                data["sheets"] = sheets
                data["columns"] = root.stringList("columns")
                "📊 XLSX «${root.string("sheet")}» из [${sheets.joinToString(", ")}]\n" +
                    tableMessage(root)
            }
            else -> "Готово"
        }
        return SkillResult.Success(message, data, ResponseType.TEXT)
    }

    private fun tableMessage(root: JsonObject): String {
        val columns = root.stringList("columns")
        val rows = root.getAsJsonArray("rows") ?: JsonArray()
        if (columns.isEmpty()) return "(пустой результат)"
        val sb = StringBuilder()
        sb.appendLine(columns.joinToString(" | ") { it.take(40) })
        sb.appendLine(columns.joinToString(" | ") { "---" })
        var shown = 0
        rows.forEach { rowElement ->
            if (shown >= 40) return@forEach
            val row = rowElement.takeIf { it.isJsonArray }?.asJsonArray ?: return@forEach
            sb.appendLine(
                row.joinToString(" | ") { cell ->
                    cell.toString().removeSurrounding("\"").take(80)
                }
            )
            shown++
        }
        val total = root.int("total_rows")
        if (rows.size() > 40 || root.boolean("truncated")) {
            sb.append("… всего строк: $total (показаны первые ${minOf(40, rows.size())})")
        }
        return sb.toString().trimEnd()
    }

    private fun existingFile(params: Map<String, Any>): File {
        val raw = stringParam(params, "path")
            ?: stringParam(params, "file")
            ?: stringParam(params, "target")
            ?: throw IllegalArgumentException("Укажите path")
        if (raw.startsWith("content://")) {
            throw IllegalArgumentException("content:// не поддерживается; скопируйте файл в workspace")
        }
        val candidates = buildList {
            val direct = File(raw)
            if (direct.isAbsolute) add(direct)
            allowedRoots().forEach { root -> add(File(root, raw)) }
            workspaceRoots().forEach { root -> add(File(root, raw)) }
        }
        val file = candidates.firstOrNull { it.isFile }
            ?: throw IllegalArgumentException("Файл не найден: $raw")
        ensureAllowed(file)
        return file
    }

    private fun outputFile(params: Map<String, Any>): File {
        val raw = stringParam(params, "output")
            ?: stringParam(params, "path")
            ?: stringParam(params, "file")
            ?: stringParam(params, "target")
            ?: throw IllegalArgumentException("Укажите path или output")
        val requested = File(raw)
        val file = if (requested.isAbsolute) {
            requested
        } else {
            File(primaryWorkspace(), raw)
        }
        val canonical = file.canonicalFile
        val allowed = workspaceRoots().any { canonical.startsWith(it.canonicalFile) }
        if (!allowed) {
            throw IllegalArgumentException("Запись разрешена только в workspace")
        }
        canonical.parentFile?.mkdirs()
        return canonical
    }

    private fun ensureAllowed(file: File) {
        val canonical = file.canonicalFile
        if (allowedRoots().none { canonical.startsWith(it.canonicalFile) }) {
            throw IllegalArgumentException("Файл вне каталогов приложения: ${file.path}")
        }
    }

    private fun allowedRoots(): List<File> = buildList {
        add(context.filesDir)
        context.getExternalFilesDir(null)?.let { add(it) }
        context.cacheDir?.let { add(it) }
    }.distinct()

    private fun workspaceRoots(): List<File> = buildList {
        add(File(context.filesDir, "workspace"))
        context.getExternalFilesDir(null)?.let { add(File(it, "workspace")) }
    }

    private fun primaryWorkspace(): File =
        workspaceRoots().firstOrNull { it.isDirectory }
            ?: workspaceRoots().first().apply { mkdirs() }

    @Synchronized
    private fun initPython() {
        if (pythonInited) return
        if (!com.chaquo.python.Python.isStarted()) {
            com.chaquo.python.Python.start(
                com.chaquo.python.android.AndroidPlatform(context)
            )
        }
        com.chaquo.python.Python.getInstance().getModule("data_tools")
        pythonInited = true
    }

    private fun runPython(json: String): String {
        initPython()
        return com.chaquo.python.Python.getInstance()
            .getModule("data_tools")
            .callAttr("run_command", json)
            .toString()
    }

    private fun outputDirectory(params: Map<String, Any>): File {
        val raw = stringParam(params, "output")
            ?: stringParam(params, "folder")
            ?: throw IllegalArgumentException("Укажите output — папку для страниц")
        val requested = File(raw)
        val dir = if (requested.isAbsolute) requested else File(primaryWorkspace(), raw)
        val canonical = dir.canonicalFile
        val allowed = workspaceRoots().any { canonical.startsWith(it.canonicalFile) }
        if (!allowed) {
            throw IllegalArgumentException("Запись разрешена только в workspace")
        }
        canonical.mkdirs()
        return canonical
    }

    private fun stringListParam(params: Map<String, Any>, key: String): List<String> {
        val raw = params[key] ?: return emptyList()
        val values = when (raw) {
            is List<*> -> raw.mapNotNull { it?.toString()?.trim() }
            else -> raw.toString().split(',', ';').map { it.trim() }
        }
        return values.filter { it.isNotBlank() }
    }

    private fun stringParam(params: Map<String, Any>, key: String): String? =
        params[key]?.toString()?.trim()?.takeIf { it.isNotBlank() }

    private fun intParam(params: Map<String, Any>, key: String): Int? = when (val value = params[key]) {
        is Number -> value.toInt()
        is String -> value.toIntOrNull()
        else -> null
    }

    private fun JsonObject.string(key: String): String =
        get(key)?.takeIf { !it.isJsonNull }?.asString ?: ""

    private fun JsonObject.int(key: String): Int =
        get(key)?.takeIf { !it.isJsonNull }?.asInt ?: 0

    private fun JsonObject.long(key: String): Long =
        get(key)?.takeIf { !it.isJsonNull }?.asLong ?: 0L

    private fun JsonObject.boolean(key: String): Boolean =
        get(key)?.takeIf { !it.isJsonNull }?.asBoolean ?: false

    private fun JsonObject.stringList(key: String): List<String> =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapNotNull { it.takeIf { value -> !value.isJsonNull }?.asString }
            ?: emptyList()

    private fun JsonObject.intList(key: String): List<Int> =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapNotNull { it.takeIf { value -> !value.isJsonNull }?.asInt }
            ?: emptyList()

    companion object {
        private val COMMANDS = setOf(
            "csv_info", "csv_read", "csv_query", "csv_profile", "csv_anomalies",
            "csv_chart", "csv_write",
            "json_read", "json_write", "sqlite_schema", "sqlite_query",
            "pdf_read", "pdf_info", "pdf_merge", "pdf_extract_pages",
            "pdf_split", "pdf_rotate", "xlsx_read"
        )
    }
}
