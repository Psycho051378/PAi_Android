package com.pai.android.agent.skills

import android.content.Context
import com.pai.android.agent.Intent as AgentIntent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.agent.skills.office.DocumentSpec
import com.pai.android.agent.skills.office.DocumentSpecCodec
import com.pai.android.agent.skills.office.GenerateSpec
import com.pai.android.agent.skills.office.OfficeContentPlanner
import com.pai.android.agent.skills.office.ReadSpec
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Office-навык: принимает типизированный DocumentSpec, детерминированно
 * рендерит Word/Excel/PPTX и перечитывает файл для проверки.
 *
 * Понимание запроса (формат, структура, количество строк/слайдов) делает
 * планировщик или OfficeContentPlanner, а не поиск слов внутри навыка.
 */
@Singleton
class OfficeSkill @Inject constructor(
    @ApplicationContext private val context: Context,
    private val contentPlanner: OfficeContentPlanner
) : Skill {

    override val name: String = "office"
    override val description: String =
        "Создание/чтение/дополнение Word (.docx), Excel (.xlsx), PowerPoint (.pptx) " +
            "по типизированной спецификации DocumentSpec"

    companion object {
        @Volatile var enabled: Boolean = true
        private var pythonInited = false
        private const val MAX_SLIDES = 30
    }

    private data class SlideContent(
        val title: String,
        val subtitle: String,
        val bullets: List<String>
    )

    override fun canHandle(intent: AgentIntent, query: String, params: Map<String, Any>): Boolean {
        if (!enabled) return false
        if (intent == AgentIntent.TOOL_OPERATION && params["command"] == name) return true
        val lower = query.lowercase()
        return lower.contains("документ") || lower.contains("word") ||
            lower.contains("таблиц") || lower.contains("презентац") || lower.contains("pptx") ||
            lower.contains("docx") || lower.contains("xlsx") || lower.contains("excel") ||
            lower.contains("powerpoint")
    }

    override fun getToolSchema(): String = """
        {
          "type": "object",
          "properties": {
            "document": {
              "type": "object",
              "required": ["operation", "format"],
              "properties": {
                "operation": {"enum": ["create", "read", "append", "edit"]},
                "format": {"enum": ["xlsx", "docx", "pptx"]},
                "path": {"type": "string"},
                "title": {"type": "string"},
                "replace": {"type": "boolean"},
                "content": {
                  "type": "object",
                  "properties": {
                    "generate": {
                      "type": "object",
                      "properties": {
                        "instructions": {"type": "string"},
                        "row_count": {"type": "integer"},
                        "slide_count": {"type": "integer"}
                      }
                    },
                    "sheets": {
                      "type": "array",
                      "items": {
                        "type": "object",
                        "properties": {
                          "name": {"type": "string"},
                          "columns": {"type": "array", "items": {"type": "string"}},
                          "row_count": {"type": "integer"},
                          "rows": {"type": "array", "items": {"type": "array"}}
                        }
                      }
                    },
                    "sections": {
                      "type": "array",
                      "items": {
                        "type": "object",
                        "properties": {
                          "heading": {"type": "string"},
                          "level": {"type": "integer"},
                          "paragraphs": {"type": "array", "items": {"type": "string"}},
                          "bullets": {"type": "array", "items": {"type": "string"}},
                          "table": {"type": "object"}
                        }
                      }
                    },
                    "slides": {
                      "type": "array",
                      "items": {
                        "type": "object",
                        "properties": {
                          "layout": {"type": "string"},
                          "title": {"type": "string"},
                          "subtitle": {"type": "string"},
                          "bullets": {"type": "array", "items": {"type": "string"}}
                        }
                      }
                    },
                    "read": {
                      "type": "object",
                      "properties": {
                        "sheet": {"type": "string"},
                        "range": {"type": "string"},
                        "max_rows": {"type": "integer"},
                        "slide": {"type": "integer"}
                      }
                    }
                  }
                }
              }
            }
          },
          "required": ["document"]
        }
    """.trimIndent()

    override suspend fun execute(params: Map<String, Any>): SkillResult = withContext(Dispatchers.IO) {
        try {
            val query = firstString(params, "query", "q", "raw_query", "description", "goal", "prompt")
            val rawDocument = params["document"] ?: params["spec"]
            val hasLegacyInput = query != null ||
                params["action"] != null || params["operation"] != null ||
                params["path"] != null || params["output_path"] != null
            if (rawDocument == null && !hasLegacyInput) {
                return@withContext SkillResult.Success(
                    message = "Office: передайте DocumentSpec (формат, операция, content) " +
                        "или запрос на создание/чтение документа.",
                    responseType = ResponseType.TEXT
                )
            }

            var spec = if (rawDocument != null) {
                DocumentSpecCodec.parse(rawDocument)
                    ?: return@withContext SkillResult.Error("Некорректный DocumentSpec")
            } else {
                legacySpec(params, query)
            }

            val instructions = query
                ?: spec.content.generate?.instructions
                ?: firstString(params, "instructions")
                ?: ""

            if (spec.operation != "read" && needsContent(spec)) {
                spec = if (rawDocument == null) {
                    val planQuery = buildString {
                        append(instructions)
                        spec.content.generate?.rowCount?.let {
                            appendLine()
                            append("Требуемое количество строк данных: $it.")
                        }
                        spec.content.generate?.slideCount?.let {
                            appendLine()
                            append("Требуемое количество слайдов: $it.")
                        }
                    }.trim()
                    val planned = contentPlanner.plan(
                        query = planQuery,
                        formatHint = spec.format,
                        pathHint = spec.path,
                        locale = spec.locale
                    )
                    planned.copy(
                        operation = spec.operation,
                        path = planned.path ?: spec.path
                    )
                } else {
                    contentPlanner.fill(spec, instructions)
                }
            }

            spec = spec.copy(path = resolveSpecPath(spec))
            DocumentSpecCodec.validate(spec)?.let {
                return@withContext SkillResult.Error("Office: $it")
            }

            if (spec.format == "pptx") {
                executePptx(spec)
            } else {
                executeDocument(spec)
            }
        } catch (e: Exception) {
            SkillResult.Error("Office ошибка: ${e.message ?: "Неизвестная"}")
        }
    }

    /** Легаси-вызовы (чат/старый планировщик) превращаем в DocumentSpec. */
    private fun legacySpec(params: Map<String, Any>, query: String?): DocumentSpec {
        val action = firstString(params, "action", "operation")?.lowercase().orEmpty()
        val lower = query.orEmpty().lowercase()
        val operation = when {
            action.contains("read") || action.contains("open") ||
                lower.contains("прочитай") || lower.contains("открой") ||
                lower.startsWith("read") -> "read"
            action.contains("append") || action.contains("add") -> "append"
            action.contains("edit") || action.contains("update") -> "edit"
            else -> "create"
        }
        val format = when {
            action.startsWith("excel") || action.startsWith("xlsx") -> "xlsx"
            action.startsWith("word") || action.startsWith("docx") -> "docx"
            action.startsWith("pptx") || action.startsWith("powerpoint") -> "pptx"
            else -> {
                val inferred = OfficeRequests.inferAction(query.orEmpty())
                when {
                    inferred.startsWith("excel") -> "xlsx"
                    inferred.startsWith("pptx") -> "pptx"
                    else -> "docx"
                }
            }
        }
        val path = firstString(params, "path", "output_path", "file_path", "filename")
        val rowCount = firstInt(params, "row_count", "rowCount", "rows")
        val slideCount = firstInt(params, "slide_count", "slideCount", "slides")
        val read = ReadSpec(
            sheet = firstString(params, "sheet", "sheet_name"),
            range = firstString(params, "range"),
            maxRows = firstInt(params, "max_rows", "maxRows") ?: 100,
            slide = firstInt(params, "slide"),
            includeTables = true
        )
        val content = if (operation == "read") {
            com.pai.android.agent.skills.office.DocumentContent(read = read)
        } else {
            com.pai.android.agent.skills.office.DocumentContent(
                generate = GenerateSpec(
                    instructions = query.orEmpty(),
                    rowCount = rowCount,
                    slideCount = slideCount
                )
            )
        }
        return DocumentSpec(
            operation = operation,
            format = format,
            path = path,
            title = firstString(params, "title"),
            content = content
        )
    }

    private fun needsContent(spec: DocumentSpec): Boolean = when (spec.format) {
        "xlsx" -> spec.content.sheets.isEmpty() || spec.content.sheets.any { sheet ->
            val expected = sheet.rowCount ?: spec.content.generate?.rowCount
            sheet.rows.isEmpty() || (expected != null && sheet.rows.size != expected)
        }
        "docx" -> spec.content.sections.isEmpty()
        "pptx" -> {
            val expected = spec.content.generate?.slideCount
            spec.content.slides.isEmpty() ||
                (expected != null && spec.content.slides.size != expected)
        }
        else -> false
    }

    private fun resolveSpecPath(spec: DocumentSpec): String {
        val raw = spec.path?.trim()?.takeIf { it.isNotBlank() }
        if (raw != null && (raw.contains('{') || raw.contains('}'))) {
            throw IllegalArgumentException("Путь не разрешён: $raw")
        }
        if (spec.operation == "read" && raw == null) {
            throw IllegalArgumentException("Для чтения нужен path")
        }

        val extension = when (spec.format) {
            "xlsx" -> "xlsx"
            "docx" -> "docx"
            "pptx" -> "pptx"
            else -> "bin"
        }
        if (raw == null) {
            val publicDir = File(
                android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOCUMENTS
                ),
                "Office"
            )
            val targetDir = if (publicDir.exists() || publicDir.mkdirs()) {
                publicDir
            } else {
                val external = context.getExternalFilesDir(null) ?: context.filesDir
                File(external, "workspace").apply { mkdirs() }
            }
            val base = safeFileBase(spec.title ?: defaultBase(spec.format))
            return File(targetDir, "${base}_${System.currentTimeMillis() / 1000}.$extension").absolutePath
        }

        var file = File(raw)
        if (!file.isAbsolute) {
            val external = context.getExternalFilesDir(null) ?: context.filesDir
            file = File(
                File(external, "workspace"),
                OfficeRequests.sanitizeRelativePath(raw)
            )
        }
        if (spec.operation != "read") {
            file.parentFile?.mkdirs()
            if (!file.name.lowercase().endsWith(".$extension")) {
                val base = if (file.extension.isBlank()) {
                    file.name
                } else {
                    file.name.substringBeforeLast('.', file.name)
                }
                file = File(file.parentFile, "$base.$extension")
            }
        }
        return file.absolutePath
    }

    private fun defaultBase(format: String): String = when (format) {
        "xlsx" -> "Spreadsheet"
        "pptx" -> "Presentation"
        else -> "Document"
    }

    private fun safeFileBase(value: String): String {
        val cleaned = value.replace(Regex("""[^\p{L}\p{N}_\- ]+"""), " ")
            .trim()
            .replace(Regex("""\s+"""), "_")
            .take(48)
        return cleaned.ifBlank { "Document" }
    }

    // ─────────────────────── xlsx / docx ───────────────────────

    private fun executeDocument(spec: DocumentSpec): SkillResult {
        val command = JSONObject().put("action", "document").put(
            "data",
            JSONObject().put("document", JSONObject(DocumentSpecCodec.toJson(spec)))
        )
        val parsed = JSONObject(runPython(command.toString()))
        if (parsed.optString("status") != "ok") {
            return SkillResult.Error("❌ ${parsed.optString("error", "Ошибка рендеринга")}")
        }
        val path = parsed.optString("path", spec.path.orEmpty())
        val description = parsed.optString("description", "Документ готов")
        val preview = parsed.optString("preview", "")
        val verified = parsed.optBoolean("verified", false)
        if (spec.operation != "read" && !verified) {
            return SkillResult.Error(
                "❌ Документ записан, но проверка структуры не прошла: " +
                    (parsed.optString("error").takeIf { it.isNotBlank() } ?: "не совпало число строк или разделов")
            )
        }
        val data = mutableMapOf<String, Any>(
            "path" to path,
            "format" to spec.format,
            "operation" to spec.operation,
            "verified" to verified,
            "output" to parsed.toString()
        )
        parsed.optJSONObject("metrics")?.let { metrics ->
            metrics.keys().forEach { key ->
                when (val value = metrics.opt(key)) {
                    is Number, is Boolean, is String -> data[key] = value
                }
            }
        }
        val message = buildString {
            append("✅ ").append(description)
            if (preview.isNotBlank()) appendLine().appendLine().append(preview)
            if (path.isNotBlank()) appendLine().appendLine().append("📁 ").append(path)
        }
        return SkillResult.Success(message = message, data = data, responseType = ResponseType.TEXT)
    }

    // ─────────────────────── pptx ───────────────────────

    private fun executePptx(spec: DocumentSpec): SkillResult {
        if (spec.operation == "read") {
            val command = JSONObject().put("action", "pptx_read").put(
                "data",
                JSONObject(DocumentSpecCodec.toJson(spec))
            )
            val parsed = JSONObject(runPython(command.toString()))
            if (parsed.optString("status") != "ok") {
                return SkillResult.Error("❌ ${parsed.optString("error", "Ошибка чтения PPTX")}")
            }
            val path = parsed.optString("path", spec.path.orEmpty())
            val preview = parsed.optString("preview", "")
            val metrics = parsed.optJSONObject("metrics")
            val slideCount = metrics?.optInt("slides") ?: 0
            return SkillResult.Success(
                message = buildString {
                    append("✅ Прочитано слайдов: $slideCount")
                    if (preview.isNotBlank()) appendLine().appendLine().append(preview)
                    if (path.isNotBlank()) appendLine().appendLine().append("📁 ").append(path)
                },
                data = mapOf(
                    "path" to path,
                    "format" to "pptx",
                    "operation" to "read",
                    "slides" to slideCount,
                    "output" to parsed.toString()
                ),
                responseType = ResponseType.TEXT
            )
        }

        val path = spec.path
            ?: return SkillResult.Error("Office: не указан путь для PPTX")
        val additions = spec.content.slides.map {
            SlideContent(
                title = it.title.ifBlank { "Слайд" },
                subtitle = it.subtitle.orEmpty(),
                bullets = it.bullets
            )
        }
        val existing = when (spec.operation) {
            "append", "edit" -> if (File(path).isFile) readPptxSlides(path) else emptyList()
            else -> emptyList()
        }
        val slides = when (spec.operation) {
            "append" -> existing + additions
            "edit" -> if (additions.isNotEmpty()) additions else existing
            else -> additions
        }.take(MAX_SLIDES)
        if (slides.isEmpty()) {
            return SkillResult.Error("Office: нет слайдов для записи")
        }
        if (!createPptxFromSlides(path, slides)) {
            return SkillResult.Error("Office: не удалось создать PPTX")
        }
        val count = pptxSlideCount(path)
        val verified = count == slides.size
        if (!verified) {
            return SkillResult.Error(
                "❌ PPTX записан, но проверка не прошла: ожидалось ${slides.size} слайдов, найдено $count"
            )
        }
        val preview = slides.mapIndexed { index, slide ->
            "${index + 1}. ${slide.title}"
        }.joinToString("\n")
        return SkillResult.Success(
            message = buildString {
                append("✅ Presentation with ${slides.size} slide(s)")
                appendLine().appendLine().append(preview)
                appendLine().appendLine().append("📁 ").append(path)
            },
            data = mapOf(
                "path" to path,
                "format" to "pptx",
                "operation" to spec.operation,
                "verified" to verified,
                "slides" to count
            ),
            responseType = ResponseType.TEXT
        )
    }

    private fun readPptxSlides(path: String): List<SlideContent> {
        val entries = mutableMapOf<String, ByteArray>()
        runCatching {
            ZipInputStream(FileInputStream(path)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    entries[entry.name] = zis.readBytes()
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }.getOrElse { return emptyList() }

        val slideNames = entries.keys
            .filter { it.matches(Regex("""ppt/slides/slide\d+\.xml""")) }
            .sortedBy { it.substringAfter("slide").substringBefore(".").toIntOrNull() ?: 0 }
        return slideNames.mapNotNull { name ->
            val xml = String(entries[name] ?: return@mapNotNull null, Charsets.UTF_8)
            val values = Regex("""<a:t[^>]*>(.*?)</a:t>""", RegexOption.DOT_MATCHES_ALL)
                .findAll(xml)
                .map { escapeXmlText(it.groupValues[1]).trim() }
                .filter { it.isNotEmpty() }
                .toList()
            if (values.isEmpty()) return@mapNotNull null
            SlideContent(
                title = values.first(),
                subtitle = values.getOrNull(1)?.takeIf { it != values.first() }.orEmpty(),
                bullets = values.drop(2)
            )
        }
    }

    private fun pptxSlideCount(path: String): Int = runCatching {
        ZipInputStream(FileInputStream(path)).use { zis ->
            var count = 0
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name.matches(Regex("""ppt/slides/slide\d+\.xml"""))) count++
                zis.closeEntry()
                entry = zis.nextEntry
            }
            count
        }
    }.getOrDefault(0)

    private fun escapeXmlText(value: String): String = value
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")

    private fun createPptxFromSlides(path: String, slides: List<SlideContent>): Boolean {
        val templateFile = File(context.cacheDir, "pptx_template.pptx")
        if (!templateFile.exists()) {
            runCatching {
                context.assets.open("python/pptx_template.pptx").use { input ->
                    templateFile.outputStream().use { output -> input.copyTo(output) }
                }
            }.onFailure {
                println("OfficeSkill: cannot extract template: ${it.message}")
                return false
            }
        }

        return try {
            val entries = mutableMapOf<String, ByteArray>()
            ZipInputStream(FileInputStream(templateFile)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    entries[entry.name] = zis.readBytes()
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            val templateSlideNames = entries.keys
                .filter { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") && !it.contains("rels") }
                .sorted()
            if (templateSlideNames.isEmpty()) return false

            val bgColors = arrayOf("0D0D2B", "1A1A3E", "0D1B2A", "1B0D2A", "0D2A1B", "2A1B0D", "1A2A0D")
            val titleColors = arrayOf("00D4FF", "00FF88", "FF6B6B", "FFD700", "00E5FF", "FF69B4", "7B68EE")
            fun esc(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

            for (i in slides.indices) {
                val srcSlide = templateSlideNames[i % templateSlideNames.size]
                val dstName = "ppt/slides/slide${i + 1}.xml"
                var xml = String(entries[srcSlide] ?: continue, Charsets.UTF_8)
                val content = slides[i]
                val bgColor = bgColors[i % bgColors.size]
                val titleColor = titleColors[i % titleColors.size]
                val bgTag = "<p:bg><a:solidFill><a:srgbClr val=\"$bgColor\"/></a:solidFill></p:bg>"
                xml = xml.replace("<p:cSld>", "<p:cSld>$bgTag")

                val titleRun = "<a:r><a:rPr sz=\"4400\" b=\"1\"><a:solidFill><a:srgbClr val=\"$titleColor\"/></a:solidFill></a:rPr><a:t>${esc(content.title)}</a:t></a:r>"
                val subRun = if (content.subtitle.isNotBlank()) {
                    "<a:r><a:rPr sz=\"2400\" b=\"0\"><a:solidFill><a:srgbClr val=\"88CCFF\"/></a:solidFill></a:rPr><a:t>${esc(content.subtitle)}</a:t></a:r>"
                } else null
                val bulletRuns = content.bullets.filter { it.isNotBlank() }.take(4).map { bullet ->
                    "<a:r><a:rPr sz=\"1800\" b=\"0\"><a:solidFill><a:srgbClr val=\"D0D0D0\"/></a:solidFill></a:rPr><a:t>${esc(bullet)}</a:t></a:r>"
                }

                val allReps = mutableListOf<String?>()
                allReps.add(titleRun)
                allReps.add(subRun)
                allReps.addAll(bulletRuns)
                val runMatches = Regex("<a:r>.*?</a:r>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(xml)
                    .toList()
                val replacements = mutableListOf<Pair<IntRange, String>>()
                for (ri in 0 until minOf(allReps.size, runMatches.size)) {
                    allReps[ri]?.let { replacements.add(runMatches[ri].range to it) }
                }
                for ((range, replacement) in replacements.reversed()) {
                    xml = xml.substring(0, range.first) + replacement + xml.substring(range.last + 1)
                }
                entries[dstName] = xml.toByteArray(Charsets.UTF_8)

                val relsName = "ppt/slides/_rels/slide${i + 1}.xml.rels"
                if (relsName !in entries) {
                    val sourceRels = "ppt/slides/_rels/" + templateSlideNames[i % templateSlideNames.size]
                        .substringAfterLast("/").replace(".xml", ".xml.rels")
                    entries[relsName] = entries[sourceRels]
                        ?: (
                            "<?xml version='1.0' encoding='UTF-8' standalone='yes'?>" +
                                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                                "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/>" +
                                "</Relationships>"
                            ).toByteArray(Charsets.UTF_8)
                }
            }

            val toRemove = entries.keys.filter { key ->
                key.startsWith("ppt/slides/") &&
                    (Regex("""slide(\d+)""").find(key)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0) > slides.size
            }
            toRemove.forEach(entries::remove)

            val presXml = String(entries["ppt/presentation.xml"] ?: return false, Charsets.UTF_8)
            val slds = buildString {
                append("<p:sldIdLst>")
                for (i in slides.indices) {
                    append("<p:sldId id=\"${i + 1}\" r:id=\"rId${i + 7}\"/>")
                }
                append("</p:sldIdLst>")
            }
            entries["ppt/presentation.xml"] = presXml.replace(
                Regex("<p:sldIdLst>.*?</p:sldIdLst>", RegexOption.DOT_MATCHES_ALL),
                slds
            ).toByteArray(Charsets.UTF_8)

            val contentTypeXml = String(entries["[Content_Types].xml"] ?: return false, Charsets.UTF_8)
            val contentTypeClean = contentTypeXml.replace(
                Regex("""<Override PartName="/ppt/slides/slide\d+\.xml" ContentType="[^"]+"/>"""),
                ""
            ).trim()
            val contentTypeAdd = buildString {
                for (i in 1..slides.size) {
                    append("<Override PartName=\"/ppt/slides/slide$i.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>")
                }
            }
            entries["[Content_Types].xml"] = contentTypeClean
                .replace("</Types>", contentTypeAdd + "</Types>")
                .toByteArray(Charsets.UTF_8)

            val presentationRels = String(
                entries["ppt/_rels/presentation.xml.rels"] ?: return false,
                Charsets.UTF_8
            )
            val relsClean = presentationRels.replace(
                Regex("""<Relationship Id="rId\d+" Type="[^"]*/slide" Target="[^"]*"/>"""),
                ""
            )
            val relsAdd = buildString {
                for (i in slides.indices) {
                    append("<Relationship Id=\"rId${i + 7}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide${i + 1}.xml\"/>")
                }
            }
            entries["ppt/_rels/presentation.xml.rels"] = relsClean
                .replace("</Relationships>", relsAdd + "</Relationships>")
                .toByteArray(Charsets.UTF_8)

            val orderedNames = mutableListOf("[Content_Types].xml")
            orderedNames.addAll(entries.keys.filter { it != "[Content_Types].xml" }.sorted())
            ZipOutputStream(FileOutputStream(path)).use { zos ->
                for (name in orderedNames) {
                    val bytes = entries[name] ?: continue
                    val entry = ZipEntry(name)
                    entry.method = ZipEntry.STORED
                    entry.size = bytes.size.toLong()
                    entry.crc = java.util.zip.CRC32().let { crc ->
                        crc.update(bytes)
                        crc.value
                    }
                    zos.putNextEntry(entry)
                    zos.write(bytes)
                    zos.closeEntry()
                }
            }
            true
        } catch (e: Exception) {
            println("OfficeSkill: PPTX error: ${e.message}")
            false
        }
    }

    // ─────────────────────── python bridge ───────────────────────

    private fun initPython() {
        try {
            if (!com.chaquo.python.Python.isStarted()) {
                com.chaquo.python.Python.start(com.chaquo.python.android.AndroidPlatform(context))
            }
            // Импортируем упакованный Chaquopy модуль, а не копию в assets:
            // иначе легко получить устаревший скрипт.
            com.chaquo.python.Python.getInstance().getModule("office_tools")
            pythonInited = true
        } catch (e: Exception) {
            println("OfficeSkill: init error: ${e.message}")
            pythonInited = false
            throw e
        }
    }

    private fun runPython(jsonArg: String): String {
        if (!pythonInited) initPython()
        return try {
            com.chaquo.python.Python.getInstance()
                .getModule("office_tools")
                .callAttr("run_command", jsonArg)
                .toString()
        } catch (e: Exception) {
            val message = e.message?.replace("\"", "\\\"") ?: "Unknown"
            """{"status":"error","error":"$message"}"""
        }
    }

    private fun firstString(params: Map<String, Any>, vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key ->
            params[key]?.toString()?.trim()?.takeIf { it.isNotBlank() }
        }

    private fun firstInt(params: Map<String, Any>, vararg keys: String): Int? =
        keys.firstNotNullOfOrNull { key ->
            when (val value = params[key]) {
                is Number -> value.toInt()
                else -> value?.toString()?.trim()?.toIntOrNull()
            }
        }
}
