package com.pai.android.agent.research

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.runtime.DebugAgentEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ResearchFallbackInstrumentedTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val entry = EntryPointAccessors.fromApplication(
        context.applicationContext,
        DebugAgentEntryPoint::class.java
    )
    private val coordinator = entry.researchCoordinator()
    private val renderer = entry.reportRenderer()

    @Test
    fun fallbackReportIsReadableStructuredAndCitesSources() {
        val session = fallbackSession()
        val outline = ResearchOutline(
            title = "Исследование: ev market 2026",
            sections = listOf(
                ResearchOutlineSection("Контекст и ключевые определения", listOf("q1")),
                ResearchOutlineSection("Ключевые факты и цифры", listOf("q2")),
                ResearchOutlineSection("Участники и сравнение", listOf("q3")),
                ResearchOutlineSection("Риски и ограничения", listOf("q4"))
            )
        )

        val report = coordinator.fallbackReport(session, outline)

        assertEquals("Исследование: ev market 2026", report.title)
        assertTrue(report.subtitle, report.subtitle.contains("4 источников"))
        assertTrue(report.contradictions.isBlank())
        assertTrue(report.conclusion, report.conclusion.contains("4 источника"))
        assertTrue(report.conclusion, report.conclusion.contains("10 подтверждённых фрагментов"))

        val points = report.executiveSummary.lines().filter { it.isNotBlank() }
        assertEquals(3, points.size)
        assertTrue(points.toString(), points.none { it.contains("Здесь только") })
        assertTrue(points.toString(), points.any { it.contains("29,86%") })
        assertTrue(points.toString(), points.any { it.startsWith("«") })

        report.sections.forEach { section ->
            assertTrue(section.blocks.isNotEmpty())
            assertTrue(
                section.blocks.any { it.type == "bullets" || it.type == "chart" }
            )
        }
        assertTrue(report.keyMetrics.orEmpty().isNotEmpty())
        assertTrue(
            report.keyMetrics.orEmpty().any {
                it.value == "15%" && it.detail.contains("2026")
            }
        )
        assertTrue(
            report.sections.sumOf { section ->
                section.blocks.count { it.type == "chart" }
            } > 0
        )

        val numbered = session.sources.mapIndexed { index, source ->
            ReportRenderer.NumberedSource(index + 1, source)
        }
        val html = renderer.renderHtml(report, numbered, session.brief.question)
        assertFalse(html.contains("class=\"question\""))
        assertFalse(html.contains("**"))
        assertFalse(html.contains("](http"))
        assertTrue(html.contains("<ul><li>"))
        assertTrue(html.contains("class=\"cite\""))
        assertTrue(html.contains("kpi-grid"))
        assertTrue(html.contains("chart-card"))
        assertTrue(html.contains("chart-svg"))
    }

    @Test
    fun revisionCreatesVersionedReport() = runBlocking {
        val repository = entry.researchRepository()
        val renderer = entry.reportRenderer()
        val outline = ResearchOutline(
            title = "Исследование: ev market 2026",
            sections = listOf(
                ResearchOutlineSection("Контекст и ключевые определения", listOf("q1")),
                ResearchOutlineSection("Ключевые факты и цифры", listOf("q2")),
                ResearchOutlineSection("Участники и сравнение", listOf("q3")),
                ResearchOutlineSection("Риски и ограничения", listOf("q4"))
            )
        )
        val base = fallbackSession().copy(
            id = "revision-test",
            status = ResearchStatus.COMPLETED,
            outline = outline
        )
        val prepared = base.copy(report = coordinator.fallbackReport(base, outline))
        repository.save(prepared)
        try {
            renderer.renderAll(prepared, version = 1)
            val revised = coordinator.revise(
                "revision-test",
                "Добавь больше цифр и сравни регионы"
            )
            assertEquals(ResearchStatus.COMPLETED, revised.status)
            val revision = revised.revisions.orEmpty().single()
            assertEquals(2, revision.version)
            val htmlPath = revised.reports["html"].orEmpty()
            assertTrue(htmlPath, htmlPath.endsWith("report-v2.html"))
            assertTrue(repository.absoluteReportPath(htmlPath).isFile)
            assertTrue(
                repository.absoluteReportPath(
                    "research/revision-test/reports/report.html"
                ).isFile
            )
            val zip = repository.exportZip("revision-test")
            assertTrue(zip != null && zip.length() > 0)
        } finally {
            repository.delete("revision-test")
        }
    }

    private fun fallbackSession(): ResearchSession {
        val sources = listOf(
            source("S1", "https://www.iea.org/reports/global-ev-outlook-2026", "Trends in electric cars", "iea.org"),
            source("S2", "https://www.evcalc.ru/articles/ev-market-2026-results.html", "Рынок электромобилей России 2026", "evcalc.ru"),
            source("S3", "https://evcalc.ru/articles/ev-sales-statistics-2026.html", "Продажи электромобилей в России", "evcalc.ru"),
            source("S4", "https://example.com/ev-market", "Electric Car Markets in a Time of Uncertainty", "example.com")
        )
        val questions = listOf(
            ResearchQuestion("q1", "ev market 2026", evidenceIds = listOf("E2", "E6", "E10")),
            ResearchQuestion("q2", "ev market 2026 — ключевые факты и цифры", evidenceIds = listOf("E3", "E7")),
            ResearchQuestion("q3", "ev market 2026 — участники и сравнение", evidenceIds = listOf("E4", "E8")),
            ResearchQuestion("q4", "ev market 2026 — риски и ограничения", evidenceIds = listOf("E5", "E9"))
        )
        val evidence = listOf(
            evidence("E1", "S1", "q1", "Здесь только факты: продажи по месяцам, по брендам, по регионам."),
            evidence("E2", "S1", "q1", "The electric car market reached new highs in 2025, growing by 20% from 2024 to exceed 20 million sales, in line with expectations in the Global EV Outlook."),
            evidence("E3", "S2", "q2", "По прогнозу Research and Markets, российский рынок электромобилей будет расти со среднегодовым темпом 29,86% и достигнет $3,12 млрд к 2031 году."),
            evidence("E4", "S3", "q3", "На рынке представлены основные игроки, дистрибьюторы и сервисные сети, конкуренция усиливается."),
            evidence("E5", "S4", "q4", "In a growing number of countries, the electric car sales share has recently surpassed 10%, and progress has been faster than in the largest EV markets."),
            evidence("E6", "S2", "q1", "Российский рынок электромобилей растёт за счёт новых моделей, расширения зарядной инфраструктуры и мер поддержки."),
            evidence("E7", "S3", "q2", "Продажи по месяцам показывают устойчивую динамику, доля рынка и структура спроса постепенно меняются."),
            evidence("E8", "S4", "q3", "The report is complemented by updated versions of two online tools: the Global EV Data Explorer and the Global EV Policy Explorer."),
            evidence("E9", "S1", "q4", "2026 sales are estimated based on market trends through the first quarter of 2026."),
            evidence("E10", "S4", "q1", "This short report aims to provide market and policy updates from the second quarter of 2026.")
        )
        return ResearchSession(
            id = "fallback-test",
            brief = ResearchBrief(
                question = "ev market 2026",
                formats = listOf("html")
            ),
            questions = questions,
            sources = sources,
            evidence = evidence,
            dataPoints = listOf(
                dataPoint("D1", "Доля рынка", "10%", 10.0, "%", "2024", "S1", "q2"),
                dataPoint("D2", "Доля рынка", "12,5%", 12.5, "%", "2025", "S3", "q2"),
                dataPoint("D3", "Доля рынка", "15%", 15.0, "%", "2026", "S4", "q2"),
                dataPoint("D4", "Продажи электромобилей", "20 млн", 20.0, "млн", "2025", "S1", "q1")
            )
        )
    }

    private fun source(id: String, url: String, title: String, site: String) = ResearchSource(
        id = id,
        url = url,
        canonicalUrl = url,
        title = title,
        site = site
    )

    private fun evidence(
        id: String,
        sourceId: String,
        questionId: String,
        text: String
    ) = ResearchEvidence(
        id = id,
        sourceId = sourceId,
        questionId = questionId,
        quote = text,
        claim = text
    )

    private fun dataPoint(
        id: String,
        label: String,
        value: String,
        numeric: Double,
        unit: String,
        period: String,
        sourceId: String,
        questionId: String
    ) = ResearchDataPoint(
        id = id,
        label = label,
        value = value,
        numericValue = numeric,
        unit = unit,
        period = period,
        sourceId = sourceId,
        questionId = questionId,
        quote = label
    )
}
