package com.pai.android.agent.research

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.runtime.DebugAgentEntryPoint
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReportRendererInstrumentedTest {

    private val sessionId = "renderer-test-session"

    private val repository: ResearchRepository by lazy {
        val context = ApplicationProvider.getApplicationContext<Context>()
        entry(context).researchRepository()
    }

    private val renderer: ReportRenderer by lazy {
        val context = ApplicationProvider.getApplicationContext<Context>()
        entry(context).reportRenderer()
    }

    private fun entry(context: Context): DebugAgentEntryPoint =
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            DebugAgentEntryPoint::class.java
        )

    @After
    fun cleanup() {
        repository.delete(sessionId)
    }

    private fun sampleSession(): ResearchSession {
        val source = ResearchSource(
            id = "S1",
            url = "https://example.com/report",
            canonicalUrl = "https://example.com/report",
            title = "Example report",
            site = "example.com"
        )
        return ResearchSession(
            id = sessionId,
            brief = ResearchBrief(
                question = "Тестовый вопрос",
                formats = listOf("md", "html")
            ),
            sources = listOf(source),
            report = ReportDocument(
                title = "Тестовый отчёт",
                executiveSummary = "Краткое резюме.",
                methodology = "Открытые источники.",
                sections = listOf(
                    ReportSection(
                        heading = "Выводы",
                        blocks = listOf(
                            ReportBlock(
                                type = "paragraph",
                                text = "Подтверждённый факт.",
                                citations = listOf(1)
                            )
                        )
                    )
                ),
                conclusion = "Итог.",
                language = "ru"
            )
        )
    }

    @Test
    fun markdownAndHtmlContainCitationsAndSources() {
        val session = sampleSession()
        val sources = session.sources.mapIndexed { index, source ->
            ReportRenderer.NumberedSource(index + 1, source)
        }
        val markdown = renderer.renderMarkdown(session.report!!, sources)
        assertTrue(markdown.contains("# Тестовый отчёт"))
        assertTrue(markdown.contains("Подтверждённый факт. [1]"))
        assertTrue(markdown.contains("https://example.com/report"))

        val html = renderer.renderHtml(session.report!!, sources)
        assertTrue(html.contains("<!doctype html>"))
        assertTrue(html.contains("href=\"#source-1\""))
        assertTrue(html.contains("https://example.com/report"))
    }

    @Test
    fun htmlFormatsMarkdownAndSkipsRepeatedQuestion() {
        val session = sampleSession()
        val sources = session.sources.mapIndexed { index, source ->
            ReportRenderer.NumberedSource(index + 1, source)
        }
        val report = session.report!!.copy(
            title = "Исследование: Тестовый вопрос",
            subtitle = "Дайджест подтверждённых фрагментов",
            executiveSummary = "Первый подтверждённый факт из источника [1].\n" +
                "Второй *важный* факт также подтверждён источником [1]."
        )

        val html = renderer.renderHtml(report, sources, "Тестовый вопрос")
        assertFalse(html.contains("class=\"question\""))
        assertTrue(html.contains("<em>важный</em>"))
        assertFalse(html.contains("*важный*"))
        assertTrue(html.contains("<li>Первый подтверждённый факт"))
        assertTrue(html.contains("<li>Второй "))

        val markdown = renderer.renderMarkdown(report, sources, "Тестовый вопрос")
        assertFalse(markdown.contains("Вопрос исследования"))
        assertTrue(markdown.contains("Первый подтверждённый факт"))
        assertTrue(markdown.contains("Второй *важный* факт"))
    }

    @Test
    fun renderAllWritesDocxPptxAndPdf() = runBlocking {
        val session = sampleSession().copy(
            brief = ResearchBrief(
                question = "Тестовый вопрос",
                formats = listOf("docx", "pptx", "pdf", "xlsx")
            )
        )
        val result = renderer.renderAll(session)
        assertTrue("errors: ${result.errors}", result.errors.isEmpty())
        assertTrue(result.reports.containsKey("docx"))
        assertTrue(result.reports.containsKey("pptx"))
        assertTrue(result.reports.containsKey("pdf"))
        assertTrue(result.reports.containsKey("xlsx"))
        result.reports.values.forEach { path ->
            val file = repository.absoluteReportPath(path)
            assertTrue("empty or missing $path", file.isFile && file.length() > 0)
        }
    }

    @Test
    fun htmlStylesChangeLayoutAndBriefSkipsChapters() {
        val session = sampleSession()
        val sources = session.sources.mapIndexed { index, source ->
            ReportRenderer.NumberedSource(index + 1, source)
        }
        val report = session.report!!

        ResearchReportStyle.all.forEach { style ->
            val html = renderer.renderHtml(report, sources, style = style)
            assertTrue("$style body class", html.contains("<body class=\"style-$style\">"))
        }

        val brief = renderer.renderHtml(report, sources, style = ResearchReportStyle.BRIEF)
        assertFalse(brief.contains("id=\"section-1\""))
        assertFalse(brief.contains("class=\"toc\""))
        assertTrue(brief.contains("Краткое резюме"))
        assertTrue(brief.contains("class=\"sources\""))
        assertTrue(brief.contains("Итог."))

        val dashboard = renderer.renderHtml(report, sources, style = ResearchReportStyle.DASHBOARD)
        assertTrue(dashboard.contains("id=\"section-1\""))
        assertTrue(dashboard.contains("<h2>Выводы</h2>"))
    }

    @Test
    fun briefMarkdownKeepsSummaryAndDropsChapters() {
        val session = sampleSession()
        val sources = session.sources.mapIndexed { index, source ->
            ReportRenderer.NumberedSource(index + 1, source)
        }
        val brief = renderer.renderMarkdown(
            session.report!!,
            sources,
            style = ResearchReportStyle.BRIEF
        )
        assertTrue(brief.contains("Краткое резюме"))
        assertTrue(brief.contains("Итог."))
        assertFalse(brief.contains("## Выводы"))
        assertFalse(brief.contains("## Методология"))
    }

    @Test
    fun renderAllWritesMdAndHtml() = runBlocking {
        val session = sampleSession()
        val result = renderer.renderAll(session)
        assertTrue(result.errors.isEmpty())
        assertTrue(result.reports.containsKey("md"))
        assertTrue(result.reports.containsKey("html"))
        result.reports.values.forEach { path ->
            assertTrue(File(repository.absoluteReportPath(path).path).isFile)
        }
    }
}
