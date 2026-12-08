package com.pai.android.agent.research

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.pai.android.agent.SkillResult
import com.pai.android.agent.skills.OfficeSkill
import com.pai.android.agent.skills.office.DocumentContent
import com.pai.android.agent.skills.office.ColumnSpec
import com.pai.android.agent.skills.office.DocumentSpec
import com.pai.android.agent.skills.office.SectionSpec
import com.pai.android.agent.skills.office.SheetSpec
import com.pai.android.agent.skills.office.SlideSpec
import com.pai.android.agent.skills.office.TableSpec
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Рендерит канонический ReportDocument в Markdown, self-contained HTML,
 * DOCX/PPTX (через типизированный Office-движок) и PDF (Android PdfDocument).
 */
@Singleton
class ReportRenderer @Inject constructor(
    private val repository: ResearchRepository,
    private val officeSkill: OfficeSkill
) {
    data class Result(
        val reports: Map<String, String>,
        val errors: List<String>
    )

    data class NumberedSource(val number: Int, val source: ResearchSource)

    suspend fun renderAll(session: ResearchSession): Result {
        val report = session.report ?: return Result(emptyMap(), listOf("Нет текста отчёта"))
        val sources = session.sources.mapIndexed { index, source ->
            NumberedSource(index + 1, source)
        }
        val formats = session.brief.formats.map { it.lowercase() }.distinct()
        val reports = linkedMapOf<String, String>()
        val errors = mutableListOf<String>()

        if ("md" in formats || "markdown" in formats) {
            val path = repository.saveReportText(
                session.id,
                "md",
                renderMarkdown(report, sources)
            )
            reports["md"] = path
        }
        if ("html" in formats || "htm" in formats) {
            val path = repository.saveReportText(
                session.id,
                "html",
                renderHtml(report, sources)
            )
            reports["html"] = path
        }
        if ("docx" in formats || "doc" in formats) {
            val docx = renderDocx(session, report, sources)
            if (docx != null) reports["docx"] = docx else errors += "DOCX: не удалось создать файл"
        }
        if ("pptx" in formats) {
            val pptx = renderPptx(session, report, sources)
            if (pptx != null) reports["pptx"] = pptx else errors += "PPTX: не удалось создать файл"
        }
        if ("pdf" in formats) {
            val pdf = renderPdf(session, report, sources)
            if (pdf != null) reports["pdf"] = pdf else errors += "PDF: не удалось создать файл"
        }
        if ("xlsx" in formats) {
            val xlsx = renderXlsx(session, report, sources)
            if (xlsx != null) reports["xlsx"] = xlsx else errors += "XLSX: не удалось создать файл"
        }
        return Result(reports, errors)
    }

    // ─────────────────────── Markdown ───────────────────────

    fun renderMarkdown(report: ReportDocument, sources: List<NumberedSource>): String = buildString {
        appendLine("# ${report.title}")
        if (report.subtitle.isNotBlank()) appendLine().appendLine("*${report.subtitle}*")
        appendLine()
        if (report.executiveSummary.isNotBlank()) {
            appendLine("## Краткое резюме")
            appendLine()
            appendLine(report.executiveSummary)
            appendLine()
        }
        if (report.methodology.isNotBlank()) {
            appendLine("## Методология")
            appendLine()
            appendLine(report.methodology)
            appendLine()
        }
        report.sections.forEach { section ->
            appendLine("## ${section.heading}")
            appendLine()
            section.blocks.forEach { block ->
                when (block.type) {
                    "bullets" -> block.items.forEach { item ->
                        appendLine("- ${item}${citations(block.citations)}")
                    }
                    "table" -> {
                        if (block.columns.isNotEmpty()) {
                            appendLine("| ${block.columns.joinToString(" | ")} |")
                            appendLine("|${block.columns.joinToString("|") { "---" }}|")
                            block.rows.forEach { row ->
                                appendLine("| ${row.joinToString(" | ")} |")
                            }
                        }
                    }
                    "quote" -> {
                        appendLine("> ${block.text}${citations(block.citations)}")
                    }
                    "callout" -> {
                        appendLine("> **Важно:** ${block.text}${citations(block.citations)}")
                    }
                    else -> appendLine("${block.text}${citations(block.citations)}")
                }
                appendLine()
            }
        }
        if (report.contradictions.isNotBlank()) {
            appendLine("## Противоречия")
            appendLine()
            appendLine(report.contradictions)
            appendLine()
        }
        if (report.limitations.isNotBlank()) {
            appendLine("## Ограничения и пробелы")
            appendLine()
            appendLine(report.limitations)
            appendLine()
        }
        if (report.conclusion.isNotBlank()) {
            appendLine("## Вывод")
            appendLine()
            appendLine(report.conclusion)
            appendLine()
        }
        appendLine("## Источники")
        appendLine()
        sources.forEach { entry ->
            appendLine("[${entry.number}] ${entry.source.title} — ${entry.source.url}")
        }
        appendLine()
        appendLine("_Отчёт сгенерирован ${formatDate(report.generatedAt)}_")
    }

    // ─────────────────────── HTML ───────────────────────

    fun renderHtml(report: ReportDocument, sources: List<NumberedSource>): String {
        val toc = report.sections.mapIndexed { index, section ->
            """<li><a href="#section-${index + 1}">${escapeHtml(section.heading)}</a></li>"""
        }.joinToString("")
        val body = buildString {
            appendLine("<header class=\"report-header\">")
            appendLine("<h1>${escapeHtml(report.title)}</h1>")
            if (report.subtitle.isNotBlank()) {
                appendLine("<p class=\"subtitle\">${escapeHtml(report.subtitle)}</p>")
            }
            appendLine("<p class=\"meta\">Сгенерировано ${formatDate(report.generatedAt)}</p>")
            appendLine("</header>")
            if (toc.isNotBlank()) {
                appendLine("<nav class=\"toc\"><h2>Содержание</h2><ol>$toc</ol></nav>")
            }
            if (report.executiveSummary.isNotBlank()) {
                appendLine("<section><h2>Краткое резюме</h2>")
                appendLine("<p>${escapeHtml(report.executiveSummary)}</p></section>")
            }
            if (report.methodology.isNotBlank()) {
                appendLine("<section><h2>Методология</h2>")
                appendLine("<p>${escapeHtml(report.methodology)}</p></section>")
            }
            report.sections.forEachIndexed { index, section ->
                appendLine("<section id=\"section-${index + 1}\">")
                appendLine("<h2>${escapeHtml(section.heading)}</h2>")
                section.blocks.forEach { block -> append(renderHtmlBlock(block)) }
                appendLine("</section>")
            }
            if (report.contradictions.isNotBlank()) {
                appendLine("<section><h2>Противоречия</h2>")
                appendLine("<p>${escapeHtml(report.contradictions)}</p></section>")
            }
            if (report.limitations.isNotBlank()) {
                appendLine("<section><h2>Ограничения и пробелы</h2>")
                appendLine("<p>${escapeHtml(report.limitations)}</p></section>")
            }
            if (report.conclusion.isNotBlank()) {
                appendLine("<section><h2>Вывод</h2>")
                appendLine("<p>${escapeHtml(report.conclusion)}</p></section>")
            }
            appendLine("<section class=\"sources\"><h2>Источники</h2><ol class=\"source-list\">")
            sources.forEach { entry ->
                appendLine(
                    "<li id=\"source-${entry.number}\"><a href=\"${escapeHtml(entry.source.url)}\">" +
                        "${escapeHtml(entry.source.title)}</a> " +
                        "<span>${escapeHtml(entry.source.site)}</span></li>"
                )
            }
            appendLine("</ol></section>")
        }
        return """<!doctype html>
<html lang="${escapeHtml(report.language)}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${escapeHtml(report.title)}</title>
<style>
:root{color-scheme:light dark;--bg:#f7f8fa;--fg:#1c2430;--muted:#667085;--card:#ffffff;--accent:#0b7a75;--border:#dfe3ea}
@media (prefers-color-scheme:dark){:root{--bg:#0f141b;--fg:#e6edf5;--muted:#9aa8b8;--card:#161d27;--accent:#63d6cc;--border:#2a3645}}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--fg);font:16px/1.65 -apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif}
main{max-width:860px;margin:0 auto;padding:32px 20px 64px}
.report-header{border-bottom:1px solid var(--border);margin-bottom:28px;padding-bottom:20px}
h1{font-size:2.1rem;line-height:1.2;margin:0 0 8px}h2{margin-top:32px;font-size:1.35rem}h3{margin-top:24px}
.subtitle{color:var(--muted);font-size:1.15rem;margin:0 0 8px}.meta{color:var(--muted);font-size:.85rem}
.toc{background:var(--card);border:1px solid var(--border);border-radius:12px;padding:16px 20px;margin:24px 0}
.toc h2{margin:0 0 8px;font-size:1rem}.toc ol{margin:0;padding-left:20px}
section{margin-bottom:8px}p{margin:10px 0}
ul,ol{padding-left:24px}
table{border-collapse:collapse;width:100%;margin:16px 0;background:var(--card)}
th,td{border:1px solid var(--border);padding:8px 10px;text-align:left;vertical-align:top}
blockquote{margin:16px 0;padding:12px 16px;border-left:4px solid var(--accent);background:var(--card);color:var(--fg)}
.callout{border:1px solid var(--accent);border-radius:10px;padding:12px 16px;background:var(--card)}
sup a{color:var(--accent);text-decoration:none;font-weight:600}
.sources{font-size:.92rem}.source-list li{margin:6px 0}.source-list span{color:var(--muted)}
a{color:var(--accent)}
@media print{body{background:#fff;color:#000}main{max-width:none;padding:0}.toc{break-after:page}}
</style>
</head>
<body><main>
$body
</main></body>
</html>"""
    }

    private fun renderHtmlBlock(block: ReportBlock): String = when (block.type) {
        "bullets" -> "<ul>${block.items.joinToString("") {
            "<li>${escapeHtml(it)}${htmlCitations(block.citations)}</li>"
        }}</ul>"
        "table" -> buildString {
            append("<table><thead><tr>")
            block.columns.forEach { append("<th>${escapeHtml(it)}</th>") }
            append("</tr></thead><tbody>")
            block.rows.forEach { row ->
                append("<tr>")
                row.forEach { append("<td>${escapeHtml(it)}</td>") }
                append("</tr>")
            }
            append("</tbody></table>")
        }
        "quote" -> "<blockquote>${escapeHtml(block.text)}${htmlCitations(block.citations)}</blockquote>"
        "callout" -> "<div class=\"callout\">${escapeHtml(block.text)}${htmlCitations(block.citations)}</div>"
        else -> "<p>${escapeHtml(block.text)}${htmlCitations(block.citations)}</p>"
    }

    // ─────────────────────── DOCX / PPTX ───────────────────────

    private suspend fun renderDocx(
        session: ResearchSession,
        report: ReportDocument,
        sources: List<NumberedSource>
    ): String? {
        val sections = mutableListOf<SectionSpec>()
        if (report.executiveSummary.isNotBlank()) {
            sections += SectionSpec(
                heading = "Краткое резюме",
                paragraphs = listOf(report.executiveSummary)
            )
        }
        if (report.methodology.isNotBlank()) {
            sections += SectionSpec(
                heading = "Методология",
                paragraphs = listOf(report.methodology)
            )
        }
        report.sections.forEach { section ->
            val paragraphs = mutableListOf<String>()
            val bullets = mutableListOf<String>()
            val tables = mutableListOf<TableSpec>()
            section.blocks.forEach { block ->
                when (block.type) {
                    "bullets" -> block.items.forEach {
                        bullets += "$it${citations(block.citations)}"
                    }
                    "table" -> tables += TableSpec(
                        columns = block.columns,
                        rows = block.rows.map { row -> row.map { it as Any? } }
                    )
                    "quote" -> paragraphs += "«${block.text}»${citations(block.citations)}"
                    "callout" -> paragraphs += "Важно: ${block.text}${citations(block.citations)}"
                    else -> paragraphs += "${block.text}${citations(block.citations)}"
                }
            }
            sections += SectionSpec(
                heading = section.heading,
                paragraphs = paragraphs,
                bullets = bullets,
                table = tables.firstOrNull()
            )
            tables.drop(1).forEachIndexed { index, table ->
                sections += SectionSpec(
                    heading = "${section.heading} — таблица ${index + 2}",
                    table = table
                )
            }
        }
        if (report.contradictions.isNotBlank()) {
            sections += SectionSpec(
                heading = "Противоречия",
                paragraphs = listOf(report.contradictions)
            )
        }
        if (report.limitations.isNotBlank()) {
            sections += SectionSpec(
                heading = "Ограничения и пробелы",
                paragraphs = listOf(report.limitations)
            )
        }
        if (report.conclusion.isNotBlank()) {
            sections += SectionSpec(
                heading = "Вывод",
                paragraphs = listOf(report.conclusion)
            )
        }
        val sourceParagraphs = sources.map { entry ->
            "[${entry.number}] ${entry.source.title} — ${entry.source.url}"
        }
        if (sourceParagraphs.isNotEmpty()) {
            sections += SectionSpec(heading = "Источники", paragraphs = sourceParagraphs)
        }

        val spec = DocumentSpec(
            operation = "create",
            format = "docx",
            path = "research/${session.id}/reports/report.docx",
            title = report.title,
            locale = report.language,
            content = DocumentContent(sections = sections)
        )
        return when (val result = officeSkill.execute(mapOf("document" to spec))) {
            is SkillResult.Success -> {
                val path = result.data?.get("path")?.toString()
                path?.let { repository.relativeToWorkspace(File(it)) }
            }
            else -> null
        }
    }

    private suspend fun renderPptx(
        session: ResearchSession,
        report: ReportDocument,
        sources: List<NumberedSource>
    ): String? {
        val slides = mutableListOf<SlideSpec>()
        slides += SlideSpec(
            layout = "title",
            title = report.title,
            subtitle = report.subtitle.ifBlank { report.executiveSummary.take(120) },
            bullets = emptyList()
        )
        if (report.executiveSummary.isNotBlank()) {
            slides += SlideSpec(
                title = "Краткое резюме",
                bullets = splitPoints(report.executiveSummary, 4)
            )
        }
        report.sections.take(8).forEach { section ->
            val points = section.blocks.flatMap { block ->
                when (block.type) {
                    "bullets" -> block.items
                    "table" -> listOf("Таблица: ${block.columns.joinToString(", ")}")
                    else -> listOfNotNull(block.text.takeIf { it.isNotBlank() })
                }
            }.take(4)
            slides += SlideSpec(title = section.heading, bullets = points)
        }
        if (report.conclusion.isNotBlank()) {
            slides += SlideSpec(
                title = "Вывод",
                bullets = splitPoints(report.conclusion, 4)
            )
        }
        if (sources.isNotEmpty()) {
            slides += SlideSpec(
                title = "Источники",
                bullets = sources.take(8).map {
                    "[${it.number}] ${it.source.title.take(90)}"
                }
            )
        }

        val spec = DocumentSpec(
            operation = "create",
            format = "pptx",
            path = "research/${session.id}/reports/report.pptx",
            title = report.title,
            locale = report.language,
            content = DocumentContent(slides = slides)
        )
        return when (val result = officeSkill.execute(mapOf("document" to spec))) {
            is SkillResult.Success -> result.data?.get("path")?.toString()
                ?.let { repository.relativeToWorkspace(File(it)) }
            else -> null
        }
    }

    private suspend fun renderXlsx(
        session: ResearchSession,
        report: ReportDocument,
        sources: List<NumberedSource>
    ): String? {
        val sourceNumbers = session.sources.mapIndexed { index, source ->
            source.id to (index + 1)
        }.toMap()
        val summaryRows = mutableListOf<List<Any?>>()
        summaryRows += listOf("Краткое резюме", report.executiveSummary)
        if (report.methodology.isNotBlank()) {
            summaryRows += listOf("Методология", report.methodology)
        }
        report.sections.forEach { section ->
            val text = section.blocks.joinToString("\n") { block ->
                when (block.type) {
                    "bullets" -> block.items.joinToString("\n") { "• $it" }
                    "table" -> block.rows.joinToString("\n") { it.joinToString(" | ") }
                    else -> block.text
                }
            }
            summaryRows += listOf(section.heading, text)
        }
        if (report.conclusion.isNotBlank()) summaryRows += listOf("Вывод", report.conclusion)
        val sourceRows = sources.map { entry ->
            listOf<Any?>(
                entry.number,
                entry.source.title,
                entry.source.url,
                entry.source.site
            )
        }
        val evidenceRows = session.evidence.map { item ->
            listOf<Any?>(
                item.id,
                item.questionId,
                sourceNumbers[item.sourceId] ?: "",
                item.quote,
                item.claim
            )
        }
        val spec = DocumentSpec(
            operation = "create",
            format = "xlsx",
            path = "research/${session.id}/reports/report.xlsx",
            title = report.title,
            locale = report.language,
            content = DocumentContent(
                sheets = listOf(
                    SheetSpec(
                        name = "Отчёт",
                        columns = listOf(ColumnSpec("Раздел"), ColumnSpec("Содержание")),
                        rows = summaryRows,
                        freezeHeader = true,
                        autoFilter = false
                    ),
                    SheetSpec(
                        name = "Источники",
                        columns = listOf(
                            ColumnSpec("№", type = "integer"),
                            ColumnSpec("Название"),
                            ColumnSpec("URL"),
                            ColumnSpec("Домен")
                        ),
                        rows = sourceRows
                    ),
                    SheetSpec(
                        name = "Доказательства",
                        columns = listOf(
                            ColumnSpec("ID"),
                            ColumnSpec("Вопрос"),
                            ColumnSpec("Источник", type = "integer"),
                            ColumnSpec("Цитата"),
                            ColumnSpec("Утверждение")
                        ),
                        rows = evidenceRows
                    )
                )
            )
        )
        return when (val result = officeSkill.execute(mapOf("document" to spec))) {
            is SkillResult.Success -> result.data?.get("path")?.toString()
                ?.let { repository.relativeToWorkspace(File(it)) }
            else -> null
        }
    }

    // ─────────────────────── PDF ───────────────────────

    private fun renderPdf(
        session: ResearchSession,
        report: ReportDocument,
        sources: List<NumberedSource>
    ): String? {
        return runCatching {
            val document = PdfDocument()
            val pageWidth = 595
            val pageHeight = 842
            val margin = 48f
            val contentWidth = pageWidth - margin * 2
            val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.BLACK
                textSize = 11f
            }
            val titlePaint = TextPaint(textPaint).apply {
                textSize = 20f
                isFakeBoldText = true
            }
            val headingPaint = TextPaint(textPaint).apply {
                textSize = 14f
                isFakeBoldText = true
            }
            var page: PdfDocument.Page? = null
            var pageNumber = 0
            var y = 0f

            fun startPage() {
                page?.let { document.finishPage(it) }
                pageNumber++
                page = document.startPage(
                    PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
                )
                y = margin
            }

            fun ensure(height: Float) {
                if (page == null || y + height > pageHeight - margin) startPage()
            }

            fun drawText(text: String, paint: TextPaint, spacing: Float = 8f) {
                if (text.isBlank()) return
                val layout = StaticLayout.Builder
                    .obtain(text, 0, text.length, paint, contentWidth.toInt())
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false)
                    .build()
                ensure(layout.height.toFloat())
                page!!.canvas.save()
                page!!.canvas.translate(margin, y)
                layout.draw(page!!.canvas)
                page!!.canvas.restore()
                y += layout.height + spacing
            }

            startPage()
            drawText(report.title, titlePaint)
            if (report.subtitle.isNotBlank()) drawText(report.subtitle, textPaint)
            drawText("Сгенерировано ${formatDate(report.generatedAt)}", textPaint)
            y += 6f
            if (report.executiveSummary.isNotBlank()) {
                drawText("Краткое резюме", headingPaint)
                drawText(report.executiveSummary, textPaint)
            }
            if (report.methodology.isNotBlank()) {
                drawText("Методология", headingPaint)
                drawText(report.methodology, textPaint)
            }
            report.sections.forEach { section ->
                drawText(section.heading, headingPaint)
                section.blocks.forEach { block ->
                    when (block.type) {
                        "bullets" -> block.items.forEach {
                            drawText("• $it${citations(block.citations)}", textPaint)
                        }
                        "table" -> {
                            block.rows.forEach { row ->
                                drawText(row.joinToString(" | "), textPaint)
                            }
                        }
                        else -> drawText(
                            "${block.text}${citations(block.citations)}",
                            textPaint
                        )
                    }
                }
            }
            if (report.contradictions.isNotBlank()) {
                drawText("Противоречия", headingPaint)
                drawText(report.contradictions, textPaint)
            }
            if (report.limitations.isNotBlank()) {
                drawText("Ограничения и пробелы", headingPaint)
                drawText(report.limitations, textPaint)
            }
            if (report.conclusion.isNotBlank()) {
                drawText("Вывод", headingPaint)
                drawText(report.conclusion, textPaint)
            }
            drawText("Источники", headingPaint)
            sources.forEach {
                drawText("[${it.number}] ${it.source.title} — ${it.source.url}", textPaint)
            }
            page?.let { document.finishPage(it) }

            val output = ByteArrayOutputStream()
            document.writeTo(output)
            document.close()
            repository.saveReportBytes(session.id, "pdf", output.toByteArray())
        }.getOrNull()
    }

    // ─────────────────────── helpers ───────────────────────

    private fun citations(numbers: List<Int>): String =
        if (numbers.isEmpty()) "" else " " + numbers.joinToString(" ") { "[$it]" }

    private fun htmlCitations(numbers: List<Int>): String =
        if (numbers.isEmpty()) "" else " " + numbers.joinToString(" ") {
            "<sup><a href=\"#source-$it\">[$it]</a></sup>"
        }

    private fun splitPoints(text: String, limit: Int): List<String> {
        return text.split(Regex("(?<=[.!?])\\s+"))
            .map { it.trim() }
            .filter { it.length > 30 }
            .take(limit)
            .ifEmpty { listOf(text.take(200)) }
    }

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private fun formatDate(timestamp: Long): String =
        SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(timestamp))
}
