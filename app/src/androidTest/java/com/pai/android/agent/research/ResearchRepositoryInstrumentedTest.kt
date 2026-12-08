package com.pai.android.agent.research

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.runtime.DebugAgentEntryPoint
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ResearchRepositoryInstrumentedTest {

    private val created = mutableListOf<String>()

    private val repository: ResearchRepository by lazy {
        val context = ApplicationProvider.getApplicationContext<Context>()
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            DebugAgentEntryPoint::class.java
        ).researchRepository()
    }

    @After
    fun cleanup() {
        created.forEach { repository.delete(it) }
    }

    @Test
    fun sessionSourcesAndReportsPersist() {
        val session = repository.create(
            ResearchBrief(
                question = "Тестовое исследование",
                depth = "quick",
                formats = listOf("md", "html")
            )
        )
        created += session.id

        val source = ResearchSource(
            id = "S1",
            url = "https://example.com/article",
            canonicalUrl = "https://example.com/article",
            title = "Example article",
            site = "example.com"
        )
        val contentFile = repository.saveSourceText(session.id, "S1", "Текст источника")
        repository.save(
            session.copy(
                sources = listOf(source.copy(contentFile = contentFile, charCount = 14)),
                evidence = listOf(
                    ResearchEvidence(
                        id = "E1",
                        sourceId = "S1",
                        questionId = "q1",
                        quote = "Текст источника",
                        claim = "Утверждение"
                    )
                )
            )
        )

        val loaded = repository.load(session.id)
        assertNotNull(loaded)
        assertEquals(1, loaded!!.sources.size)
        assertEquals(1, loaded.evidence.size)
        assertEquals("Текст источника", repository.readSourceText(session.id, loaded.sources[0]))

        val reportPath = repository.saveReportText(session.id, "md", "# Отчёт")
        assertTrue(File(repository.absoluteReportPath(reportPath).path).isFile)
        assertTrue(repository.listSummaries().any { it.id == session.id })
    }
}
