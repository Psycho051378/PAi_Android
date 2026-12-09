package com.pai.android.agent.research

import java.util.UUID

/**
 * Состояние глубокого исследования. Хранится в workspace/research/<id>/session.json,
 * поэтому исследование переживает перезапуск процесса и может быть продолжено.
 */
data class ResearchSession(
    val id: String = UUID.randomUUID().toString(),
    val brief: ResearchBrief,
    val status: String = ResearchStatus.QUEUED,
    val stage: String = ResearchStage.BRIEF,
    val progress: Float = 0f,
    val message: String = "",
    val error: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val startedAt: Long = 0L,
    val finishedAt: Long = 0L,
    val questions: List<ResearchQuestion> = emptyList(),
    val sources: List<ResearchSource> = emptyList(),
    val evidence: List<ResearchEvidence> = emptyList(),
    val topicProfile: ResearchTopicProfile? = null,
    val dataPoints: List<ResearchDataPoint>? = null,
    val outline: ResearchOutline? = null,
    val report: ReportDocument? = null,
    val reports: Map<String, String> = emptyMap(),
    val revisions: List<ResearchRevision>? = null,
    val stats: ResearchStats = ResearchStats()
)

data class ResearchBrief(
    val question: String,
    val depth: String = "standard",
    val language: String = "ru",
    val formats: List<String> = listOf("md", "html", "docx"),
    /** 0 — взять пресет глубины. */
    val maxSources: Int = 0,
    /** 0 — взять дедлайн из пресета глубины. */
    val deadlineMinutes: Int = 0,
    /** Локальные RAG-документы подключаются только по явному запросу. */
    val includeLocalRag: Boolean = false,
    /** editorial | dashboard | brief | academic */
    val reportStyle: String? = null
)

data class ResearchQuestion(
    val id: String,
    val text: String,
    val searchQueries: List<String> = emptyList(),
    val evidenceIds: List<String> = emptyList(),
    val coverage: Float = 0f,
    val rounds: Int = 0
)

/**
 * Универсальный профиль темы, извлечённый из вопроса и подвопросов.
 * Используется вместо доменных списков в фильтрах и KPI.
 */
data class ResearchTopicProfile(
    val topic: String,
    val entities: List<String> = emptyList(),
    val synonyms: Map<String, List<String>> = emptyMap(),
    val negativeTerms: List<String> = emptyList(),
    val units: List<String> = emptyList()
)

data class ResearchSource(
    val id: String,
    val url: String,
    val canonicalUrl: String,
    val title: String,
    val site: String,
    val snippet: String = "",
    val query: String = "",
    val questionId: String = "",
    val fetchedAt: Long = System.currentTimeMillis(),
    val contentFile: String = "",
    val charCount: Int = 0,
    val status: String = "fetched",
    val error: String? = null
)

