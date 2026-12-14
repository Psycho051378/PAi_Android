package com.pai.android.agent.research

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchPromptCleanerTest {

    private val question =
        "изучи динамику цен на память ddr5 в 2025/2026 гг., и перспективы на 2027. " +
            "составь интерактивный отчёт в html"

    private val questions = listOf(
        "Что такое DDR5 и чем она отличается от DDR4 и HBM",
        "Какова фактическая динамика цен на DDR5 в 2025 и 2026 годах",
        "Какие данные и прогнозы по DRAM и DDR5 уже есть",
        "Как распределены рынки DRAM между Samsung, SK Hynix и Micron",
        "Какие факторы спроса определяют цены на DDR5",
        "Какие риски и ограничения нужно учесть",
        "Какие сценарии и прогнозы на 2027 год существуют"
    )

    private val profile = ResearchTopicProfiler.heuristic(question, questions)

    @Test
    fun stripsReportInstructionsFromTitle() {
        assertEquals(
            "Динамика цен на память ddr5 в 2025/2026 гг., и перспективы на 2027",
            ResearchPromptCleaner.distill(question)
        )
    }

    @Test
    fun profileKeepsTopicAndRejectsOffTopicSources() {
        assertTrue(
            ResearchTopicProfiler.matches(
                "Цены на DDR5 выросли на 20%",
                profile,
                question
            )
        )
        assertTrue(
            ResearchTopicProfiler.matches(
                "DRAM market outlook 2026",
                profile,
                question
            )
        )
        assertFalse(
            ResearchTopicProfiler.matches(
                "Российский рынок стали в 2026 году: динамика и прогнозы",
                profile,
                question
            )
        )
        assertFalse(
            ResearchTopicProfiler.matches(
                "Макроэкономический прогноз 2026-2028",
                profile,
                question
            )
        )
    }

    @Test
    fun profileDoesNotLeakMemoryTermsToOtherDomains() {
        val evQuestion = "рынок электромобилей в России 2026"
        val evProfile = ResearchTopicProfiler.heuristic(
            evQuestion,
            listOf("Какие электромобили продаются в России", "Какие модели лидируют")
        )
        assertTrue(
            ResearchTopicProfiler.matches(
                "Продажи электромобилей выросли",
                evProfile,
                evQuestion
            )
        )
        assertFalse(
            ResearchTopicProfiler.matches(
                "DRAM market outlook 2026",
                evProfile,
                evQuestion
            )
        )
    }

    @Test
    fun profilesCoverForestAndInsuranceDomains() {
        val forestQuestion = "лесной фонд России: вырубка и лесовосстановление"
        val forestProfile = ResearchTopicProfiler.heuristic(
            forestQuestion,
            listOf(
                "Как менялась вырубка леса",
                "Как росло лесовосстановление и какие породы высаживают",
                "Какие регионы лидируют по лесному фонду"
            )
        )
        assertTrue(
            ResearchTopicProfiler.matches(
                "Лесовосстановление выросло на 10%",
                forestProfile,
                forestQuestion
            )
        )
        assertFalse(
            ResearchTopicProfiler.matches(
                "Курс доллара вырос на 2%",
                forestProfile,
                forestQuestion
            )
        )

        val insuranceQuestion = "рынок страхования жизни в России: премии и выплаты"
        val insuranceProfile = ResearchTopicProfiler.heuristic(
            insuranceQuestion,
            listOf(
                "Как росли страховые премии",
                "Какие страховщики лидируют",
                "Какие риски у рынка страхования"
            )
        )
        assertTrue(
            ResearchTopicProfiler.matches(
                "Страховые премии выросли на 12%",
                insuranceProfile,
                insuranceQuestion
            )
        )
        assertFalse(
            ResearchTopicProfiler.matches(
                "Цены на DDR5 выросли",
                insuranceProfile,
                insuranceQuestion
            )
        )
    }

    @Test
    fun headingsAreDerivedFromQuestions() {
        assertTrue(
            ResearchTopicProfiler.headingFromQuestion(
                "Какие факторы спроса определяют цены на DDR5",
                "ru"
            ).startsWith("Факторы спроса")
        )
        assertTrue(
            ResearchTopicProfiler.headingFromQuestion(
                "Какие ключевые риски, ограничения и противоречия нужно учесть: детали",
                "ru"
            ).contains("риски")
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
    fun catchesSystemPromptArtifacts() {
        assertTrue(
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
