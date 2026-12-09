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
import kotlin.math.pow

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

    private val chartColors = listOf(
        "#0f766e", "#b45309", "#2563eb", "#9d174d", "#4d7c0f"
    )

    suspend fun renderAll(session: ResearchSession, version: Int = 1): Result {
        val report = session.report ?: return Result(emptyMap(), listOf("Нет текста отчёта"))
        val sources = session.sources.mapIndexed { index, source ->
            NumberedSource(index + 1, source)
        }
        val formats = session.brief.formats.map { it.lowercase() }.distinct()
        val reports = linkedMapOf<String, String>()
        val errors = mutableListOf<String>()
        val displayQuestion = ResearchPromptCleaner.distill(session.brief.question)
            .ifBlank { session.brief.question }
        val style = ResearchReportStyle.normalize(session.brief.reportStyle)

        if ("md" in formats || "markdown" in formats) {
            val path = repository.saveReportText(
                session.id,
                "md",
                renderMarkdown(report, sources, displayQuestion, style),
                version
            )
            reports["md"] = path
        }
        if ("html" in formats || "htm" in formats) {
            val path = repository.saveReportText(
                session.id,
                "html",
                renderHtml(report, sources, displayQuestion, style),
                version
            )
            reports["html"] = path
        }
        if ("docx" in formats || "doc" in formats) {
            val docx = renderDocx(session, report, sources, version, style)
            if (docx != null) reports["docx"] = docx else errors += "DOCX: не удалось создать файл"
        }
        if ("pptx" in formats) {
            val pptx = renderPptx(session, report, sources, version, style)
            if (pptx != null) reports["pptx"] = pptx else errors += "PPTX: не удалось создать файл"
        }
        if ("pdf" in formats) {
            val pdf = renderPdf(session, report, sources, version, style)
            if (pdf != null) reports["pdf"] = pdf else errors += "PDF: не удалось создать файл"
        }
        if ("xlsx" in formats) {
            val xlsx = renderXlsx(session, report, sources, version)
            if (xlsx != null) reports["xlsx"] = xlsx else errors += "XLSX: не удалось создать файл"
        }
        return Result(reports, errors)
    }

    // ─────────────────────── Markdown ───────────────────────

    fun renderMarkdown(
        report: ReportDocument,
        sources: List<NumberedSource>,
        question: String = "",
        style: String = ResearchReportStyle.EDITORIAL
    ): String = buildString {
        val isBrief = ResearchReportStyle.normalize(style) == ResearchReportStyle.BRIEF
        appendLine("# ${report.title}")
        appendLine()
        if (report.subtitle.isNotBlank()) {
            appendLine("> ${report.subtitle}")
            appendLine()
        }
        questionLine(report.title, report.subtitle, question)?.let {
            appendLine("**Вопрос исследования:** $it")
            appendLine()
        }
        appendLine(
            "_${formatDate(report.generatedAt)} · ${sources.size} " +
                "${sourcesWord(sources.size, report.language)} · " +
                "~${readingMinutes(report)} мин чтения_"
        )
        appendLine()
        val keyMetrics = report.keyMetrics.orEmpty()
        if (keyMetrics.isNotEmpty()) {
            appendLine("## Ключевые цифры")
            appendLine()
            keyMetrics.forEach { card ->
                val detail = card.detail.takeIf { it.isNotBlank() }
                    ?.let { " — $it" }.orEmpty()
                val citation = card.citation?.let { " [$it]" }.orEmpty()
                appendLine("- **${card.value}** — ${card.label}$detail$citation")
            }
            appendLine()
        }
        if (report.executiveSummary.isNotBlank()) {
            appendLine("## Главное")
            appendLine()
            summaryPoints(report.executiveSummary).forEach {
                appendLine("- $it")
            }
            appendLine()
        }
        if (!isBrief && report.sections.isNotEmpty()) {
            appendLine("## Содержание")
            appendLine()
            report.sections.forEachIndexed { index, section ->
                appendLine("${index + 1}. ${section.heading}")
            }
            appendLine()
        }
        if (!isBrief && report.methodology.isNotBlank()) {
            appendLine("## Методология")
            appendLine()
            appendLine(report.methodology)
            appendLine()
        }
        if (!isBrief) report.sections.forEachIndexed { index, section ->
            appendLine("## ${index + 1}. ${section.heading}")
            appendLine()
            section.blocks.forEach { block ->
                when (block.type) {
                    "bullets" -> {
                        block.items.forEach { item ->
                            appendLine("- ${withCitations(item, block.citations)}")
                        }
                        appendLine()
                    }
                    "metrics" -> {
                        block.metrics.orEmpty().forEach { card ->
                            val detail = card.detail.takeIf { it.isNotBlank() }
                                ?.let { " — $it" }.orEmpty()
                            val citation = card.citation?.let { " [$it]" }.orEmpty()
                            appendLine("- **${card.value}** — ${card.label}$detail$citation")
                        }
                        appendLine()
                    }
                    "chart" -> {
                        val chart = block.chart
                        if (chart != null && chart.series.isNotEmpty()) {
                            appendLine("### ${chart.title.ifBlank { "График" }}")
                            appendLine()
                            val labels = chart.labels.ifEmpty {
                                chart.series.maxOf { it.values.size }
                                    .let { size -> (1..size).map { it.toString() } }
                                    .toList()
                            }
                            val series = chart.series.take(4)
                            appendLine(
                                "| " + (listOf("Период") + series.map { it.name })
                                    .joinToString(" | ") { mdCell(it.ifBlank { "Значение" }) } + " |"
                            )
                            appendLine(
                                "|" + (listOf("---") + series.map { "---" })
                                    .joinToString("|") + "|"
                            )
                            labels.forEachIndexed { index, label ->
                                val values = series.map { item ->
                                    item.values.getOrNull(index)?.let {
                                        formatChartValue(it) + item.unit
                                    } ?: ""
                                }
                                appendLine(
                                    "| " + (listOf(label) + values)
                                        .joinToString(" | ") { mdCell(it) } + " |"
                                )
                            }
                            appendLine()
                        }
                    }
                    "table" -> {
                        if (block.columns.isNotEmpty()) {
                            appendLine("| ${block.columns.joinToString(" | ") { mdCell(it) }} |")
                            appendLine("|${block.columns.joinToString("|") { "---" }}|")
                            block.rows.forEach { row ->
                                appendLine("| ${row.joinToString(" | ") { mdCell(it) }} |")
                            }
                            appendLine()
                        }
                    }
                    "quote" -> {
                        appendLine("> ${withCitations(block.text, block.citations)}")
                        appendLine()
                    }
                    "callout" -> {
                        appendLine("> **Важно.** ${withCitations(block.text, block.citations)}")
                        appendLine()
                    }
                    else -> {
                        appendLine(withCitations(block.text, block.citations))
                        appendLine()
                    }
                }
            }
        }
        if (!isBrief && report.contradictions.isNotBlank()) {
            appendLine("## Противоречия")
            appendLine()
            appendLine(report.contradictions)
            appendLine()
        }
        if (!isBrief && report.limitations.isNotBlank()) {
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
            val title = cleanSourceTitle(entry.source.title.ifBlank { entry.source.url })
            if (entry.source.url.startsWith("http")) {
                appendLine(
                    "${entry.number}. [$title](${entry.source.url}) — " +
                        sourceDomain(entry.source)
                )
            } else {
                appendLine("${entry.number}. $title — ${entry.source.url}")
            }
        }
        appendLine()
        appendLine("_Отчёт подготовлен PAI · ${formatDate(report.generatedAt)}_")
    }

    // ─────────────────────── HTML ───────────────────────

    fun renderHtml(
        report: ReportDocument,
        sources: List<NumberedSource>,
        question: String = "",
        style: String = ResearchReportStyle.EDITORIAL
    ): String {
        val styleKey = ResearchReportStyle.normalize(style)
        val isBrief = styleKey == ResearchReportStyle.BRIEF
        val sourceNumbers = sources.associate { it.number to it.source }
        val toc = report.sections.mapIndexed { index, section ->
            """<li><a href="#section-${index + 1}"><span>${index + 1}</span>${escapeHtml(section.heading)}</a></li>"""
        }.joinToString("")
        val takeaways = summaryPoints(report.executiveSummary).joinToString("") {
            "<li>${richText(it, emptyList(), sourceNumbers)}</li>"
        }
        val navLinks = report.sections.take(6).mapIndexed { index, section ->
            """<a href="#section-${index + 1}">${index + 1}. ${escapeHtml(section.heading.take(26))}</a>"""
        }.joinToString("") + """<a href="#sources">Источники</a>"""
        val topNav = """
            <nav class="topnav">
              <div class="topnav-inner">
                <a class="brand" href="#top">PAI <span>· исследование</span></a>
                <div class="topnav-links">$navLinks</div>
              </div>
            </nav>
        """.trimIndent()
        val topNavHtml = if (isBrief) "" else topNav
        val body = buildString {
            appendLine("<header class=\"hero\">")
            appendLine("<div class=\"eyebrow\">Исследовательский отчёт · PAI</div>")
            appendLine("<h1>${escapeHtml(report.title)}</h1>")
            if (report.subtitle.isNotBlank()) {
                appendLine("<p class=\"subtitle\">${escapeHtml(report.subtitle)}</p>")
            }
            questionLine(report.title, report.subtitle, question)?.let {
                appendLine("<p class=\"question\">Вопрос: ${escapeHtml(it)}</p>")
            }
            appendLine("<div class=\"meta-grid\">")
            appendLine("<div><span>Дата</span><strong>${formatDate(report.generatedAt)}</strong></div>")
            appendLine("<div><span>Источники</span><strong>${sources.size}</strong></div>")
            appendLine("<div><span>Разделы</span><strong>${report.sections.size}</strong></div>")
            appendLine("<div><span>Чтение</span><strong>~${readingMinutes(report)} мин</strong></div>")
            appendLine("</div>")
            appendLine("</header>")

            val keyMetrics = report.keyMetrics.orEmpty()
            if (keyMetrics.isNotEmpty()) {
                appendLine("<section class=\"kpi-section\">")
                appendLine("<div class=\"section-eyebrow\">Ключевые цифры</div>")
                appendLine("<div class=\"kpi-grid\">")
                keyMetrics.forEach { card ->
                    append(renderMetricCard(card, sourceNumbers))
                }
                appendLine("</div>")
                appendLine("</section>")
            }

            if (takeaways.isNotBlank()) {
                appendLine("<section class=\"takeaways\">")
                appendLine("<div class=\"section-eyebrow\">Главное</div>")
                appendLine("<ul>$takeaways</ul>")
                appendLine("</section>")
            }

            if (!isBrief && toc.isNotBlank()) {
                appendLine("<nav class=\"toc\">")
                appendLine("<div class=\"section-eyebrow\">Содержание</div>")
                appendLine("<ol>$toc</ol>")
                appendLine("</nav>")
            }

            if (!isBrief && report.methodology.isNotBlank()) {
                appendLine("<section class=\"methodology\">")
                appendLine("<h2>Методология</h2>")
                appendLine("<p>${richText(report.methodology, emptyList(), sourceNumbers)}</p>")
                appendLine("</section>")
            }

            var blockCounter = 0
            if (!isBrief) report.sections.forEachIndexed { index, section ->
                appendLine("<section class=\"chapter\" id=\"section-${index + 1}\">")
                appendLine("<div class=\"chapter-head\">")
                appendLine("<span class=\"chapter-number\">${index + 1}</span>")
                appendLine("<h2>${escapeHtml(section.heading)}</h2>")
                appendLine("</div>")
                section.blocks.forEach { block ->
                    append(renderHtmlBlock(block, sourceNumbers, blockCounter++))
                }
                appendLine("</section>")
            }

            if (!isBrief && (report.contradictions.isNotBlank() || report.limitations.isNotBlank())) {
                appendLine("<div class=\"notes\">")
                if (report.contradictions.isNotBlank()) {
                    appendLine("<section class=\"note-card note-warn\">")
                    appendLine("<h2>Противоречия</h2>")
                    appendLine("<p>${richText(report.contradictions, emptyList(), sourceNumbers)}</p>")
                    appendLine("</section>")
                }
                if (report.limitations.isNotBlank()) {
                    appendLine("<section class=\"note-card note-muted\">")
                    appendLine("<h2>Ограничения и пробелы</h2>")
                    appendLine("<p>${richText(report.limitations, emptyList(), sourceNumbers)}</p>")
                    appendLine("</section>")
                }
                appendLine("</div>")
            }

            if (report.conclusion.isNotBlank()) {
                appendLine("<section class=\"conclusion\">")
                appendLine("<div class=\"section-eyebrow\">Вывод</div>")
                appendLine("<p>${richText(report.conclusion, emptyList(), sourceNumbers)}</p>")
                appendLine("</section>")
            }

            appendLine("<section class=\"sources\" id=\"sources\">")
            appendLine("<div class=\"chapter-head\"><span class=\"chapter-number\">§</span><h2>Источники</h2></div>")
            appendLine("<ol class=\"source-list\">")
            sources.forEach { entry ->
                val url = entry.source.url
                val isWeb = url.startsWith("http")
                val href = if (isWeb) {
                    """ href="${escapeHtml(url)}" target="_blank" rel="noopener noreferrer""""
                } else ""
                appendLine("<li class=\"source-item\" id=\"source-${entry.number}\">")
                appendLine("<span class=\"source-index\">${entry.number}</span>")
                appendLine("<div class=\"source-body\">")
                appendLine("<a class=\"source-title\"$href>${escapeHtml(cleanSourceTitle(entry.source.title.ifBlank { url }))}</a>")
                appendLine(
                    "<div class=\"source-meta\">${escapeHtml(sourceDomain(entry.source))}" +
                        " · ${formatDate(entry.source.fetchedAt)}</div>"
                )
                if (isWeb) {
                    appendLine("<div class=\"source-url\">${escapeHtml(url)}</div>")
                }
                appendLine("</div>")
                appendLine("</li>")
            }
            appendLine("</ol>")
            appendLine("</section>")
            appendLine("<footer class=\"footer\">Отчёт подготовлен PAI · ${formatDate(report.generatedAt)}</footer>")
        }
        return """<!doctype html>
<html lang="${escapeHtml(report.language)}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${escapeHtml(report.title)}</title>
<style>
:root{
  color-scheme:light dark;
  --bg:#f3f0e9;--paper:#fffdf8;--ink:#1d292d;--muted:#68767b;--line:#ded8cb;
  --accent:#0f766e;--accent-soft:#e2f1ee;--warn:#8a5a12;--warn-soft:#fbf1df;
  --shadow:0 18px 50px rgba(29,41,45,.08);--radius:20px;
}
@media (prefers-color-scheme:dark){:root:not([data-theme="light"]){
  --bg:#0d1216;--paper:#141c21;--ink:#e7eff1;--muted:#9aabb0;--line:#27353b;
  --accent:#63d6ca;--accent-soft:#14322f;--warn:#e2b568;--warn-soft:#2b2417;
  --shadow:0 18px 50px rgba(0,0,0,.35);
}}
*{box-sizing:border-box}
html{scroll-behavior:smooth}
body{margin:0;background:var(--bg);color:var(--ink);
  font:16px/1.72 -apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,"Helvetica Neue",Arial,sans-serif}
.report{max-width:920px;margin:0 auto;padding:52px 24px 80px}
.hero{padding:8px 0 34px;border-bottom:1px solid var(--line)}
.eyebrow,.section-eyebrow,.meta-grid span{text-transform:uppercase;letter-spacing:.14em;font-size:.72rem;font-weight:700;color:var(--accent)}
.eyebrow{margin-bottom:14px}
h1,h2{font-family:"Iowan Old Style","Palatino Linotype",Palatino,Georgia,"Times New Roman",serif;font-weight:600;letter-spacing:-.015em}
h1{font-size:clamp(2.1rem,5vw,3.25rem);line-height:1.1;margin:0 0 12px;text-wrap:balance}
h2{font-size:1.55rem;line-height:1.25;margin:0}
.subtitle{font-size:1.16rem;line-height:1.55;color:var(--muted);margin:0 0 12px;max-width:760px}
.question{font-size:.95rem;color:var(--muted);margin:0 0 26px;font-style:italic}
.meta-grid{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:14px;border-top:1px solid var(--line);border-bottom:1px solid var(--line);padding:16px 0;margin-top:20px}
.meta-grid div{display:flex;flex-direction:column;gap:4px}
.meta-grid strong{font-size:.95rem;font-weight:600}
.reading-progress{position:fixed;top:0;left:0;height:3px;width:0;background:var(--accent);z-index:50;transition:width .1s linear}
.topnav{position:sticky;top:0;z-index:30;background:color-mix(in srgb,var(--bg) 86%,transparent);backdrop-filter:blur(14px);border-bottom:1px solid var(--line)}
.topnav-inner{max-width:1180px;margin:0 auto;padding:10px 24px;display:flex;align-items:center;gap:22px}
.brand{font-weight:800;letter-spacing:-.02em;color:var(--ink);text-decoration:none;font-size:1.02rem;white-space:nowrap}
.brand span{color:var(--muted);font-weight:600}
.topnav-links{display:flex;gap:16px;overflow-x:auto;scrollbar-width:none;min-width:0}
.topnav-links::-webkit-scrollbar{display:none}
.topnav-links a{color:var(--muted);text-decoration:none;font-size:.82rem;white-space:nowrap;padding:4px 0;border-bottom:2px solid transparent}
.topnav-links a:hover{color:var(--accent);border-color:var(--accent)}
.kpi-section{margin:24px 0 8px}
.kpi-grid{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:14px;margin-top:12px}
.kpi-card{position:relative;background:var(--paper);border:1px solid var(--line);border-radius:16px;padding:16px 16px 14px;min-width:0;overflow:hidden}
.kpi-label{font-size:.72rem;text-transform:uppercase;letter-spacing:.08em;color:var(--muted);font-weight:700;line-height:1.35;min-height:2.2em;padding-right:22px}
.kpi-value{font-family:"Iowan Old Style","Palatino Linotype",Palatino,Georgia,"Times New Roman",serif;font-size:clamp(1.5rem,3.2vw,2.15rem);line-height:1.1;font-weight:600;color:var(--accent);margin:6px 0 4px;overflow-wrap:anywhere}
.kpi-detail{font-size:.8rem;line-height:1.45;color:var(--muted);display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden}
.kpi-cite{position:absolute;top:10px;right:10px}
.metric-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px;margin:16px 0}
.metric-grid .kpi-card{background:var(--accent-soft);border-color:color-mix(in srgb,var(--accent) 25%,var(--line))}
.chart-card{background:var(--paper);border:1px solid var(--line);border-radius:18px;padding:18px 18px 14px;margin:20px 0}
.chart-head{display:flex;justify-content:space-between;gap:12px;align-items:flex-start;margin-bottom:8px}
.chart-title{font-weight:700;font-size:1rem;line-height:1.35}
.chart-cites{display:flex;gap:4px;flex-wrap:wrap}
.chart-tabs{display:flex;gap:6px;flex-wrap:wrap;margin:4px 0 8px}
.chart-tabs button{font:inherit;font-size:.76rem;border:1px solid var(--line);background:transparent;color:var(--muted);padding:5px 10px;border-radius:999px;cursor:pointer}
.chart-tabs button.active{background:var(--accent);border-color:var(--accent);color:var(--paper)}
.chart-svg{display:block;width:100%;height:auto;overflow:visible}
.chart-grid{stroke:var(--line);stroke-width:1;stroke-dasharray:3 5}
.chart-axis-label,.chart-x-label{fill:var(--muted);font-size:11px;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Arial,sans-serif}
.chart-bar,.chart-point{transition:opacity .15s}
.chart-bar:hover,.chart-point:hover{opacity:.72}
.chart-legend{display:flex;flex-wrap:wrap;gap:10px 16px;margin-top:8px;color:var(--muted);font-size:.78rem}
.chart-legend span{display:inline-flex;align-items:center;gap:6px}
.chart-legend i{width:9px;height:9px;border-radius:3px;display:inline-block}
.table-tools{display:flex;justify-content:flex-end;margin:0 0 8px}
.table-filter{font:inherit;font-size:.82rem;padding:7px 11px;border-radius:9px;border:1px solid var(--line);background:var(--paper);color:var(--ink);min-width:220px;max-width:100%}
.table-filter:focus{outline:2px solid var(--accent);outline-offset:1px}
/* ── dashboard ── */
.style-dashboard{color-scheme:light;--bg:#edf1ef;--paper:#fff;--line:#d7e0dc;--ink:#1d292d;--muted:#5f6f74;--accent:#0f766e;--accent-soft:#e2f1ee;--warn:#8a5a12;--warn-soft:#fbf1df;--shadow:0 18px 50px rgba(18,38,34,.08)}
.style-dashboard .report{max-width:1180px;padding-top:34px}
.style-dashboard h1{font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Arial,sans-serif;font-weight:800;letter-spacing:-.035em;font-size:clamp(2.2rem,4.4vw,3.6rem)}
.style-dashboard .hero{padding-bottom:22px}
.style-dashboard .meta-grid{padding:12px 0;margin-top:14px}
.style-dashboard .kpi-section{margin:20px 0 6px}
.style-dashboard .kpi-grid{gap:16px}
.style-dashboard .kpi-card{border-radius:14px;box-shadow:0 10px 26px rgba(18,38,34,.08)}
.style-dashboard .kpi-value{font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Arial,sans-serif;font-weight:800;color:var(--ink)}
.style-dashboard .takeaways{border-radius:16px;box-shadow:none}
.style-dashboard .toc{display:none}
.style-dashboard .methodology{margin:18px 0;background:color-mix(in srgb,var(--accent-soft) 55%,var(--paper))}
.style-dashboard .chapter{background:var(--paper);border:1px solid var(--line);border-radius:20px;padding:24px 26px;box-shadow:0 10px 30px rgba(18,38,34,.07);margin:24px 0}
.style-dashboard .chapter-head{border-bottom-color:var(--line)}
.style-dashboard .chart-card{background:color-mix(in srgb,var(--accent-soft) 30%,var(--paper));border-radius:14px}
/* ── brief ── */
.style-brief .report{max-width:840px;padding-top:34px}
.style-brief .topnav,.style-brief .reading-progress,.style-brief .toc,
.style-brief .methodology,.style-brief .chapter,.style-brief .notes{display:none}
.style-brief .hero{padding-bottom:22px}
.style-brief .kpi-grid{grid-template-columns:repeat(2,minmax(0,1fr))}
.style-brief .takeaways{margin:24px 0}
.style-brief .conclusion{margin-top:28px}
.style-brief .sources{margin-top:30px;padding-top:20px}
.style-brief .source-item{padding:10px 12px}
.style-brief .source-url{display:none}
.style-brief .footer{margin-top:24px}
/* ── academic ── */
.style-academic{color-scheme:light;--bg:#fff;--paper:#fff;--ink:#111;--muted:#555;--line:#c9c9c9;--accent:#1f3a5f;--accent-soft:#eef2f7;--shadow:none;background:#fff;color:#111;font-family:Georgia,"Times New Roman",serif}
.style-academic .topnav,.style-academic .reading-progress{display:none}
.style-academic .report{max-width:800px;padding-top:38px}
.style-academic h1,.style-academic h2{font-family:Georgia,"Times New Roman",serif;font-weight:700}
.style-academic h1{font-size:2.25rem}
.style-academic .hero{border-bottom:1px solid #999}
.style-academic .kpi-grid{grid-template-columns:repeat(2,minmax(0,1fr))}
.style-academic .kpi-card,.style-academic .takeaways,.style-academic .toc,
.style-academic .methodology,.style-academic .chart-card,.style-academic .note-card,
.style-academic .conclusion,.style-academic .source-item{border-radius:0;box-shadow:none;background:#fff;border:1px solid #ccc}
.style-academic .kpi-value{font-family:Georgia,"Times New Roman",serif;color:#111;font-size:1.8rem}
.style-academic .chapter{border-top:1px solid #999;padding-top:16px;margin:32px 0}
.style-academic .chapter-head{border-bottom:none}
.style-academic .chart-card{padding:12px}
.style-academic .cite{background:none;color:#1f3a5f;border:1px solid #aaa}

.takeaways{background:var(--paper);border:1px solid var(--line);border-radius:var(--radius);box-shadow:var(--shadow);padding:24px 26px;margin:30px 0}
.takeaways ul{margin:12px 0 0;padding:0;list-style:none;display:grid;gap:12px}
.takeaways li{position:relative;padding-left:24px;font-size:1.02rem;line-height:1.65}
.takeaways li::before{content:"";position:absolute;left:2px;top:.62em;width:8px;height:8px;border-radius:50%;background:var(--accent)}
.toc{background:var(--paper);border:1px solid var(--line);border-radius:var(--radius);padding:22px 26px;margin:26px 0 8px}
.toc ol{list-style:none;margin:12px 0 0;padding:0;display:grid;grid-template-columns:1fr 1fr;gap:8px 24px;counter-reset:toc}
.toc li{counter-increment:toc}
.toc a{display:flex;gap:10px;align-items:baseline;color:var(--ink);text-decoration:none;font-size:.94rem;line-height:1.45}
.toc a span{font-family:Georgia,serif;color:var(--accent);font-size:.85rem;min-width:16px}
.toc a:hover{color:var(--accent)}
.methodology{background:var(--paper);border-left:3px solid var(--accent);padding:18px 22px;margin:28px 0;color:var(--muted);font-size:.93rem}
.methodology h2{font-size:1rem;color:var(--ink);margin-bottom:6px}
.chapter{margin:46px 0;scroll-margin-top:24px}
.chapter-head{display:flex;align-items:baseline;gap:16px;border-bottom:1px solid var(--line);padding-bottom:10px;margin-bottom:18px}
.chapter-number{font-family:Georgia,serif;font-size:1.05rem;color:var(--accent);min-width:24px}
.chapter p{margin:12px 0;font-size:1.02rem;line-height:1.78}
.chapter ul,.chapter ol{margin:12px 0;padding-left:24px}
.chapter li{margin:7px 0}
.chapter strong{font-weight:650}
.chapter code{font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:.88em;background:var(--accent-soft);padding:1px 5px;border-radius:5px}
.table-wrap{overflow-x:auto;margin:18px 0}
.chapter table{border-collapse:collapse;width:100%;min-width:480px;margin:0;background:var(--paper);border:1px solid var(--line);border-radius:12px;overflow:hidden}
.chapter th,.chapter td{border-bottom:1px solid var(--line);padding:11px 13px;text-align:left;vertical-align:top;font-size:.94rem}
.chapter th{background:var(--accent-soft);color:var(--accent);font-size:.78rem;text-transform:uppercase;letter-spacing:.08em}
.chapter tr:last-child td{border-bottom:0}
.chapter blockquote{margin:18px 0;padding:16px 20px;border-left:3px solid var(--accent);background:var(--paper);border-radius:0 12px 12px 0;color:var(--muted);font-size:1.02rem}
.callout{margin:18px 0;padding:14px 18px;border:1px solid var(--accent);border-radius:12px;background:var(--accent-soft)}
.cite{display:inline-flex;align-items:center;justify-content:center;min-width:19px;height:19px;padding:0 5px;margin:0 2px;border-radius:999px;background:var(--accent-soft);color:var(--accent);font-size:.7rem;font-weight:700;text-decoration:none;vertical-align:super;line-height:1}
.cite:hover{background:var(--accent);color:var(--paper)}
.notes{display:grid;grid-template-columns:1fr 1fr;gap:16px;margin:40px 0}
.note-card:only-child{grid-column:1/-1}
.note-card{border:1px solid var(--line);border-radius:16px;padding:20px 22px;background:var(--paper)}
.note-card h2{font-size:1.12rem;margin-bottom:8px}
.note-card p{margin:0;color:var(--muted);font-size:.95rem;line-height:1.65}
.note-warn{background:var(--warn-soft);border-color:color-mix(in srgb,var(--warn) 30%,var(--line))}
.note-warn h2{color:var(--warn)}
.conclusion{margin:40px 0;padding:26px 28px;border-radius:var(--radius);background:var(--accent-soft);border:1px solid color-mix(in srgb,var(--accent) 35%,var(--line))}
.conclusion p{margin:10px 0 0;font-size:1.08rem;line-height:1.72}
.sources{margin-top:52px;border-top:1px solid var(--line);padding-top:30px}
.source-list{list-style:none;margin:18px 0 0;padding:0;display:grid;gap:10px}
.source-item{display:flex;gap:14px;align-items:flex-start;background:var(--paper);border:1px solid var(--line);border-radius:14px;padding:14px 16px}
.source-index{display:inline-flex;align-items:center;justify-content:center;min-width:28px;height:28px;border-radius:50%;background:var(--accent-soft);color:var(--accent);font-weight:700;font-size:.8rem}
.source-body{min-width:0}
.source-title{display:block;color:var(--ink);text-decoration:none;font-weight:600;font-size:.96rem;line-height:1.4}
.source-title:hover{color:var(--accent)}
.source-meta{color:var(--muted);font-size:.78rem;margin-top:3px}
.source-url{color:var(--muted);font-size:.76rem;margin-top:5px;overflow-wrap:anywhere}
.footer{margin-top:42px;color:var(--muted);font-size:.78rem;text-align:center}
a{color:var(--accent)}
@media (max-width:720px){
  .report{padding:32px 16px 56px}
  .meta-grid{grid-template-columns:1fr 1fr}
  .toc ol{grid-template-columns:1fr}
  .notes{grid-template-columns:1fr}
  .takeaways,.toc,.conclusion{padding:20px}
  .topnav-inner{padding:8px 14px;gap:12px}
  .brand span{display:none}
  .topnav-links a{font-size:.76rem}
  .kpi-grid{grid-template-columns:1fr 1fr}
  .metric-grid{grid-template-columns:1fr}
  .kpi-value{font-size:1.55rem}
  .chart-card{padding:14px 10px 10px}
  .style-dashboard .report,.style-brief .report,.style-academic .report{padding-top:24px}
  .style-dashboard .chapter{padding:18px 16px}
  .style-dashboard h1{font-size:2.2rem}
  .style-academic h1{font-size:1.9rem}
}
@media print{
  body{background:#fff;color:#000}
  .report{max-width:none;padding:0}
  .topnav,.reading-progress,.chart-tabs,.table-tools{display:none}
  .hero{border-bottom:2px solid #000}
  .takeaways,.toc,.methodology,.note-card,.conclusion,.source-item{box-shadow:none;background:#fff;border:1px solid #bbb}
  .kpi-card,.chart-card{box-shadow:none;background:#fff;border:1px solid #bbb;break-inside:avoid}
  .chapter{break-inside:auto}
  .chapter h2{break-after:avoid}
  .cite{background:none;color:#000;border:1px solid #999}
  a{color:#000;text-decoration:none}
}
</style>
</head>
<body class="style-$styleKey">
<div class="reading-progress" id="reading-progress"></div>
$topNavHtml
<div class="report" id="top">
$body
</div>
<script>
(function(){
  var bar=document.getElementById('reading-progress');
  function update(){
    var h=document.documentElement;
    var max=h.scrollHeight-h.clientHeight;
    var p=max>0?h.scrollTop/max:0;
    if(bar) bar.style.width=(p*100).toFixed(1)+'%';
  }
  document.addEventListener('scroll',update,{passive:true});
  window.addEventListener('resize',update);
  update();

  document.querySelectorAll('[data-chart-tabs]').forEach(function(tabs){
    var card=tabs.closest('.chart-card');
    tabs.querySelectorAll('button').forEach(function(btn){
      btn.addEventListener('click',function(){
        var idx=btn.getAttribute('data-series');
        tabs.querySelectorAll('button').forEach(function(b){
          b.classList.toggle('active',b===btn);
        });
        card.querySelectorAll('[data-series-group]').forEach(function(g){
          g.style.display=(idx==='all'||g.getAttribute('data-series-group')===idx)?'':'none';
        });
      });
    });
  });

  document.querySelectorAll('.table-filter').forEach(function(input){
    var table=document.getElementById(input.getAttribute('data-table'));
    if(!table) return;
    input.addEventListener('input',function(){
      var q=input.value.toLowerCase();
      table.querySelectorAll('tbody tr').forEach(function(tr){
        tr.style.display=tr.textContent.toLowerCase().indexOf(q)>=0?'':'none';
      });
    });
  });
})();
</script>
</body>
</html>"""
    }

    private fun renderHtmlBlock(
        block: ReportBlock,
        sources: Map<Int, ResearchSource>,
        blockIndex: Int
    ): String = when (block.type) {
        "bullets" -> "<ul>${block.items.joinToString("") {
            "<li>${richText(it, block.citations, sources)}</li>"
        }}</ul>"
        "metrics" -> buildString {
            append("<div class=\"metric-grid\">")
            block.metrics.orEmpty().forEach { card ->
                append(renderMetricCard(card, sources))
            }
            append("</div>")
        }
        "chart" -> block.chart?.let { chart ->
            renderChart(chart, block.citations, sources, blockIndex)
        }.orEmpty()
        "table" -> buildString {
            val tableId = "table-$blockIndex"
            if (block.rows.size >= 6) {
                append(
                    "<div class=\"table-tools\"><input class=\"table-filter\" " +
                        "data-table=\"$tableId\" placeholder=\"Фильтр по строкам…\"></div>"
                )
            }
            append("<div class=\"table-wrap\"><table class=\"data-table\" id=\"$tableId\"><thead><tr>")
            block.columns.forEach { append("<th>${escapeHtml(it)}</th>") }
            append("</tr></thead><tbody>")
            block.rows.forEach { row ->
                append("<tr>")
                row.forEach { append("<td>${richText(it, emptyList(), sources)}</td>") }
                append("</tr>")
            }
            append("</tbody></table></div>")
        }
        "quote" -> "<blockquote>${richText(block.text, block.citations, sources)}</blockquote>"
        "callout" -> "<div class=\"callout\">${richText(block.text, block.citations, sources)}</div>"
        else -> "<p>${richText(block.text, block.citations, sources)}</p>"
    }

    private fun renderMetricCard(
        card: MetricCard,
        sources: Map<Int, ResearchSource>
    ): String = buildString {
        append("<div class=\"kpi-card\">")
        append("<div class=\"kpi-label\">${escapeHtml(card.label)}</div>")
        append("<div class=\"kpi-value\">${escapeHtml(card.value)}</div>")
        if (card.detail.isNotBlank()) {
            append("<div class=\"kpi-detail\">${richText(card.detail, emptyList(), sources)}</div>")
        }
        card.citation?.let {
            append("<div class=\"kpi-cite\">${citeChip(it, sources)}</div>")
        }
        append("</div>")
    }

    private fun citeChip(number: Int, sources: Map<Int, ResearchSource>): String {
        val source = sources[number]
        return if (source == null) {
            "<span class=\"cite\">$number</span>"
        } else {
            """<a class="cite" href="#source-$number" title="${escapeHtml(cleanSourceTitle(source.title))}">$number</a>"""
        }
    }

    private fun renderChart(
        chart: ChartSpec,
        citations: List<Int>,
        sources: Map<Int, ResearchSource>,
        blockIndex: Int
    ): String {
        val series = chart.series.filter { it.values.isNotEmpty() }.take(5)
        if (series.isEmpty()) return ""
        val maxLen = series.maxOf { it.values.size }.coerceAtMost(14)
        if (maxLen < 2) return ""
        val labels = if (chart.labels.size >= maxLen) {
            chart.labels.take(maxLen)
        } else {
            (1..maxLen).map { it.toString() }
        }
        val values = series.map { item ->
            item.copy(values = item.values.take(maxLen).map { if (it.isFinite()) it else 0.0 })
        }
        val width = 760f
        val height = 340f
        val left = 54f
        val top = 18f
        val right = 18f
        val bottom = 46f
        val plotW = width - left - right
        val plotH = height - top - bottom
        val rawMax = values.flatMap { it.values }.maxOrNull()?.coerceAtLeast(0.0) ?: 0.0
        val maxValue = niceChartMax(rawMax)
        val ticks = 4

        fun xAt(index: Int): Float =
            left + plotW * (index + 0.5f) / labels.size

        fun yAt(value: Double): Float =
            top + plotH - (value / maxValue * plotH).toFloat()

        val chartId = "chart-$blockIndex"
        return buildString {
            append("<div class=\"chart-card\" id=\"$chartId\">")
            append("<div class=\"chart-head\">")
            append("<div class=\"chart-title\">${escapeHtml(chart.title.ifBlank { "Динамика показателей" })}</div>")
            if (citations.isNotEmpty()) {
                append("<div class=\"chart-cites\">")
                citations.forEach { append(citeChip(it, sources)) }
                append("</div>")
            }
            append("</div>")
            if (values.size > 1) {
                append("<div class=\"chart-tabs\" data-chart-tabs>")
                append("<button class=\"active\" data-series=\"all\">Все</button>")
                values.forEachIndexed { index, item ->
                    append(
                        "<button data-series=\"$index\">" +
                            escapeHtml(item.name.ifBlank { "Ряд ${index + 1}" }) +
                            "</button>"
                    )
                }
                append("</div>")
            }
            append(
                "<svg class=\"chart-svg\" viewBox=\"0 0 $width $height\" " +
                    "role=\"img\" aria-label=\"${escapeHtml(chart.title)}\">"
            )
            for (tick in 0..ticks) {
                val value = maxValue * tick / ticks
                val y = yAt(value)
                append(
                    "<line class=\"chart-grid\" x1=\"$left\" y1=\"$y\" " +
                        "x2=\"${width - right}\" y2=\"$y\"></line>"
                )
                append(
                    "<text class=\"chart-axis-label\" x=\"${left - 8}\" y=\"${y + 4}\" " +
                        "text-anchor=\"end\">${formatChartValue(value)}</text>"
                )
            }
            val groupW = plotW / labels.size
            val chartType = chart.type.lowercase()
            if (chartType == "line" || chartType == "area") {
                values.forEachIndexed { seriesIndex, item ->
                    val color = chartColors[seriesIndex % chartColors.size]
                    val points = item.values.mapIndexed { index, value ->
                        "${xAt(index)},${yAt(value)}"
                    }
                    if (chartType == "area" && values.size == 1) {
                        val area = "M${xAt(0)},${top + plotH} L" +
                            points.joinToString(" L") +
                            " L${xAt(item.values.size - 1)},${top + plotH} Z"
                        append("<path d=\"$area\" fill=\"$color\" opacity=\".10\"></path>")
                    }
                    append(
                        "<g data-series-group=\"$seriesIndex\">" +
                            "<polyline points=\"${points.joinToString(" ")}\" fill=\"none\" " +
                            "stroke=\"$color\" stroke-width=\"2.6\" " +
                            "stroke-linejoin=\"round\" stroke-linecap=\"round\"></polyline>"
                    )
                    item.values.forEachIndexed { index, value ->
                        val title = escapeHtml(
                            "${labels.getOrNull(index).orEmpty()}: " +
                                "${formatChartValue(value)}${item.unit}"
                        )
                        append(
                            "<circle class=\"chart-point\" cx=\"${xAt(index)}\" " +
                                "cy=\"${yAt(value)}\" r=\"4.2\" fill=\"$color\">" +
                                "<title>$title</title></circle>"
                        )
                    }
                    append("</g>")
                }
            } else {
                val barW = (groupW * 0.62f / values.size).coerceAtMost(44f)
                values.forEachIndexed { seriesIndex, item ->
                    val color = chartColors[seriesIndex % chartColors.size]
                    append("<g data-series-group=\"$seriesIndex\">")
                    item.values.forEachIndexed { index, value ->
                        val x = xAt(index) - barW * values.size / 2f + seriesIndex * barW
                        val y = yAt(value)
                        val barHeight = (top + plotH - y).coerceAtLeast(0f)
                        val title = escapeHtml(
                            "${labels.getOrNull(index).orEmpty()}: " +
                                "${formatChartValue(value)}${item.unit}"
                        )
                        append(
                            "<rect class=\"chart-bar\" x=\"$x\" y=\"$y\" " +
                                "width=\"${barW - 3f}\" height=\"$barHeight\" rx=\"3\" " +
                                "fill=\"$color\"><title>$title</title></rect>"
                        )
                    }
                    append("</g>")
                }
            }
            val labelStep = kotlin.math.ceil(labels.size / 8.0).toInt().coerceAtLeast(1)
            labels.forEachIndexed { index, label ->
                if (index % labelStep == 0) {
                    append(
                        "<text class=\"chart-x-label\" x=\"${xAt(index)}\" " +
                            "y=\"${height - 16}\" text-anchor=\"middle\">" +
                            escapeHtml(label.take(18)) + "</text>"
                    )
                }
            }
            append("</svg>")
            append("<div class=\"chart-legend\">")
            values.forEachIndexed { index, item ->
                append(
                    "<span><i style=\"background:${chartColors[index % chartColors.size]}\"></i>" +
                        escapeHtml(item.name.ifBlank { "Ряд ${index + 1}" }) +
                        if (item.unit.isNotBlank()) " (${escapeHtml(item.unit)})" else "" +
                        "</span>"
                )
            }
            append("</div>")
            append("</div>")
        }
    }

    private fun chartParagraph(chart: ChartSpec): String {
        val labels = chart.labels
        return buildString {
            if (chart.title.isNotBlank()) {
                append(chart.title)
                append(": ")
            }
            chart.series.take(3).forEachIndexed { seriesIndex, series ->
                if (seriesIndex > 0) append("; ")
                if (series.name.isNotBlank()) {
                    append(series.name)
                    append(" — ")
                }
                append(
                    series.values.mapIndexed { index, value ->
                        val label = labels.getOrNull(index) ?: (index + 1).toString()
                        "$label: ${formatChartValue(value)}${series.unit}"
                    }.joinToString(", ")
                )
            }
        }
    }

    private fun niceChartMax(raw: Double): Double {
        if (raw <= 0.0) return 1.0
        val magnitude = 10.0.pow(kotlin.math.floor(kotlin.math.log10(raw)))
        val normalized = raw / magnitude
        val nice = when {
            normalized <= 1.0 -> 1.0
            normalized <= 2.0 -> 2.0
            normalized <= 5.0 -> 5.0
            else -> 10.0
        }
        return nice * magnitude
    }

    private fun formatChartValue(value: Double): String {
        val rounded = kotlin.math.round(value)
        return if (kotlin.math.abs(value - rounded) < 0.001) {
            rounded.toLong().toString()
        } else {
            String.format(Locale.US, "%.1f", value).trimEnd('0').trimEnd('.')
        }
    }

    // ─────────────────────── DOCX / PPTX ───────────────────────

    private suspend fun renderDocx(
        session: ResearchSession,
        report: ReportDocument,
        sources: List<NumberedSource>,
        version: Int,
        style: String
    ): String? {
        val isBrief = ResearchReportStyle.normalize(style) == ResearchReportStyle.BRIEF
        val sections = mutableListOf<SectionSpec>()
        if (report.executiveSummary.isNotBlank()) {
            sections += SectionSpec(
                heading = "Краткое резюме",
                paragraphs = listOf(report.executiveSummary)
            )
        }
        val keyMetrics = report.keyMetrics.orEmpty()
        if (keyMetrics.isNotEmpty()) {
            sections += SectionSpec(
                heading = "Ключевые цифры",
                bullets = keyMetrics.map { card ->
                    buildString {
                        append("${card.value} — ${card.label}")
                        if (card.detail.isNotBlank()) append(": ${card.detail}")
                        card.citation?.let { append(" [$it]") }
                    }
                }
            )
        }
        if (!isBrief && report.methodology.isNotBlank()) {
            sections += SectionSpec(
                heading = "Методология",
                paragraphs = listOf(report.methodology)
            )
        }
        if (!isBrief) report.sections.forEach { section ->
            val paragraphs = mutableListOf<String>()
            val bullets = mutableListOf<String>()
            val tables = mutableListOf<TableSpec>()
            section.blocks.forEach { block ->
                when (block.type) {
                    "bullets" -> block.items.forEach {
                        bullets += "$it${citations(block.citations)}"
                    }
                    "metrics" -> block.metrics.orEmpty().forEach { card ->
                        bullets += buildString {
                            append("${card.value} — ${card.label}")
                            if (card.detail.isNotBlank()) append(": ${card.detail}")
                            card.citation?.let { append(" [$it]") }
                        }
                    }
                    "chart" -> block.chart?.let { chart ->
                        paragraphs += chartParagraph(chart)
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
        if (!isBrief && report.contradictions.isNotBlank()) {
            sections += SectionSpec(
                heading = "Противоречия",
                paragraphs = listOf(report.contradictions)
            )
        }
        if (!isBrief && report.limitations.isNotBlank()) {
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
            "[${entry.number}] ${cleanSourceTitle(entry.source.title)} — ${entry.source.url}"
        }
        if (sourceParagraphs.isNotEmpty()) {
            sections += SectionSpec(heading = "Источники", paragraphs = sourceParagraphs)
        }

        val spec = DocumentSpec(
            operation = "create",
            format = "docx",
            path = "research/${session.id}/reports/${reportFileName("docx", version)}",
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
        sources: List<NumberedSource>,
        version: Int,
        style: String
    ): String? {
        val isBrief = ResearchReportStyle.normalize(style) == ResearchReportStyle.BRIEF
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
        val keyMetrics = report.keyMetrics.orEmpty()
        if (keyMetrics.isNotEmpty()) {
            slides += SlideSpec(
                title = "Ключевые цифры",
                bullets = keyMetrics.map { card ->
                    buildString {
                        append("${card.value} — ${card.label}")
                        if (card.detail.isNotBlank()) append(": ${card.detail}")
                    }
                }
            )
        }
        if (!isBrief) report.sections.take(8).forEach { section ->
            val points = section.blocks.flatMap { block ->
                when (block.type) {
                    "bullets" -> block.items
                    "metrics" -> block.metrics.orEmpty().map { card ->
                        "${card.value} — ${card.label}"
                    }
                    "chart" -> listOfNotNull(
                        block.chart?.let { chartParagraph(it) }
                    )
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
            path = "research/${session.id}/reports/${reportFileName("pptx", version)}",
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
        sources: List<NumberedSource>,
        version: Int
    ): String? {
        val sourceNumbers = session.sources.mapIndexed { index, source ->
            source.id to (index + 1)
        }.toMap()
        val summaryRows = mutableListOf<List<Any?>>()
        summaryRows += listOf("Краткое резюме", report.executiveSummary)
        report.keyMetrics.orEmpty().forEach { card ->
            summaryRows += listOf(
                "Ключевая цифра: ${card.label}",
                "${card.value}${if (card.detail.isNotBlank()) " — ${card.detail}" else ""}"
            )
        }
        if (report.methodology.isNotBlank()) {
            summaryRows += listOf("Методология", report.methodology)
        }
        report.sections.forEach { section ->
            val text = section.blocks.joinToString("\n") { block ->
                when (block.type) {
                    "bullets" -> block.items.joinToString("\n") { "• $it" }
                    "metrics" -> block.metrics.orEmpty().joinToString("\n") {
                        "${it.value} — ${it.label}"
                    }
                    "chart" -> block.chart?.let { chartParagraph(it) }.orEmpty()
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
                cleanSourceTitle(entry.source.title),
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
        val dataRows = session.dataPoints.orEmpty().map { point ->
            listOf<Any?>(
                point.id,
                point.label,
                point.value,
                point.numericValue,
                point.unit,
                point.period,
                point.geography,
                sourceNumbers[point.sourceId] ?: ""
            )
        }
        val sheets = mutableListOf(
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
        if (dataRows.isNotEmpty()) {
            sheets += SheetSpec(
                name = "Цифры",
                columns = listOf(
                    ColumnSpec("ID"),
                    ColumnSpec("Показатель"),
                    ColumnSpec("Значение"),
                    ColumnSpec("Число", type = "number"),
                    ColumnSpec("Единица"),
                    ColumnSpec("Период"),
                    ColumnSpec("География"),
                    ColumnSpec("Источник", type = "integer")
                ),
                rows = dataRows
            )
        }
        val spec = DocumentSpec(
            operation = "create",
            format = "xlsx",
            path = "research/${session.id}/reports/${reportFileName("xlsx", version)}",
            title = report.title,
            locale = report.language,
            content = DocumentContent(sheets = sheets)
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
        sources: List<NumberedSource>,
        version: Int,
        style: String
    ): String? {
        return runCatching {
            val isBrief = ResearchReportStyle.normalize(style) == ResearchReportStyle.BRIEF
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
            val keyMetrics = report.keyMetrics.orEmpty()
            if (keyMetrics.isNotEmpty()) {
                drawText("Ключевые цифры", headingPaint)
                keyMetrics.forEach { card ->
                    drawText(
                        "${card.value} — ${card.label}" +
                            if (card.detail.isNotBlank()) ": ${card.detail}" else "",
                        textPaint
                    )
                }
            }
            if (!isBrief && report.methodology.isNotBlank()) {
                drawText("Методология", headingPaint)
                drawText(report.methodology, textPaint)
            }
            if (!isBrief) report.sections.forEach { section ->
                drawText(section.heading, headingPaint)
                section.blocks.forEach { block ->
                    when (block.type) {
                        "bullets" -> block.items.forEach {
                            drawText("• $it${citations(block.citations)}", textPaint)
                        }
                        "metrics" -> block.metrics.orEmpty().forEach { card ->
                            drawText("${card.value} — ${card.label}", textPaint)
                        }
                        "chart" -> block.chart?.let {
                            drawText(chartParagraph(it), textPaint)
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
            if (!isBrief && report.contradictions.isNotBlank()) {
                drawText("Противоречия", headingPaint)
                drawText(report.contradictions, textPaint)
            }
            if (!isBrief && report.limitations.isNotBlank()) {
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
            repository.saveReportBytes(session.id, "pdf", output.toByteArray(), version)
        }.getOrNull()
    }

    // ─────────────────────── helpers ───────────────────────

    private fun reportFileName(format: String, version: Int): String =
        if (version <= 1) "report.$format" else "report-v$version.$format"

    private fun citations(numbers: List<Int>): String =
        if (numbers.isEmpty()) "" else " " + numbers.joinToString(" ") { "[$it]" }

    private fun withCitations(text: String, numbers: List<Int>): String {
        val body = text.trim()
        if (numbers.isEmpty()) return body
        val missing = numbers.filterNot { body.contains("[$it]") }
        return if (missing.isEmpty()) {
            body
        } else {
            "$body ${missing.joinToString(" ") { "[$it]" }}"
        }
    }

    private fun mdCell(value: String): String = value
        .replace("|", "\\|")
        .replace("\n", " ")
        .trim()

    private fun summaryPoints(text: String, limit: Int = 5): List<String> {
        val cleaned = text.replace("\r", "").trim()
        if (cleaned.isBlank()) return emptyList()
        val lines = cleaned.split(Regex("\\n+"))
            .map { cleanSummaryPoint(it) }
            .filter { it.length > 24 }
        val points = if (lines.size >= 2) {
            lines.take(limit)
        } else {
            cleaned.split(Regex("(?<=[.!?])\\s+"))
                .map { cleanSummaryPoint(it) }
                .filter { it.length > 24 }
                .take(limit)
        }
        return if (points.size >= 2) points else listOf(cleanSummaryPoint(cleaned).take(600))
    }

    private fun cleanSummaryPoint(raw: String): String {
        var value = raw.trim()
            .replace(Regex("^[-–—•*\\s]+"), "")
            .replace(Regex("\\s+\\d{1,3}\\s+\\.$"), ".")
            .replace(Regex("\\s+"), " ")
            .trim()
        val leadingCitations = Regex("^((?:\\[\\d{1,3}]\\s*)+)(.*)$").find(value)
        if (leadingCitations != null && leadingCitations.groupValues[2].isNotBlank()) {
            value = leadingCitations.groupValues[2].trim() + " " +
                leadingCitations.groupValues[1].trim()
        }
        return value
    }

    private fun questionLine(title: String, subtitle: String, question: String): String? {
        val value = question.trim()
        if (value.isBlank()) return null
        if (title.contains(value, ignoreCase = true)) return null
        if (subtitle.contains(value, ignoreCase = true)) return null
        return value
    }

    private fun readingMinutes(report: ReportDocument): Int {
        val text = buildString {
            append(report.title).append(' ')
            append(report.executiveSummary).append(' ')
            append(report.methodology).append(' ')
            report.sections.forEach { section ->
                append(section.heading).append(' ')
                section.blocks.forEach { block ->
                    append(block.text).append(' ')
                    append(block.items.joinToString(" ")).append(' ')
                    append(block.rows.joinToString(" ") { it.joinToString(" ") }).append(' ')
                }
            }
            append(report.contradictions).append(' ')
            append(report.limitations).append(' ')
            append(report.conclusion)
        }
        val words = text.split(Regex("\\s+")).count { it.isNotBlank() }
        return (words / 180).coerceAtLeast(1)
    }

    private fun richText(
        text: String,
        citations: List<Int>,
        sources: Map<Int, ResearchSource>
    ): String {
        var html = escapeHtml(text.trim())
        html = html.replace(Regex("(?m)^#{1,6}\\s*"), "")
        html = html.replace(Regex("!\\[([^\\]]*)]\\(([^)]*)\\)"), "")
        html = html.replace(Regex("\\*\\*(.+?)\\*\\*")) {
            "<strong>${it.groupValues[1]}</strong>"
        }
        html = html.replace(
            Regex("(?<![\\p{L}\\p{N}*])\\*([^*\\n]{1,400})\\*(?![*])")
        ) {
            "<em>${it.groupValues[1]}</em>"
        }
        html = html.replace(
            Regex("(?<![\\p{L}\\p{N}_])_([^_\\n]{1,400})_(?![\\p{L}\\p{N}_])")
        ) {
            "<em>${it.groupValues[1]}</em>"
        }
        html = html.replace(Regex("`([^`\\n]+)`")) {
            "<code>${it.groupValues[1]}</code>"
        }
        html = html.replace(
            Regex("\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)")
        ) {
            """<a href="${it.groupValues[2]}" target="_blank" rel="noopener noreferrer">${it.groupValues[1]}</a>"""
        }
        html = html.replace(Regex("\\[([0-9]+)]")) { match ->
            val number = match.groupValues[1].toIntOrNull()
            val source = number?.let { sources[it] }
            if (number == null || source == null) {
                match.value
            } else {
                val title = escapeHtml(cleanSourceTitle(source.title))
                """<a class="cite" href="#source-$number" title="$title">$number</a>"""
            }
        }
        html = html.replace(Regex("\\s+\\d{1,3}\\s+\\.(?=\\s|$)"), ".")
        val missing = citations.filterNot { text.contains("[$it]") }
        if (missing.isNotEmpty()) {
            html += " " + missing.joinToString(" ") { number ->
                val source = sources[number]
                if (source == null) {
                    "<span class=\"cite\">$number</span>"
                } else {
                    """<a class="cite" href="#source-$number" title="${escapeHtml(cleanSourceTitle(source.title))}">$number</a>"""
                }
            }
        }
        return html.replace("\n", "<br>")
    }

    private fun sourceDomain(source: ResearchSource): String {
        if (source.site.isNotBlank()) return source.site
        return runCatching {
            java.net.URI(source.url).host?.removePrefix("www.").orEmpty()
        }.getOrDefault(source.url.take(80))
    }

    private fun splitPoints(text: String, limit: Int): List<String> {
        return text.split(Regex("(?<=[.!?])\\s+"))
            .map { it.trim() }
            .filter { it.length > 30 }
            .take(limit)
            .ifEmpty { listOf(text.take(200)) }
    }

    private fun cleanSourceTitle(raw: String): String {
        var value = raw.trim()
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
        value = value.replace(Regex("&#x([0-9a-fA-F]+);")) { match ->
            match.groupValues[1].toIntOrNull(16)
                ?.let { code -> String(Character.toChars(code)) }
                ?: match.value
        }
        value = value.replace(Regex("&#([0-9]+);")) { match ->
            match.groupValues[1].toIntOrNull()
                ?.let { code -> String(Character.toChars(code)) }
                ?: match.value
        }
        val parts = value.split(Regex("\\s+[-|–—]\\s+"))
        if (parts.size >= 3 &&
            parts.last().equals(parts[parts.size - 2], ignoreCase = true)
        ) {
            value = parts.dropLast(1).joinToString(" - ")
        }
        return value.replace(Regex("\\s+"), " ").trim().take(200)
    }

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private fun sourcesWord(count: Int, language: String): String {
        if (language.lowercase().startsWith("en")) {
            return if (count == 1) "source" else "sources"
        }
        val mod100 = count % 100
        val mod10 = count % 10
        return when {
            mod100 in 11..14 -> "источников"
            mod10 == 1 -> "источник"
            mod10 in 2..4 -> "источника"
            else -> "источников"
        }
    }

    private fun formatDate(timestamp: Long): String =
        SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(timestamp))
}