data class ResearchEvidence(
    val id: String,
    val sourceId: String,
    val questionId: String,
    val quote: String,
    val claim: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Числовой факт, извлечённый из доказательства. Используется для KPI-карточек
 * и графиков, чтобы отчёт не терял цифры при генерации.
 */
data class ResearchDataPoint(
    val id: String,
    val label: String,
    val value: String,
    val numericValue: Double? = null,
    val unit: String = "",
    val period: String = "",
    val geography: String = "",
    val sourceId: String = "",
    val questionId: String = "",
    val quote: String = ""
)

data class MetricCard(
    val label: String,
    val value: String,
    val detail: String = "",
    val citation: Int? = null
)

data class ChartSeries(
    val name: String,
    val values: List<Double> = emptyList(),
    val unit: String = ""
)

data class ChartSpec(
    val type: String = "bar",
    val title: String = "",
    val labels: List<String> = emptyList(),
    val series: List<ChartSeries> = emptyList()
)

data class ResearchRevision(
    val version: Int,
    val instructions: String,
    val createdAt: Long = System.currentTimeMillis(),
    val summary: String = "",
    val reports: Map<String, String> = emptyMap()
)

data class ResearchOutline(
    val title: String,
    val sections: List<ResearchOutlineSection> = emptyList()
)

data class ResearchOutlineSection(
    val heading: String,
    val questionIds: List<String> = emptyList(),
    val keyPoints: List<String> = emptyList()
)

data class ReportDocument(
    val title: String,
    val subtitle: String = "",
    val executiveSummary: String = "",
    val methodology: String = "",
    val keyMetrics: List<MetricCard>? = null,
    val sections: List<ReportSection> = emptyList(),
    val contradictions: String = "",
    val limitations: String = "",
    val conclusion: String = "",
    val language: String = "ru",
    val generatedAt: Long = System.currentTimeMillis()
)

data class ReportSection(
    val heading: String,
    val blocks: List<ReportBlock> = emptyList()
)

/**
 * Блок отчёта. type: paragraph | bullets | table | quote | callout | metrics | chart.
 * citations — номера источников в списке литературы (с 1).
 */
data class ReportBlock(
    val type: String = "paragraph",
    val text: String = "",
    val items: List<String> = emptyList(),
    val columns: List<String> = emptyList(),
    val rows: List<List<String>> = emptyList(),
    val citations: List<Int> = emptyList(),
    val metrics: List<MetricCard>? = null,
    val chart: ChartSpec? = null
)

data class ResearchStats(
    val round: Int = 0,
    val searches: Int = 0,
    val fetches: Int = 0,
    val aiCalls: Int = 0,
    val fetchedSources: Int = 0
)

data class ResearchSummary(
    val id: String,
    val question: String,
    val status: String,
    val stage: String,
    val progress: Float,
    val message: String,
    val error: String?,
    val sourceCount: Int,
    val evidenceCount: Int,
    val reports: Map<String, String>,
    val createdAt: Long,
    val updatedAt: Long
)

object ResearchStatus {
    const val QUEUED = "queued"
    const val RUNNING = "running"
    const val COMPLETED = "completed"
    const val FAILED = "failed"
    const val CANCELLED = "cancelled"

    fun isTerminal(value: String): Boolean =
        value == COMPLETED || value == FAILED || value == CANCELLED
}

object ResearchStage {
    const val BRIEF = "brief"
    const val QUESTIONS = "questions"
    const val SEARCH = "search"
    const val FETCH = "fetch"
    const val EVIDENCE = "evidence"
    const val COVERAGE = "coverage"
    const val OUTLINE = "outline"
    const val DRAFT = "draft"
    const val RENDER = "render"
    const val DONE = "done"
}

/** Пресеты глубины: бюджет времени, запросов и источников. */
data class ResearchPreset(
    val maxQuestions: Int,
    val maxRounds: Int,
    val searchesPerQuestion: Int,
    val fetchPerSearch: Int,
    val maxSources: Int,
    val minEvidencePerQuestion: Int,
    val deadlineMinutes: Int
)

object ResearchPresets {
    fun forDepth(depth: String, deadlineOverride: Int = 0): ResearchPreset {
        val preset = when (depth.lowercase()) {
            "quick", "быстро" -> ResearchPreset(
                maxQuestions = 4,
                maxRounds = 1,
                searchesPerQuestion = 2,
                fetchPerSearch = 2,
                maxSources = 8,
                minEvidencePerQuestion = 2,
                deadlineMinutes = 6
            )
            "deep", "глубоко" -> ResearchPreset(
                maxQuestions = 8,
                maxRounds = 4,
                searchesPerQuestion = 4,
                fetchPerSearch = 4,
                maxSources = 40,
                minEvidencePerQuestion = 5,
                deadlineMinutes = 30
            )
            else -> ResearchPreset(
                maxQuestions = 6,
                maxRounds = 2,
                searchesPerQuestion = 3,
                fetchPerSearch = 3,
                maxSources = 20,
                minEvidencePerQuestion = 3,
                deadlineMinutes = 15
            )
        }
        return if (deadlineOverride > 0) {
            preset.copy(deadlineMinutes = deadlineOverride)
        } else {
            preset
        }
    }
}
