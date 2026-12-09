package com.pai.android.agent.research

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchPromptCleanerTest {

    private val question =
        "изучи динамику цен на память ddr5 в 2025/2026 гг., и перспективы на 2027. " +
            "составь интерактивный отчёт в html"

    @Test
    fun stripsReportInstructionsFromTitle() {
        assertEquals(
            "Динамика цен на память DDR5 в 2025/2026 гг., и перспективы на 2027",
            ResearchPromptCleaner.distill(question)
        )
    }

    @Test
    fun keepsTopicAndRejectsOffTopicSources() {
        assertTrue(
            ResearchPromptCleaner.matchesTopic(
                "Цены на DDR5 выросли на 20%",
                question
            )
        )
        assertTrue(
            ResearchPromptCleaner.matchesTopic(
                "DRAM market outlook 2026",
                question
            )
        )
        assertFalse(
            ResearchPromptCleaner.matchesTopic(
                "Российский рынок стали в 2026 году: динамика и прогнозы",
                question
            )
        )
        assertFalse(
            ResearchPromptCleaner.matchesTopic(
                "Макроэкономический прогноз 2026-2028",
                question
            )
        )
    }

    @Test
    fun stripsEnglishReportInstructions() {
        assertEquals(
            "DDR5 prices in 2026",
            ResearchPromptCleaner.distill(
                "research DDR5 prices in 2026 and make an interactive HTML report"
            )
        )
    }

    @Test
    fun prioritizesNamedAnalystsInSearchTerms() {
        val forecastQuestion =
            "Какие данные и прогнозы уже есть по 2026 году: квартальные траектории " +
                "контрактных цен, ожидаемые темпы роста или снижения, и насколько " +
                "оценки TrendForce, Counterpoint, Omdia и брокерских аналитиков " +
                "совпадают или расходятся?"
        val terms = ResearchPromptCleaner.searchTerms(forecastQuestion)
        assertTrue(
            terms.take(4).containsAll(listOf("trendforce", "counterpoint", "omdia"))
        )
    }

    @Test
    fun catchesSystemPromptArtifacts() {        assertTrue(
            ResearchPromptCleaner.isArtifactText(
                "assistant_avoids_unverified_numbers: не подставляет курсы " +
                    "(confidence: 0,90, tags: assistant_behavior,data_quality)"
            )
        )
        assertFalse(
            ResearchPromptCleaner.isArtifactText(
                "Контрактные цены DDR5 выросли на 20% за квартал."
            )
        )
    }
}
