package com.pai.android.agent.research

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.pai.android.agent.ToolResult
import com.pai.android.data.repository.RagRepository
import com.pai.android.agent.tools.WebFetchTool
import com.pai.android.data.model.Message
import com.pai.android.data.repository.AiRepository
import com.pai.android.data.service.SearchResult
import com.pai.android.data.service.WebSearchService
import java.net.URI
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Глубокое исследование: декомпозиция, поиск, загрузка источников,
 * извлечение доказательств, проверка покрытия и сборка отчёта.
 *
 * Все этапы сохраняются в ResearchRepository после каждого источника,
 * поэтому прерванное исследование можно продолжить.
 */
@Singleton
class ResearchCoordinator @Inject constructor(
    private val repository: ResearchRepository,
    private val webSearchService: WebSearchService,
    private val aiRepository: AiRepository,
    private val ragRepository: RagRepository,
    private val reportRenderer: ReportRenderer
) {
    private val gson = Gson()
    private val fetchTool = WebFetchTool()

    suspend fun run(sessionId: String): ResearchSession = withContext(Dispatchers.IO) {
        var session = repository.load(sessionId)
            ?: return@withContext ResearchSession(
                id = sessionId,
                brief = ResearchBrief(question = "", formats = emptyList()),
                status = ResearchStatus.FAILED,
                error = "Сессия не найдена"
            )
        if (session.status == ResearchStatus.COMPLETED) return@withContext session
        if (session.status == ResearchStatus.CANCELLED) return@withContext session

        val preset = ResearchPresets.forDepth(
            session.brief.depth,
            session.brief.deadlineMinutes
        )
        val maxSources = session.brief.maxSources.takeIf { it > 0 } ?: preset.maxSources
        val deadline = System.currentTimeMillis() + preset.deadlineMinutes * 60_000L
        var stats = session.stats.copy(round = 0)
        session = update(
            session.copy(
                status = ResearchStatus.RUNNING,
                stage = ResearchStage.QUESTIONS,
                progress = 0.03f,
                message = "Планирую исследование",
                error = null,
                startedAt = session.startedAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
                stats = stats
            )
        )

        try {
            if (session.questions.isEmpty()) {
                val questions = buildQuestions(session, preset)
                session = update(
                    session.copy(
                        questions = questions,
                        progress = 0.08f,
                        message = "Подвопросов: ${questions.size}"
                    )
                )
            }

            if (session.topicProfile == null) {
                val profile = buildTopicProfile(session)
                session = update(
                    session.copy(
                        topicProfile = profile,
                        message = "Профиль темы: ${profile.entities.take(4).joinToString(", ")}"
                    )
                )
            }
            val profile = session.topicProfile
                ?: ResearchTopicProfiler.heuristic(
                    session.brief.question,
                    session.questions.map { it.text }
                )

            session = collectLocalEvidence(session, preset, maxSources, profile)

            var round = stats.round
            while (round < preset.maxRounds &&
                session.sources.size < maxSources &&
                System.currentTimeMillis() < deadline
            ) {
                session = update(
                    session.copy(
                        stage = ResearchStage.SEARCH,
                        progress = (0.1f + round * 0.14f).coerceAtMost(0.62f),
                        message = "Раунд ${round + 1}: поиск источников"
                    )
                )
                val questionQueries = expandQueries(session, preset)
                var newEvidence = 0
                for (question in session.questions) {
                    if (System.currentTimeMillis() >= deadline ||
                        session.sources.size >= maxSources
                    ) {
                        break
                    }
                    val queries = questionQueries[question.id]
                        ?: fallbackQueries(
                            question.text,
                            session.brief.language,
                            ResearchPromptCleaner.distill(session.brief.question),
                            profile
                        )
                    for (query in queries.take(preset.searchesPerQuestion)) {
                        if (System.currentTimeMillis() >= deadline ||
                            session.sources.size >= maxSources
                        ) {
                            break
                        }
                        stats = stats.copy(searches = stats.searches + 1)
                        session = session.copy(stats = stats)
                        repository.save(session)
                        val results = runCatching {
                            webSearchService.search(query, maxResults = preset.fetchPerSearch)
                        }.getOrDefault(emptyList())
                        session = update(
                            session.copy(
                                stage = ResearchStage.FETCH,
                                progress = (0.15f + round * 0.14f).coerceAtMost(0.65f),
                                message = "Найдено ссылок: ${results.size}"
                            )
                        )
                        for (result in results) {
                            if (session.sources.size >= maxSources ||
                                System.currentTimeMillis() >= deadline
                            ) {
                                break
                            }
                            val canonical = canonicalize(result.link)
                            if (canonical.isBlank() ||
                                session.sources.any {
                                    it.canonicalUrl == canonical || it.url == result.link
                                }
                            ) {
                                continue
                            }
                            val snippetText = "${result.title} ${result.snippet}"
                            val resultSite = hostOf(canonical)
                            val resultTitleKey = normalizeForMatch(result.title).take(80)
                            if (resultTitleKey.isNotBlank() && session.sources.any {
                                    it.site == resultSite &&
                                        normalizeForMatch(it.title).take(80) == resultTitleKey
                                }
                            ) {
                                continue
                            }
                            if (!ResearchTopicProfiler.matches(
                                    snippetText,
                                    profile,
                                    session.brief.question
                                )
                            ) {
                                continue
                            }
                            val fetched = fetchSource(result)
                            if (fetched == null) continue
                            if (!ResearchTopicProfiler.matches(
                                    fetched.text.take(6_000),
                                    profile,
                                    session.brief.question
                                ) &&
                                !ResearchTopicProfiler.matches(
                                    snippetText,
                                    profile,
                                    session.brief.question,
                                    minHits = 2
                                )
                            ) {
                                continue
                            }
                            val source = ResearchSource(
                                id = "S${session.sources.size + 1}",
                                url = result.link,
                                canonicalUrl = canonical,
                                title = cleanSourceTitle(result.title.ifBlank { fetched.title }),
                                site = hostOf(canonical),
                                snippet = result.snippet,
                                query = query,
                                questionId = question.id,
                                contentFile = repository.saveSourceText(
                                    session.id,
                                    "S${session.sources.size + 1}",
                                    fetched.text
                                ),
                                charCount = fetched.text.length
                            )
                            session = update(
                                session.copy(
                                    sources = session.sources + source,
                                    stats = stats.copy(
                                        fetches = stats.fetches + 1,
                                        fetchedSources = stats.fetchedSources + 1
                                    ),
                                    stage = ResearchStage.EVIDENCE,
                                    progress = (0.2f + round * 0.14f).coerceAtMost(0.7f),
                                    message = "Источник ${source.id}: ${source.site}"
                                )
                            )
                            stats = session.stats
                            val extracted = extractEvidence(
                                session = session,
                                source = source,
                                text = fetched.text,
                                questions = session.questions
                            )
                            val seenQuotes = session.evidence
                                .map { normalizeForMatch(it.quote).take(180) }
                                .toSet()
                            val fresh = extracted
                                .distinctBy { normalizeForMatch(it.quote).take(180) }
                                .filter {
                                    normalizeForMatch(it.quote).take(180) !in seenQuotes
                                }
                            if (fresh.isNotEmpty()) {
                                newEvidence += fresh.size
                                session = update(
                                    session.copy(
                                        evidence = session.evidence + fresh,
                                        questions = applyEvidenceToQuestions(
                                            session.questions,
                                            fresh,
                                            preset
                                        ),
                                        message = "Доказательств: ${session.evidence.size + fresh.size}"
                                    )
                                )
                            }
                        }
                    }
                }
                round++
                stats = session.stats.copy(round = round)
                session = update(
                    session.copy(
                        stats = stats,
                        stage = ResearchStage.COVERAGE,
                        progress = (0.3f + round * 0.14f).coerceAtMost(0.72f),
                        message = "Раунд $round завершён, новых доказательств: $newEvidence"
                    )
                )
                if (newEvidence == 0 && round >= 1) break
                if (round >= 1 && coverageComplete(session, preset) &&
                    session.brief.depth.lowercase() in setOf("quick", "быстро")
                ) {
                    break
                }
            }

            if (session.sources.isEmpty()) {
                throw IllegalStateException(
                    "Не удалось найти источники. Проверьте веб-поиск и подключение к сети."
                )
            }

            if (session.dataPoints.isNullOrEmpty()) {
                session = update(
                    session.copy(
                        stage = ResearchStage.COVERAGE,
                        message = "Извлекаю числовые данные"
                    )
                )
                val points = extractDataPoints(session)
                session = update(session.copy(dataPoints = points))
            }

            session = update(
                session.copy(
                    stage = ResearchStage.OUTLINE,
                    progress = 0.75f,
                    message = "Строю структуру отчёта"
                )
            )
            val outline = buildOutline(session)
            session = update(session.copy(outline = outline))

            session = update(
                session.copy(
                    stage = ResearchStage.DRAFT,
                    progress = 0.84f,
                    message = "Пишу отчёт"
                )
            )
            val report = buildReport(session, outline)
            session = update(session.copy(report = report, stage = ResearchStage.RENDER, progress = 0.92f))

            val formats = session.brief.formats
                .map { it.lowercase() }
                .filter { it in setOf("md", "markdown", "html", "htm", "docx", "doc", "pptx", "pdf") }
                .ifEmpty { listOf("md", "html", "docx") }
            val rendered = reportRenderer.renderAll(session.copy(brief = session.brief.copy(formats = formats)))
            session = update(
                session.copy(
                    status = ResearchStatus.COMPLETED,
                    stage = ResearchStage.DONE,
                    progress = 1f,
                    message = if (rendered.errors.isEmpty()) {
                        "Готово: ${session.sources.size} источников"
                    } else {
                        "Готово с замечаниями: ${rendered.errors.joinToString("; ")}"
                    },
                    reports = rendered.reports,
                    finishedAt = System.currentTimeMillis(),
                    error = null
                )
            )
            session
        } catch (e: CancellationException) {
            update(
                session.copy(
                    status = ResearchStatus.CANCELLED,
                    stage = ResearchStage.DONE,
                    progress = 0f,
                    message = "Исследование отменено",
                    finishedAt = System.currentTimeMillis()
                )
            )
            throw e
        } catch (e: Exception) {
            update(
                session.copy(
                    status = ResearchStatus.FAILED,
                    progress = 0f,
                    message = "Ошибка исследования",
                    error = e.message ?: e.javaClass.simpleName,
                    finishedAt = System.currentTimeMillis()
                )
            )
            throw e
        }
    }

    /**
     * Доработка готового отчёта по замечаниям пользователя.
     * Источники и доказательства не пересобираются: меняется только отчёт,
     * а результат сохраняется новой версией report-vN.*.
     */
    /**
     * Перед доработкой убираем из старых сессий локальные заметки (если они
     * не были включены явно), нерелевантные источники и мусорные цитаты.
     */
    private fun cleanSessionForRevision(
        session: ResearchSession,
        profile: ResearchTopicProfile
    ): ResearchSession {
        val allowedSources = session.sources.filter { source ->
            val local = source.site == "Локальные документы"
            if (local && !session.brief.includeLocalRag) {
                false
            } else {
                ResearchTopicProfiler.matches(
                    "${source.title} ${source.snippet}",
                    profile,
                    session.brief.question
                )
            }
        }
        if (allowedSources.isEmpty()) return session
        val allowedIds = allowedSources.map { it.id }.toSet()
        val cleanedEvidence = session.evidence.filter { item ->
            item.sourceId in allowedIds &&
                !isJunkEvidence(item.quote) &&
                !isMetaStatement(item.quote) &&
                ResearchTopicProfiler.matches(
                    item.quote,
                    profile,
                    session.brief.question
                )
        }
        if (cleanedEvidence.isEmpty()) return session
        val evidenceIds = cleanedEvidence.map { it.id }.toSet()
        val cleanedQuestions = session.questions.map { question ->
            question.copy(
                evidenceIds = question.evidenceIds.filter { it in evidenceIds }
            )
        }
        return session.copy(
            sources = allowedSources,
            evidence = cleanedEvidence,
            questions = cleanedQuestions,
            // Пересоберём цифры по очищенным доказательствам.
            dataPoints = null
        )
    }

    suspend fun revise(sessionId: String, instructions: String): ResearchSession =
        withContext(Dispatchers.IO) {
            var session = repository.load(sessionId)
                ?: return@withContext ResearchSession(
                    id = sessionId,
                    brief = ResearchBrief(question = "", formats = emptyList()),
                    status = ResearchStatus.FAILED,
                    error = "Сессия не найдена"
                )
            if (session.report == null || session.sources.isEmpty()) {
                return@withContext update(
                    session.copy(
                        status = ResearchStatus.FAILED,
                        message = "Нечего дорабатывать",
                        error = "В исследовании нет готового отчёта или источников"
                    )
                )
            }
            if (instructions.isBlank()) {
                return@withContext session
            }
            val profile = session.topicProfile ?: buildTopicProfile(session)
            session = cleanSessionForRevision(
                session.copy(topicProfile = profile),
                profile
            )
            val version = (session.revisions.orEmpty().maxOfOrNull { it.version } ?: 1) + 1
            session = update(
                session.copy(
                    status = ResearchStatus.RUNNING,
                    stage = ResearchStage.DRAFT,
                    progress = 0.25f,
                    message = "Дорабатываю отчёт: v$version",
                    error = null,
                    finishedAt = 0L
                )
            )
            try {
                session = update(
                    session.copy(
                        message = "Обновляю цифры",
                        progress = 0.35f
                    )
                )
                session = update(session.copy(dataPoints = extractDataPoints(session)))
                val outline = buildOutline(session, instructions)
                val report = buildReport(session, outline, instructions)
                session = update(
                    session.copy(
                        report = report,
                        stage = ResearchStage.RENDER,
                        progress = 0.85f,
                        message = "Собираю отчёты v$version"
                    )
                )
                val formats = session.brief.formats
                    .map { it.lowercase() }
                    .filter {
                        it in setOf("md", "markdown", "html", "htm", "docx", "doc", "pptx", "pdf", "xlsx")
                    }
                    .ifEmpty { listOf("md", "html", "docx") }
                val rendered = reportRenderer.renderAll(
                    session.copy(brief = session.brief.copy(formats = formats)),
                    version = version
                )
                val revision = ResearchRevision(
                    version = version,
                    instructions = instructions.trim().take(1500),
                    summary = report.executiveSummary.take(600),
                    reports = rendered.reports
                )
                update(
                    session.copy(
                        status = ResearchStatus.COMPLETED,
                        stage = ResearchStage.DONE,
                        progress = 1f,
                        message = if (rendered.errors.isEmpty()) {
                            "Доработка готова: v$version"
                        } else {
                            "Доработка готова с замечаниями: ${rendered.errors.joinToString("; ")}"
                        },
                        reports = session.reports + rendered.reports,
                        revisions = session.revisions.orEmpty() + revision,
                        finishedAt = System.currentTimeMillis(),
                        error = null
                    )
                )
            } catch (e: CancellationException) {
                update(
                    session.copy(
                        status = ResearchStatus.CANCELLED,
                        message = "Доработка отменена",
                        finishedAt = System.currentTimeMillis()
                    )
                )
                throw e
            } catch (e: Exception) {
                update(
                    session.copy(
                        status = ResearchStatus.FAILED,
                        progress = 0f,
                        message = "Ошибка доработки",
                        error = e.message ?: e.javaClass.simpleName,
                        finishedAt = System.currentTimeMillis()
                    )
                )
                throw e
            }
        }

    private fun update(session: ResearchSession): ResearchSession {
        val next = session.copy(updatedAt = System.currentTimeMillis())
        repository.save(next)
        return next
    }

    private fun applyEvidenceToQuestions(
        questions: List<ResearchQuestion>,
        evidence: List<ResearchEvidence>,
        preset: ResearchPreset
    ): List<ResearchQuestion> = questions.map { question ->
        val ids = evidence.filter { it.questionId == question.id }.map { it.id }
        if (ids.isEmpty()) {
            question
        } else {
            val all = (question.evidenceIds + ids).distinct()
            val coverage = (all.size.toFloat() / preset.minEvidencePerQuestion)
                .coerceIn(0f, 1f)
            question.copy(evidenceIds = all, coverage = coverage)
        }
    }

    private fun coverageComplete(
        session: ResearchSession,
        preset: ResearchPreset
    ): Boolean = session.questions.all { question ->
        question.evidenceIds.size >= preset.minEvidencePerQuestion
    }

    private suspend fun collectLocalEvidence(
        session: ResearchSession,
        preset: ResearchPreset,
        maxSources: Int,
        profile: ResearchTopicProfile
    ): ResearchSession {
        if (!session.brief.includeLocalRag) return session
        var current = session
        val seen = mutableSetOf<String>()
        for (question in current.questions) {
            if (current.sources.size >= maxSources) break
            val hits = runCatching {
                ragRepository.search(question.text, limit = 3)
            }.getOrDefault(emptyList())
            for (hit in hits) {
                if (current.sources.size >= maxSources) break
                val key = "${hit.sourceKey}#${hit.chunkIndex}"
                if (!seen.add(key)) continue
                if (ResearchPromptCleaner.isArtifactText(hit.text) ||
                    !ResearchTopicProfiler.matches(
                        hit.text,
                        profile,
                        session.brief.question
                    )
                ) {
                    continue
                }
                val canonical = "rag://$key"
                if (current.sources.any { it.canonicalUrl == canonical }) continue
                val id = "S${current.sources.size + 1}"
                val contentFile = repository.saveSourceText(session.id, id, hit.text)
                val source = ResearchSource(
                    id = id,
                    url = hit.sourceKey.ifBlank { canonical },
                    canonicalUrl = canonical,
                    title = cleanSourceTitle(hit.documentTitle),
                    site = "Локальные документы",
                    snippet = hit.text.take(240),
                    questionId = question.id,
                    contentFile = contentFile,
                    charCount = hit.text.length
                )
                current = update(
                    current.copy(
                        sources = current.sources + source,
                        stats = current.stats.copy(
                            fetches = current.stats.fetches + 1,
                            fetchedSources = current.stats.fetchedSources + 1
                        ),
                        stage = ResearchStage.EVIDENCE,
                        message = "Локальный источник: ${hit.documentTitle}"
                    )
                )
                val extracted = extractEvidence(
                    session = current,
                    source = source,
                    text = hit.text,
                    questions = listOf(question)
                )
                val seenQuotes = current.evidence
                    .map { normalizeForMatch(it.quote).take(180) }
                    .toSet()
                val fresh = extracted
                    .distinctBy { normalizeForMatch(it.quote).take(180) }
                    .filter {
                        normalizeForMatch(it.quote).take(180) !in seenQuotes
                    }
                if (fresh.isNotEmpty()) {
                    current = update(
                        current.copy(
                            evidence = current.evidence + fresh,
                            questions = applyEvidenceToQuestions(
                                current.questions,
                                fresh,
                                preset
                            ),
                            message = "Доказательства из локальных документов: ${current.evidence.size + fresh.size}"
                        )
                    )
                }
            }
        }
        return current
    }

    // ─────────────────────── questions & queries ───────────────────────

    private suspend fun buildQuestions(
        session: ResearchSession,
        preset: ResearchPreset
    ): List<ResearchQuestion> {
        val prompt = """
            Ты планируешь глубокое исследование.
            Верни ТОЛЬКО JSON: {"questions":[{"id":"q1","text":"..."}]}.
            Язык: ${session.brief.language}. Максимум ${preset.maxQuestions} вопросов.
            Вопросы должны покрывать: определения и контекст, ключевые факты/цифры,
            сравнение вариантов или участников, риски/ограничения/противоречия,
            последние изменения и практические выводы.
            Не отвечай на вопрос, только составь подвопросы.

            ЗАПРОС ПОЛЬЗОВАТЕЛЯ:
            ${session.brief.question.take(3000)}
        """.trimIndent()
        val json = askJson(prompt, "Return only valid JSON for research subquestions.", 1200)
        val questions = json?.array("questions")?.mapIndexedNotNull { index, element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapIndexedNotNull null
            val text = obj.string("text", "question") ?: return@mapIndexedNotNull null
            ResearchQuestion(
                id = "q${index + 1}",
                text = text.take(500)
            )
        }.orEmpty().take(preset.maxQuestions)
        if (questions.isNotEmpty()) return questions
        return fallbackQuestions(session.brief.question, session.brief.language, preset.maxQuestions)
    }

    private fun fallbackQuestions(
        question: String,
        language: String,
        limit: Int
    ): List<ResearchQuestion> {
        val facets = if (language.lowercase().startsWith("en")) {
            listOf(
                "Context and key definitions",
                "Key facts, figures and current state",
                "Main approaches, participants and comparison",
                "Risks, limitations and contradictions",
                "Recent changes and outlook"
            )
        } else {
            listOf(
                "Контекст и ключевые определения",
                "Ключевые факты, цифры и текущее состояние",
                "Основные подходы, участники и сравнение",
                "Риски, ограничения и противоречия",
                "Последние изменения и прогнозы"
            )
        }
        val topic = ResearchPromptCleaner.distill(question)
            .ifBlank { question.trim() }
        return facets.take(limit).mapIndexed { index, facet ->
            ResearchQuestion(
                id = "q${index + 1}",
                text = if (index == 0) topic else "$topic — $facet"
            )
        }
    }

    private suspend fun buildTopicProfile(session: ResearchSession): ResearchTopicProfile {
        val questionsBlock = session.questions.joinToString("\n") { "- ${it.text}" }
        val prompt = """
            Ты строишь профиль темы для глубокого исследования.
            Верни ТОЛЬКО JSON:
            {
              "topic":"...",
              "entities":["..."],
              "synonyms":{"термин":["синоним","альтернативное название"]},
              "negative_terms":["похожий_но_другой_термин"],
              "units":["%","руб","млрд"]
            }
            Язык: ${session.brief.language}.
            Правила:
            - entities: 5–20 ключевых объектов, акторов, технологий и показателей темы.
            - synonyms: альтернативные названия, аббревиатуры и смежные термины ТОЙ ЖЕ сущности.
            - negative_terms: похожие термины из соседних тем, которые нельзя считать этой темой.
            - units: ожидаемые единицы измерения.
            - Только термины из запроса и вопросов, без выдуманных сущностей.
            - Если сомневаешься — не добавляй термин.

            ЗАПРОС: ${session.brief.question}
            ВОПРОСЫ:
            $questionsBlock
        """.trimIndent()
        val json = askJson(prompt, "Return only valid JSON for a research topic profile.", 1400)
        return json?.let { parseTopicProfile(it, session) }
            ?: ResearchTopicProfiler.heuristic(
                session.brief.question,
                session.questions.map { it.text }
            )
    }

    private fun parseTopicProfile(
        json: JsonObject,
        session: ResearchSession
    ): ResearchTopicProfile? {
        fun clean(value: String): String = value.trim()
            .lowercase(Locale.getDefault())
            .replace(Regex("\\s+"), " ")
            .trim()
        val entities = json.array("entities")
            ?.mapNotNull { element ->
                if (!element.isJsonPrimitive) null else clean(element.asString)
            }
            ?.filter { it.length >= 2 }
            ?.distinct()
            ?.take(24)
            .orEmpty()
        if (entities.isEmpty()) return null
        val synonyms = mutableMapOf<String, List<String>>()
        json.jsonObject("synonyms")?.entrySet()?.take(12)?.forEach { (key, value) ->
            val values = value.takeIf { it.isJsonArray }?.asJsonArray
                ?.mapNotNull { element ->
                    if (!element.isJsonPrimitive) null else clean(element.asString)
                }
                ?.filter { it.length >= 2 }
                ?.distinct()
                ?.take(8)
                .orEmpty()
            if (values.isNotEmpty()) synonyms[clean(key)] = values
        }
        val negative = json.array("negative_terms")
            ?.mapNotNull { element ->
                if (!element.isJsonPrimitive) null else clean(element.asString)
            }
            ?.filter { it.length >= 2 }
            ?.distinct()
            ?.take(16)
            .orEmpty()
        val units = json.array("units")
            ?.mapNotNull { element ->
                if (!element.isJsonPrimitive) null else element.asString.trim()
            }
            ?.filter { it.isNotBlank() }
            ?.distinct()
            ?.take(16)
            .orEmpty()
        return ResearchTopicProfile(
            topic = json.string("topic")?.let { clean(it) }
                ?: ResearchPromptCleaner.distill(session.brief.question),
            entities = entities,
            synonyms = synonyms,
            negativeTerms = negative,
            units = units
        )
    }

    private suspend fun expandQueries(
        session: ResearchSession,
        preset: ResearchPreset
    ): Map<String, List<String>> {
        val questionsBlock = session.questions.joinToString("\n") {
            "- ${it.id}: ${it.text}"
        }
        val prompt = """
            Составь поисковые запросы для исследования.
            Верни ТОЛЬКО JSON: {"queries":{"q1":["...","..."],"q2":["..."]}}.
            Для каждого вопроса — 2–${preset.searchesPerQuestion} запроса:
            точный запрос, английский вариант (если язык русский), запрос на свежие данные/статистику.
            Не повторяй один и тот же запрос.

            ВОПРОСЫ:
            $questionsBlock
        """.trimIndent()
        val json = askJson(prompt, "Return only valid JSON with search queries.", 1200)
        val map = mutableMapOf<String, List<String>>()
        json?.jsonObject("queries")?.entrySet()?.forEach { (key, value) ->
            val list = value.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { item ->
                if (item.isJsonPrimitive) item.asString.takeIf { it.isNotBlank() } else null
            }.orEmpty()
            if (list.isNotEmpty()) map[key] = list.take(preset.searchesPerQuestion)
        }
        session.questions.forEach { question ->
            if (map[question.id].isNullOrEmpty()) {
                map[question.id] = fallbackQueries(
                    question.text,
                    session.brief.language,
                    ResearchPromptCleaner.distill(session.brief.question),
                    session.topicProfile
                )
            }
        }
        return map
    }

    private fun fallbackQueries(
        question: String,
        language: String,
        topic: String = "",
        profile: ResearchTopicProfile? = null
    ): List<String> {
        val topicTerms = profile?.entities.orEmpty().take(4)
            .ifEmpty { ResearchPromptCleaner.searchTerms(topic).take(4) }
        val questionTerms = ResearchPromptCleaner.searchTerms(question).take(5)
        val allTerms = (topicTerms + questionTerms).distinct()
        val terms = allTerms.take(8).joinToString(" ")
        val base = terms.ifBlank { ResearchPromptCleaner.compactQuery(question) }
        if (base.isBlank()) return listOf(question.take(120))
        val years = Regex("\\b20[0-9]{2}\\b").findAll(question)
            .map { it.value }
            .distinct()
            .take(3)
            .toList()
        val yearText = years.joinToString(" ")
        val latin = allTerms
            .filter { term -> term.any { it in 'a'..'z' } }
            .take(5)
            .joinToString(" ")
        val english = language.lowercase().startsWith("en")
        val queries = mutableListOf(base)
        if (yearText.isNotBlank()) queries += "$base $yearText"
        queries += if (english) "$base forecast" else "$base прогноз"
        if (latin.isNotBlank()) {
            queries += if (english) {
                "$latin data statistics $yearText"
            } else {
                "$latin price forecast $yearText"
            }
        }
        return queries
            .map { it.replace(Regex("\\s+"), " ").trim().take(140) }
            .filter { it.isNotBlank() }
            .distinct()
            .take(4)
    }

    // ─────────────────────── sources & evidence ───────────────────────

    private data class Fetched(val text: String, val title: String)

    private suspend fun fetchSource(result: SearchResult): Fetched? {
        val fetched = fetchTool.execute(
            mapOf(
                "url" to result.link,
                "max_chars" to 12_000,
                "timeout_ms" to 15_000
            )
        )
        val text = when (fetched) {
            is ToolResult.Success -> fetched.output
            else -> return null
        }
        val clean = text.trim()
        if (clean.length < 300) return null
        return Fetched(clean, result.title.ifBlank { hostOf(result.link) })
    }

    private suspend fun extractEvidence(
        session: ResearchSession,
        source: ResearchSource,
        text: String,
        questions: List<ResearchQuestion>
    ): List<ResearchEvidence> {
        val questionBlock = questions.joinToString("\n") { "- ${it.id}: ${it.text}" }
        val profile = session.topicProfile
        val profileTerms = ResearchTopicProfiler.terms(profile, session.brief.question)
        val negativeTerms = profile?.negativeTerms.orEmpty()
        val profileBlock = buildString {
            if (profile != null) appendLine("ТЕМА: ${profile.topic}")
            if (profileTerms.isNotEmpty()) {
                appendLine("КЛЮЧЕВЫЕ ТЕРМИНЫ: ${profileTerms.take(16).joinToString(", ")}")
            }
            if (negativeTerms.isNotEmpty()) {
                appendLine("НЕ ОТНОСИТСЯ К ТЕМЕ: ${negativeTerms.take(12).joinToString(", ")}")
            }
        }
        val prompt = """
            Ты извлекаешь доказательства из источника для исследования.
            Верни ТОЛЬКО JSON: {"evidence":[{"question_id":"q1","quote":"...","claim":"..."}]}.
            quote — точная цитата из текста источника (не пересказ), до 400 символов.
            claim — краткое утверждение на языке исследования, которое подтверждает цитата.
            Для каждого вопроса возьми не более 3 цитат, всего не более 10.
            Приоритет — предложения с цифрами, датами и конкретными показателями.
            Не выдумывай факты. Если источник не относится к вопросу — пропусти его.
            $profileBlock

            ВОПРОСЫ:
            $questionBlock

            ИСТОЧНИК ${source.id}: ${source.title}
            URL: ${source.url}
            ТЕКСТ:
            ${text.take(9_000)}
        """.trimIndent()
        val json = askJson(prompt, "Return only valid JSON with exact quotes from the source.", 1600)
        val result = mutableListOf<ResearchEvidence>()
        val sourceNormalized = normalizeForMatch(text)
        json?.array("evidence")?.forEach { element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val questionId = obj.string("question_id", "questionId")
                ?.takeIf { id -> questions.any { it.id == id } }
                ?: questions.firstOrNull()?.id
                ?: return@forEach
            val rawQuote = obj.string("quote")?.trim()?.takeIf { it.length >= 25 }
                ?: return@forEach
            if (!sourceNormalized.contains(normalizeForMatch(rawQuote).take(180))) {
                return@forEach
            }
            val quote = cleanEvidenceText(rawQuote).take(400)
            if (quote.length < 25 || isJunkEvidence(quote) || isMetaStatement(quote)) {
                return@forEach
            }
            val claim = obj.string("claim")
                ?.let { cleanEvidenceText(it) }
                ?.take(500)
                ?.takeIf { it.isNotBlank() }
                ?: quote
            if (result.any { it.questionId == questionId && it.quote == quote }) return@forEach
            result += ResearchEvidence(
                id = "E${session.evidence.size + result.size + 1}",
                sourceId = source.id,
                questionId = questionId,
                quote = quote,
                claim = claim
            )
        }
        if (result.isNotEmpty()) return result.take(10)

        // Fallback без AI: выбираем содержательные предложения по теме источника.
        val strongTerms = ResearchTopicProfiler.terms(
            session.topicProfile,
            session.brief.question
        )
        val topicTerms = strongTerms
        val questionWords = questions.flatMap {
            it.text.lowercase().split(Regex("\\W+"))
        }.filter { it.length > 4 }
        val keywords = (topicTerms + questionWords).distinct().take(30)
        val sentences = text.split(Regex("(?<=[.!?])\\s+|\\n+"))
            .map { cleanEvidenceText(it) }
            .filter { it.length in 45..700 }
            .filterNot { isJunkEvidence(it) || isMetaStatement(it) }
        val scored = sentences.map { sentence ->
            val lower = sentence.lowercase()
            val strongHits = strongTerms.count { lower.contains(it) }
            val keywordScore = keywords.count { lower.contains(it) }
            val numeric = if (numberToken.containsMatchIn(sentence)) 2 else 0
            val languageBonus = if (matchesLanguage(sentence, session.brief.language)) 2 else 0
            val score = if (strongHits > 0 || (keywordScore >= 3 && numeric > 0)) {
                strongHits * 4 + keywordScore + numeric + languageBonus
            } else {
                0
            }
            sentence to score
        }.sortedByDescending { it.second }
            .filter { it.second > 0 }
            .take(6)
        val picked = if (scored.isNotEmpty()) {
            scored
        } else {
            sentences.filter { numberToken.containsMatchIn(it) }.take(2).map { it to 1 }
        }
        val assignedCount = questions.associate { question ->
            question.id to session.evidence.count { it.questionId == question.id }
        }.toMutableMap()
        val sourceQuestionId = source.questionId.takeIf { id ->
            questions.any { it.id == id }
        }
        return picked.mapIndexed { index, (sentence, _) ->
            val lower = sentence.lowercase()
            val scores = questions.map { question ->
                val terms = question.text.lowercase()
                    .split(Regex("\\W+"))
                    .filter { it.length > 3 }
                val bonus = if (question.id == sourceQuestionId) 2 else 0
                question.id to (terms.count { lower.contains(it) } + bonus)
            }
            val maxScore = scores.maxOfOrNull { it.second } ?: 0
            val questionId = if (maxScore > 0) {
                scores.filter { it.second == maxScore }
                    .minByOrNull { assignedCount[it.first] ?: 0 }
                    ?.first
            } else {
                sourceQuestionId
            } ?: questions.firstOrNull()?.id.orEmpty()
            assignedCount[questionId] = (assignedCount[questionId] ?: 0) + 1
            ResearchEvidence(
                id = "E${session.evidence.size + index + 1}",
                sourceId = source.id,
                questionId = questionId,
                quote = sentence,
                claim = sentence
            )
        }
    }

    // ─────────────────────── numeric facts ───────────────────────

    private suspend fun extractDataPoints(session: ResearchSession): List<ResearchDataPoint> {
        if (session.evidence.isEmpty()) return emptyList()
        val sourceNumbers = session.sources.mapIndexed { index, source ->
            source.id to (index + 1)
        }.toMap()
        val ledger = buildString {
            session.sources.forEach { source ->
                val number = sourceNumbers[source.id] ?: return@forEach
                appendLine("[$number] ${source.title}")
                session.evidence.filter { it.sourceId == source.id }.forEach { item ->
                    appendLine("  • ${item.claim.ifBlank { item.quote }.take(360)}")
                }
            }
        }
        val prompt = """
            Ты извлекаешь числовые факты для KPI-карточек и графиков отчёта.
            Верни ТОЛЬКО JSON:
            {"points":[
              {"label":"Среднегодовой темп роста рынка",
               "value":"29,86%","numeric_value":29.86,"unit":"%",
               "period":"2031","geography":"Россия","source":2,
               "quote":"точная фраза из доказательства"}
            ]}
            Язык label и quote: ${session.brief.language}.
            Правила:
            - Только цифры, которые прямо есть в доказательствах.
            - label — короткое название показателя (2–6 слов), без воды.
            - value — как в источнике, с единицей измерения.
            - numeric_value — число для графика (без единицы).
            - unit — %, млрд, млн, га, шт. и т.п.
            - period — год или диапазон, если указан.
            - geography — страна/регион, если указан.
            - source — номер источника в квадратных скобках.
            - Не дублируй один и тот же показатель. Максимум 16 точек.
            - Если цифр нет, верни {"points":[]}.

            ДОКАЗАТЕЛЬСТВА:
            ${ledger.take(12_000)}
        """.trimIndent()
        val json = askJson(prompt, "Return only valid JSON with numeric facts.", 1800)
        val parsed = parseDataPoints(json, session)
        return parsed.ifEmpty { heuristicDataPoints(session) }
    }

    private fun parseDataPoints(
        json: JsonObject?,
        session: ResearchSession
    ): List<ResearchDataPoint> {
        val sourceNumbers = session.sources.mapIndexed { index, source ->
            (index + 1) to source.id
        }.toMap()
        return json?.array("points")?.mapIndexedNotNull { index, element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject
                ?: return@mapIndexedNotNull null
            val label = obj.string("label", "metric", "name")
                ?.let { cleanReportText(it) }
                ?.take(80)
                ?: return@mapIndexedNotNull null
            val value = obj.string("value", "formatted")
                ?.let { cleanReportText(it) }
                ?.take(60)
                ?.takeIf { it.any(Char::isDigit) }
                ?: return@mapIndexedNotNull null
            val sourceNumber = when (val raw = obj.get("source")) {
                null -> null
                else -> if (raw.isJsonPrimitive) {
                    if (raw.asJsonPrimitive.isNumber) raw.asInt
                    else raw.asString.toIntOrNull()
                } else null
            }
            val numeric = obj.get("numeric_value")?.takeIf { it.isJsonPrimitive }?.let {
                if (it.asJsonPrimitive.isNumber) it.asDouble
                else it.asString.replace(',', '.').toDoubleOrNull()
            } ?: parseNumericValue(value)
            ResearchDataPoint(
                id = "D${index + 1}",
                label = label,
                value = value,
                numericValue = numeric,
                unit = obj.string("unit")?.let { cleanReportText(it) }?.take(16).orEmpty(),
                period = obj.string("period")?.let { cleanReportText(it) }?.take(40).orEmpty(),
                geography = obj.string("geography")?.let { cleanReportText(it) }?.take(40).orEmpty(),
                sourceId = sourceNumber?.let { sourceNumbers[it] }.orEmpty(),
                questionId = obj.string("question_id", "questionId").orEmpty(),
                quote = obj.string("quote")?.let { cleanEvidenceText(it) }?.take(300).orEmpty()
            )
        }.orEmpty()
            .filterNot { it.quote.isNotBlank() && isJunkEvidence(it.quote) }
            .filterNot { isOffTopicDataPoint(it, session.topicProfile) }
            .distinctBy {
                "${normalizeForMatch(it.quote).take(160)}|${it.value.lowercase()}"
            }
            .take(16)
    }

    private fun isOffTopicDataPoint(
        point: ResearchDataPoint,
        profile: ResearchTopicProfile?
    ): Boolean {
        val negatives = profile?.negativeTerms.orEmpty()
        if (negatives.isEmpty()) return false
        val positives = ResearchTopicProfiler.terms(profile, point.label)
        val text = "${point.label} ${point.quote}"
        val negativeHit = negatives.any { ResearchTopicProfiler.containsTerm(text, it) }
        val positiveHit = positives.any { ResearchTopicProfiler.containsTerm(text, it) }
        return negativeHit && !positiveHit
    }

    private fun heuristicDataPoints(session: ResearchSession): List<ResearchDataPoint> {
        val result = mutableListOf<ResearchDataPoint>()
        for (item in session.evidence) {
            val text = cleanEvidenceText(item.claim.ifBlank { item.quote })
            if (text.length < 24) continue
            val matches = numberToken.findAll(text).take(2).toList()
            for (match in matches) {
                val rawValue = match.value.trim().trimEnd(',', ';', ':', '.')
                if (rawValue.any(Char::isDigit).not()) continue
                val numeric = parseNumericValue(rawValue) ?: continue
                if (isOffTopicQuantity(text, match.range.first, session.topicProfile)) {
                    continue
                }
                val beforeWindow = text.take(match.range.first).takeLast(48).lowercase()
                if (Regex("\\bне\\b").containsMatchIn(beforeWindow) ||
                    Regex("\\bnot\\b").containsMatchIn(beforeWindow)
                ) {
                    // «не о падении ... на 70%» — это отрицание, не KPI.
                    continue
                }
                val unit = unitOf(rawValue)
                val yearPattern = Regex("\\b(19|20)[0-9]{2}\\b")
                val period = yearPattern.findAll(text.take(match.range.first))
                    .lastOrNull()?.value
                    ?: yearPattern.find(text.substring(match.range.first))?.value
                    .orEmpty()
                val source = session.sources.firstOrNull { it.id == item.sourceId }
                val label = metricLabel(
                    text,
                    match.range.first,
                    source?.site.orEmpty(),
                    source?.title.orEmpty(),
                    session.topicProfile,
                    session.brief.question
                )
                val point = ResearchDataPoint(
                    id = "D${result.size + 1}",
                    label = label,
                    value = normalizeNumberValue(rawValue),
                    numericValue = numeric,
                    unit = unit,
                    period = period,
                    sourceId = item.sourceId,
                    questionId = item.questionId,
                    quote = text.take(300)
                )
                if (isOffTopicDataPoint(point, session.topicProfile)) continue
                if (result.none {
                        it.value == point.value && it.sourceId == point.sourceId
                    }
                ) {
                    result += point
                }
                if (result.size >= 12) return result
            }
        }
        return result
    }

    private fun isOffTopicQuantity(
        text: String,
        numberStart: Int,
        profile: ResearchTopicProfile?
    ): Boolean {
        val negatives = profile?.negativeTerms.orEmpty()
        if (negatives.isEmpty()) return false
        val window = text.substring(
            (numberStart - 160).coerceAtLeast(0),
            (numberStart + 160).coerceAtMost(text.length)
        ).lowercase(Locale.getDefault())
        val positives = ResearchTopicProfiler.terms(profile, text)
        val negativeHit = negatives.any { ResearchTopicProfiler.containsTerm(window, it) }
        val positiveHit = positives.any { ResearchTopicProfiler.containsTerm(window, it) }
        if (negativeHit && !positiveHit) return true
        // Если тема известна, а число вообще не окружено её терминами — не KPI.
        return positives.isNotEmpty() && positives.none {
            ResearchTopicProfiler.containsTerm(text, it)
        }
    }

    private fun hasNegatedQuantity(text: String): Boolean =
        numberToken.findAll(text).any { match ->
            val window = text.take(match.range.first).takeLast(48).lowercase()
            Regex("\\bне\\b").containsMatchIn(window) ||
                Regex("\\bnot\\b").containsMatchIn(window)
        }

    private fun subjectMetricLabel(
        text: String,
        numberStart: Int,
        profile: ResearchTopicProfile?,
        fallbackQuestion: String
    ): String? {
        val before = text.take(numberStart)
        val entities = ResearchTopicProfiler.terms(profile, fallbackQuestion)
            .filter { it.length >= 3 || it.any(Char::isDigit) }
        if (entities.isEmpty()) return null
        val localStart = before.lastIndexOfAny(charArrayOf(',', ';')) + 1
        val local = before.substring(localStart)
        fun firstEntity(search: String, offset: Int): Triple<String, Int, String>? =
            entities.mapNotNull { term ->
                val index = ResearchTopicProfiler.firstTermIndex(search, term)
                if (index < 0) {
                    null
                } else {
                    Triple(
                        term,
                        offset + index,
                        before.substring(
                            offset + index,
                            (offset + index + term.length).coerceAtMost(before.length)
                        )
                    )
                }
            }.sortedWith(
                compareByDescending<Triple<String, Int, String>> { candidate ->
                    val term = candidate.first
                    term.any(Char::isDigit) || term.any { it in 'a'..'z' }
                }.thenByDescending { it.first.length }
                    .thenBy { it.second }
            ).firstOrNull()
        val chosen = firstEntity(local, localStart) ?: firstEntity(before, 0)
            ?: return null
        val term = chosen.first
        val index = chosen.second
        val originalTerm = chosen.third.ifBlank { term }
        val prefixSource = before.take(index)
        val lastClauseCut = prefixSource.lastIndexOfAny(charArrayOf(',', ';'))
        val clause = if (lastClauseCut >= 0) {
            prefixSource.substring(lastClauseCut + 1)
        } else {
            prefixSource
        }
        val prefixWords = clause
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .takeLast(4)
            .filterNot { word ->
                val w = word.lowercase(Locale.getDefault())
                    .trim(',', ':', ';', '—', '-')
                w in subjectStopWords ||
                    Regex("^[0-9.,%–—-]+$").matches(w) ||
                    Regex("\\d{4}-\\d{2}-\\d{2}").matches(w)
            }
        val hasModelToken = prefixWords.any { word ->
            word.any { it in 'A'..'Z' } || word.any(Char::isDigit)
        }
        val prefix = if (prefixWords.size > 2 && !hasModelToken) {
            ""
        } else {
            prefixWords.takeLast(4).joinToString(" ")
        }
            .trim()
            .trim('—', '-', ',', ':')
        val label = if (prefix.isBlank()) {
            originalTerm.replaceFirstChar { it.titlecase(Locale.getDefault()) }
        } else {
            "$prefix $originalTerm"
        }
        if (label.length !in 3..80) return null
        return label.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
        }
    }

    private val subjectStopWords = setOf(
        "a", "an", "as", "at", "on", "на", "в", "во", "с", "со", "по", "для",
        "из", "от", "до", "к", "ко", "за", "над", "под", "про", "без", "при",
        "через", "после", "перед", "около", "более", "менее", "и", "а", "но",
        "или", "что", "это", "как", "какие", "какова", "нужно", "можно",
        "также", "только", "the", "and", "for", "with", "in", "of", "to",
        "by", "from", "about", "around", "estimates", "estimate", "projects",
        "project", "projected", "said", "says", "according", "tight",
        "expected", "expects", "report", "reports", "while", "which", "their"
    )

    private fun metricLabel(
        text: String,
        numberStart: Int,
        sourceSite: String,
        sourceTitle: String,
        profile: ResearchTopicProfile?,
        fallbackQuestion: String
    ): String {
        subjectMetricLabel(text, numberStart, profile, fallbackQuestion)?.let { return it }
        val before = text.take(numberStart)
            .replace(Regex("[0-9]+(?:[.,][0-9]+)?\\s*[–—-]?\\s*$"), "")
            .trim()
            .trimEnd(',', ':', ';', '—', '-', '(', ' ')
        val tail = before.substringAfterLast(',').substringAfterLast(';').trim()
        val words = tail.split(Regex("\\s+")).filter { it.isNotBlank() }.toMutableList()
        while (words.isNotEmpty() && words.first().lowercase() in leadingStopWords) {
            words.removeAt(0)
        }
        while (words.isNotEmpty() && words.last().lowercase() in trailingStopWords) {
            words.removeAt(words.lastIndex)
        }
        val compact = words.joinToString(" ").trim().trim('—', '-', ',').trim()
        if (compact.length in 3..80) {
            return compact.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
            }
        }
        return sourceSite.takeIf { it.isNotBlank() }
            ?: sourceTitle.take(50).takeIf { it.isNotBlank() }
            ?: "Показатель"
    }

    private val leadingStopWords = setOf(
        "а", "и", "но", "что", "где", "при", "на", "в", "во", "с", "со", "по",
        "для", "the", "and", "but", "with", "for", "in", "on", "at"
    )

    private val trailingStopWords = setOf(
        "выросли", "выросла", "выросло", "вырос", "растёт", "растет", "растут",
        "снизились", "снизился", "снизилась", "снижаются", "составили",
        "составил", "составила", "составляет", "составляют", "достигли",
        "достиг", "достигла", "достигает", "достигают", "потребляли",
        "потребляет", "потребляло", "будет", "будут", "был", "была", "было",
        "были", "около", "примерно", "порядка", "более", "менее", "уже",
        "ещё", "еще", "на", "до", "в", "во", "со", "с", "по", "при", "за",
        "и", "а", "но", "the", "and", "for", "with", "to", "at", "about",
        "around", "nearly", "over", "under"
    )

    private fun normalizeNumberValue(raw: String): String =
        raw.replace(' ', ' ').replace(Regex("\\s+"), " ").trim()

    private fun parseNumericValue(raw: String): Double? {
        val match = Regex("[0-9]+(?:[.,][0-9]+)?").find(
            raw.replace(' ', ' ').replace(" ", "")
        ) ?: return null
        return match.value.replace(',', '.').toDoubleOrNull()
    }

    private fun unitOf(raw: String): String {
        val match = Regex(
            "%|‰|млрд|млн|трлн|тыс\\.?|тысяч|million|billion|trillion|percent|" +
                "га|км²|км2|Гт|т|м³|м3|рублей|рубль|руб\\.?|долларов|доллар|долл\\.?|" +
                "USD|EUR|евро|euro",
            RegexOption.IGNORE_CASE
        ).find(raw)
        return match?.value.orEmpty()
    }

    private val numberToken = Regex(
        "(?<![\\p{L}\\p{N}])(?:\\$|€|₽|£)?\\s?" +
            "[0-9][0-9\\s\\u00A0.,–—-]*\\s?" +
            "(?:%|‰|млрд|млн|трлн|тыс\\.?|тысяч|million|billion|trillion|percent|" +
            "га|км²|км2|Гт|т|м³|м3|рублей|рубль|руб\\.?|долларов|доллар|долл\\.?|" +
            "USD|EUR|евро|euro)" +
            "(?![\\p{L}\\p{N}])",
        RegexOption.IGNORE_CASE
    )

    private fun revisionPrompt(instructions: String): String {
        val value = instructions.trim().take(1500)
        if (value.isBlank()) return ""
        return """
            ДОРАБОТКА ОТ ПОЛЬЗОВАТЕЛЯ:
            $value
            Учти эти пожелания, сохрани опору на доказательства и номера источников.
        """.trimIndent()
    }

    private fun blockTextForPrompt(block: ReportBlock): String = when (block.type) {
        "bullets" -> block.items.joinToString("\n") { "• $it" }
        "metrics" -> block.metrics.orEmpty().joinToString("\n") {
            "${it.value} — ${it.label}"
        }
        "chart" -> block.chart?.let { chart ->
            listOfNotNull(
                chart.title.takeIf { it.isNotBlank() },
                chart.series.joinToString("; ") { series ->
                    "${series.name}: " + series.values.joinToString(", ") {
                        formatNumeric(it) + series.unit
                    }
                }
            ).joinToString(": ")
        }.orEmpty()
        "table" -> block.rows.joinToString("\n") { it.joinToString(" | ") }
        else -> block.text
    }

    private fun formatNumeric(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString()
        else String.format(Locale.US, "%.1f", value)

    // ─────────────────────── outline & report ───────────────────────

    private suspend fun buildOutline(
        session: ResearchSession,
        revisionInstructions: String = ""
    ): ResearchOutline {
        val evidenceBlock = evidenceLedger(session)
        val revision = revisionPrompt(revisionInstructions)
        val prompt = """
            Составь структуру аналитического отчёта.
            Верни ТОЛЬКО JSON: {"title":"...","sections":[{"heading":"...","question_ids":["q1"],"key_points":["..."]}]}.
            Язык: ${session.brief.language}. 4–7 разделов.
            Разделы должны опираться на вопросы, доказательства и цифры,
            не добавляй новые факты. Предусмотри раздел с ключевыми цифрами
            или сравнением, если в данных есть числовые показатели.
            В конце предусмотри выводы.
            $revision

            ВОПРОС: ${session.brief.question}
            ВОПРОСЫ: ${session.questions.joinToString("; ") { "${it.id}: ${it.text}" }}
            ЦИФРЫ:
            ${dataPointsLedger(session).take(5000)}
            ДОКАЗАТЕЛЬСТВА:
            ${evidenceBlock.take(10_000)}
        """.trimIndent()
        val json = askJson(prompt, "Return only valid JSON for the report outline.", 2200)
        val title = json?.string("title")
            ?.let { reportTitle(it, session.brief.question, session.brief.language) }
            ?: fallbackTitle(session.brief.question, session.brief.language)
        val sections = json?.array("sections")?.mapIndexedNotNull { index, element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapIndexedNotNull null
            val rawHeading = obj.string("heading", "title") ?: return@mapIndexedNotNull null
            val cleaned = cleanHeading(rawHeading)
            val heading = if (cleaned.endsWith("?") || cleaned.length > 72) {
                ResearchTopicProfiler.headingFromQuestion(rawHeading, session.brief.language)
            } else {
                cleaned
            }
            val questionIds = obj.array("question_ids")?.mapNotNull {
                if (it.isJsonPrimitive) it.asString else null
            }.orEmpty()
            val keyPoints = obj.array("key_points")?.mapNotNull {
                if (it.isJsonPrimitive) it.asString else null
            }.orEmpty()
            ResearchOutlineSection(heading, questionIds, keyPoints)
        }.orEmpty()
        if (sections.isNotEmpty()) {
            return ResearchOutline(title, mergeSections(sections))
        }
        return ResearchOutline(
            title = fallbackTitle(session.brief.question, session.brief.language),
            sections = mergeSections(
                session.questions.mapIndexed { index, question ->
                    ResearchOutlineSection(
                        heading = ResearchTopicProfiler.headingFromQuestion(
                            question.text,
                            session.brief.language
                        ),
                        questionIds = listOf(question.id),
                        keyPoints = session.evidence
                            .filter { it.questionId == question.id }
                            .take(3)
                            .map { it.claim }
                    )
                }
            )
        )
    }

    private fun mergeSections(
        sections: List<ResearchOutlineSection>
    ): List<ResearchOutlineSection> {
        val merged = linkedMapOf<String, ResearchOutlineSection>()
        sections.forEach { section ->
            val key = section.heading.lowercase()
            val existing = merged[key]
            merged[key] = if (existing == null) {
                section
            } else {
                existing.copy(
                    questionIds = (existing.questionIds + section.questionIds).distinct(),
                    keyPoints = (existing.keyPoints + section.keyPoints).distinct()
                )
            }
        }
        return merged.values.toList()
    }

    private suspend fun buildReport(
        session: ResearchSession,
        outline: ResearchOutline,
        revisionInstructions: String = ""
    ): ReportDocument {
        val evidenceBlock = evidenceLedger(session)
        val revision = revisionPrompt(revisionInstructions)
        val outlineBlock = outline.sections.joinToString("\n") {
            "- ${it.heading} (${it.questionIds.joinToString(",")})"
        }
        val coverageBlock = session.questions.joinToString("\n") {
            "- ${it.id}: ${it.text} — доказательств: ${it.evidenceIds.size}"
        }
        val prompt = """
            Ты аналитик. Напиши отчёт строго по доказательствам.
            Верни ТОЛЬКО JSON:
            {
              "title":"...",
              "subtitle":"...",
              "executive_summary":"...",
              "methodology":"...",
              "key_metrics":[
                 {"label":"...","value":"29,86%","detail":"...","source":2}
              ],
              "sections":[{"heading":"...","blocks":[
                 {"type":"paragraph","text":"...","citations":[1,2]},
                 {"type":"bullets","items":["..."],"citations":[1]},
                 {"type":"metrics","items":[
                    {"label":"...","value":"...","detail":"...","source":1}
                 ]},
                 {"type":"chart","chart_type":"bar","title":"...",
                  "labels":["2024","2025"],"series":[
                    {"name":"...","values":[10,12],"unit":"%"}
                  ],"citations":[1]},
                 {"type":"table","columns":["..."],"rows":[["..."]],"citations":[1]},
                 {"type":"quote","text":"...","citations":[1]},
                 {"type":"callout","text":"...","citations":[1]}
              ]}],
              "contradictions":"...",
              "limitations":"...",
              "conclusion":"..."
            }
            Язык: ${session.brief.language}.
            Правила:
            - Используй только сведения из блоков ЦИФРЫ и ДОКАЗАТЕЛЬСТВА.
            - Каждый факт в paragraph/bullets/table/metrics/chart подкрепляй номерами источников [n].
            - Не выдумывай URL, цифры и названия.
            - Если данных мало, прямо напиши об этом в limitations.
            - Ниже указано фактическое покрытие вопросов; вопросы с малым числом доказательств отметь в limitations.
            - Секции — по структуре ниже.
            - key_metrics: 3–4 главные цифры отчёта, только из блока ЦИФРЫ.
            - Для временных рядов или сравнимых категорий добавь chart с реальными значениями.
            - executive_summary: 3–5 предложений.
            - methodology: как искали и сколько источников.
            - contradictions: противоречия или "Не выявлены".
            - conclusion: выводы 3–5 предложений.
            $revision

            ВОПРОС: ${session.brief.question}
            СТРУКТУРА:
            $outlineBlock
            ПОКРЫТИЕ ВОПРОСОВ:
            $coverageBlock
            ЦИФРЫ:
            ${dataPointsLedger(session).take(5000)}
            ДОКАЗАТЕЛЬСТВА:
            ${evidenceBlock.take(14_000)}
        """.trimIndent()
        val json = askJson(prompt, "Return only valid JSON for a grounded research report.", 6000)
        val report = json?.let { parseReport(it, outline, session) }
        if (report != null && report.sections.isNotEmpty() && hasCitations(report)) {
            return report
        }

        // Монолитный JSON часто обрезается на длинном отчёте. Собираем
        // отчёт по частям: метаданные и каждый раздел отдельным вызовом.
        // Если AI недоступен, каждый вызов быстро вернёт null, и останется
        // детерминированный дайджест доказательств.
        val sourceNumbers = session.sources.mapIndexed { index, source ->
            source.id to (index + 1)
        }.toMap()
        val meta = writeReportMeta(session, outline, revisionInstructions)
        val usedEvidence = mutableSetOf<String>()
        val sections = outline.sections.mapIndexed { index, section ->
            writeReportSection(
                session = session,
                section = section,
                sourceNumbers = sourceNumbers,
                revisionInstructions = revisionInstructions,
                currentSection = session.report?.sections?.getOrNull(index)
            ) ?: fallbackSection(session, section, sourceNumbers, usedEvidence)
        }
        val usefulSections = sections.filterNot { isNoDataSection(it) }
        val anyAiSection = sections.any { section ->
            section.blocks.any { it.citations.isNotEmpty() }
        }
        if (meta == null && !anyAiSection) {
            return fallbackReport(session, outline)
        }
        return ReportDocument(
            title = reportTitle(outline.title, session.brief.question, session.brief.language),
            subtitle = meta?.subtitle.orEmpty().ifBlank { fallbackSubtitle(session) },
            executiveSummary = meta?.summary.orEmpty().ifBlank { fallbackSummary(session) },
            methodology = meta?.methodology.orEmpty().ifBlank { fallbackMethodology(session) },
            keyMetrics = meta?.keyMetrics.orEmpty().ifEmpty { fallbackMetrics(session) },
            sections = if (usefulSections.isEmpty()) sections else usefulSections,
            contradictions = meta?.contradictions.orEmpty(),
            limitations = meta?.limitations.orEmpty().ifBlank { fallbackLimitations(session) },
            conclusion = meta?.conclusion.orEmpty().ifBlank { fallbackConclusion(session) },
            language = session.brief.language,
            generatedAt = System.currentTimeMillis()
        )
    }

    private data class ReportMeta(
        val subtitle: String,
        val summary: String,
        val methodology: String,
        val contradictions: String,
        val limitations: String,
        val conclusion: String,
        val keyMetrics: List<MetricCard>
    )

    private suspend fun writeReportMeta(
        session: ResearchSession,
        outline: ResearchOutline,
        revisionInstructions: String = ""
    ): ReportMeta? {
        val outlineBlock = outline.sections.joinToString("\n") { "- ${it.heading}" }
        val evidenceBlock = evidenceLedger(session)
        val revision = revisionPrompt(revisionInstructions)
        val prompt = """
            Ты редактор аналитического отчёта.
            Верни ТОЛЬКО JSON:
            {
              "subtitle":"...",
              "executive_summary":"...",
              "methodology":"...",
              "contradictions":"...",
              "limitations":"...",
              "conclusion":"...",
              "key_metrics":[
                {"label":"...","value":"29,86%","detail":"...","source":2}
              ]
            }
            Язык: ${session.brief.language}.
            Правила:
            - Используй только сведения из блока ДОКАЗАТЕЛЬСТВА и ЦИФРЫ.
            - executive_summary: 3–5 связных предложений с номерами источников [n].
            - methodology: как искали и сколько источников просмотрено.
            - contradictions: только реальные расхождения между источниками,
              иначе пустая строка или "Не выявлены".
            - limitations: чего не хватает, какие вопросы покрыты слабо.
            - conclusion: 3–5 предложений с выводами и номерами источников [n].
            - subtitle: короткий подзаголовок без повторения вопроса.
            - key_metrics: 3–4 главные цифры отчёта. label — 2–6 слов,
              value — с единицей, detail — короткое пояснение, source — номер источника.
            - Не выдумывай URL, цифры и названия.
            $revision

            ВОПРОС: ${session.brief.question}
            СТРУКТУРА:
            $outlineBlock
            ЦИФРЫ:
            ${dataPointsLedger(session).take(5000)}
            ДОКАЗАТЕЛЬСТВА:
            ${evidenceBlock.take(12_000)}
        """.trimIndent()
        val json = askJson(prompt, "Return only valid JSON for report front matter.", 2200)
            ?: return null
        val summary = json.string("executive_summary", "executiveSummary")
            ?.let { cleanReportText(it) }
            ?.take(2000)
            ?.takeIf { it.length > 40 }
            ?: return null
        return ReportMeta(
            subtitle = json.string("subtitle")?.let { cleanReportText(it) }?.take(220).orEmpty(),
            summary = summary,
            methodology = json.string("methodology")?.let { cleanReportText(it) }?.take(1200).orEmpty(),
            contradictions = normalizeContradictions(json.string("contradictions")),
            limitations = json.string("limitations")?.let { cleanReportText(it) }?.take(1600).orEmpty(),
            conclusion = json.string("conclusion")?.let { cleanReportText(it) }?.take(2000).orEmpty(),
            keyMetrics = parseMetricCards(json.array("key_metrics"), session.sources.size)
        )
    }

    private suspend fun writeReportSection(
        session: ResearchSession,
        section: ResearchOutlineSection,
        sourceNumbers: Map<String, Int>,
        revisionInstructions: String = "",
        currentSection: ReportSection? = null
    ): ReportSection? {
        val sectionEvidence = session.evidence
            .filter { it.questionId in section.questionIds }
            .take(12)
            .ifEmpty { session.evidence.take(8) }
        if (sectionEvidence.isEmpty()) return null
        val ledger = buildString {
            sectionEvidence.forEach { item ->
                val number = sourceNumbers[item.sourceId] ?: return@forEach
                val source = session.sources.firstOrNull { it.id == item.sourceId }
                appendLine("[$number] ${source?.title.orEmpty()}")
                appendLine("  Цитата: \"${item.quote.take(320)}\"")
                if (item.claim.isNotBlank() && item.claim != item.quote) {
                    appendLine("  Тезис: ${item.claim.take(240)}")
                }
            }
        }
        val sectionPoints = session.dataPoints.orEmpty()
            .filter { it.questionId in section.questionIds }
            .take(8)
            .ifEmpty { session.dataPoints.orEmpty().take(6) }
        val pointsBlock = sectionPoints.joinToString("\n") { point ->
            val number = sourceNumbers[point.sourceId]
            val citation = number?.let { " [$it]" }.orEmpty()
            val scope = listOf(point.period, point.geography)
                .filter { it.isNotBlank() }
                .joinToString(", ")
            "- ${point.label}: ${point.value}${if (scope.isBlank()) "" else " ($scope)"}$citation"
        }
        val revision = revisionPrompt(revisionInstructions)
        val currentText = currentSection?.blocks
            ?.joinToString("\n") { blockTextForPrompt(it) }
            ?.take(2500)
            .orEmpty()
        val currentBlock = if (currentText.isBlank()) {
            ""
        } else {
            "\nТЕКУЩАЯ ВЕРСИЯ РАЗДЕЛА (улучши её, не теряя факты):\n$currentText\n"
        }
        val prompt = """
            Ты аналитик. Напиши ОДИН раздел исследовательского отчёта.
            Верни ТОЛЬКО JSON:
            {"blocks":[
               {"type":"paragraph","text":"...","citations":[1]},
               {"type":"bullets","items":["..."],"citations":[1]},
               {"type":"metrics","items":[
                  {"label":"...","value":"...","detail":"...","source":1}
               ]},
               {"type":"chart","chart_type":"bar","title":"...",
                "labels":["..."],"series":[{"name":"...","values":[1,2],"unit":"%"}],
                "citations":[1]},
               {"type":"table","columns":["..."],"rows":[["..."]],"citations":[1]},
               {"type":"quote","text":"...","citations":[1]},
               {"type":"callout","text":"...","citations":[1]}
            ]}
            Язык: ${session.brief.language}.
            Правила:
            - Пиши по существу раздела, 2–4 абзаца ИЛИ 3–5 пунктов; таблица — только если есть сопоставимые данные.
            - Если в блоке ЦИФРЫ есть подходящие значения, добавь metrics или chart с реальными числами.
            - Каждый факт подкрепляй номерами источников [n].
            - Используй только сведения из блоков ЦИФРЫ и ДОКАЗАТЕЛЬСТВА.
            - Не выдумывай URL, цифры и названия.
            - Не повторяй заголовок раздела в тексте.
            - Если доказательств мало, дай короткий честный абзац об этом.
            $revision
            $currentBlock

            ВОПРОС ИССЛЕДОВАНИЯ: ${session.brief.question}
            РАЗДЕЛ: ${section.heading}
            ВОПРОСЫ РАЗДЕЛА: ${section.questionIds.joinToString(", ")}
            ЦИФРЫ:
            $pointsBlock
            ДОКАЗАТЕЛЬСТВА:
            $ledger
        """.trimIndent()
        val json = askJson(prompt, "Return only valid JSON for one report section.", 2000)
            ?: return null
        val blocks = parseBlocks(json, "blocks", session.sources.size)
        if (blocks.isEmpty()) return null
        if (blocks.none { it.citations.isNotEmpty() }) return null
        val heading = json.string("heading")?.let { cleanHeading(it) }
            ?.takeIf { it.isNotBlank() }
            ?: section.heading
        return ReportSection(heading, blocks)
    }

    private fun parseBlocks(
        obj: JsonObject,
        key: String,
        sourceCount: Int
    ): List<ReportBlock> = obj.array(key)?.mapNotNull { blockElement ->
        val block = blockElement.takeIf { it.isJsonObject }?.asJsonObject
            ?: return@mapNotNull null
        val citations = block.array("citations")?.mapNotNull {
            val number = when {
                !it.isJsonPrimitive -> null
                it.asJsonPrimitive.isNumber -> it.asInt
                else -> it.asString.toIntOrNull()
            }
            number?.takeIf { value -> value in 1..sourceCount }
        }.orEmpty()
        val type = block.string("type") ?: "paragraph"
        val metrics = if (type == "metrics") {
            parseMetricCards(block.array("items") ?: block.array("metrics"), sourceCount)
        } else {
            emptyList()
        }
        val chart = if (type == "chart") parseChart(block) else null
        val parsed = ReportBlock(
            type = type,
            text = block.string("text") ?: "",
            items = block.strings("items"),
            columns = block.strings("columns"),
            rows = block.array("rows")?.map { row ->
                row.takeIf { it.isJsonArray }?.asJsonArray?.map {
                    if (it.isJsonPrimitive) it.asString else ""
                }.orEmpty()
            }.orEmpty(),
            citations = citations,
            metrics = metrics,
            chart = chart
        )
        val hasContent = parsed.text.isNotBlank() ||
            parsed.items.any { it.isNotBlank() } ||
            parsed.columns.isNotEmpty() ||
            !parsed.metrics.isNullOrEmpty() ||
            parsed.chart != null
        parsed.takeIf { hasContent }
    }.orEmpty()

    private fun parseMetricCards(
        array: JsonArray?,
        sourceCount: Int
    ): List<MetricCard> = array?.mapNotNull { element ->
        val obj = element.takeIf { it.isJsonObject }?.asJsonObject
            ?: return@mapNotNull null
        val label = obj.string("label", "name")?.let { cleanReportText(it) }?.take(80)
            ?: return@mapNotNull null
        val value = obj.string("value")?.let { cleanReportText(it) }?.take(60)
            ?.takeIf { it.any(Char::isDigit) }
            ?: return@mapNotNull null
        val citation = when (val raw = obj.get("source") ?: obj.get("citation")) {
            null -> null
            else -> if (raw.isJsonPrimitive) {
                if (raw.asJsonPrimitive.isNumber) raw.asInt
                else raw.asString.toIntOrNull()
            } else null
        }?.takeIf { it in 1..sourceCount }
        MetricCard(
            label = label,
            value = value,
            detail = obj.string("detail", "note")?.let { cleanReportText(it) }?.take(160).orEmpty(),
            citation = citation
        )
    }.orEmpty().take(4)

    private fun parseChart(block: JsonObject): ChartSpec? {
        val chartType = block.string("chart_type", "chartType")
            ?.lowercase()
            ?.takeIf { it in setOf("line", "bar", "area") }
            ?: "bar"
        val labels = block.strings("labels")
        val series = block.array("series")?.mapNotNull { element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject
                ?: return@mapNotNull null
            val values = obj.array("values")?.mapNotNull {
                when {
                    !it.isJsonPrimitive -> null
                    it.asJsonPrimitive.isNumber -> it.asDouble
                    else -> it.asString.replace(',', '.').toDoubleOrNull()
                }
            }.orEmpty()
            if (values.isEmpty()) return@mapNotNull null
            ChartSeries(
                name = obj.string("name")?.let { cleanReportText(it) }?.take(80).orEmpty(),
                values = values,
                unit = obj.string("unit")?.let { cleanReportText(it) }?.take(16).orEmpty()
            )
        }.orEmpty()
        if (series.isEmpty()) return null
        return ChartSpec(
            type = chartType,
            title = block.string("title")?.let { cleanReportText(it) }?.take(140).orEmpty(),
            labels = labels,
            series = series
        )
    }


    private fun parseReport(
        json: JsonObject,
        outline: ResearchOutline,
        session: ResearchSession
    ): ReportDocument? {
        val sourceCount = session.sources.size
        val sections = json.array("sections")?.mapIndexedNotNull { index, element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapIndexedNotNull null
            val rawHeading = obj.string("heading", "title") ?: return@mapIndexedNotNull null
            val cleaned = cleanHeading(rawHeading)
            val heading = if (cleaned.endsWith("?") || cleaned.length > 72) {
                ResearchTopicProfiler.headingFromQuestion(rawHeading, session.brief.language)
            } else {
                cleaned
            }
            val blocks = parseBlocks(obj, "blocks", sourceCount)
            if (blocks.isEmpty()) return@mapIndexedNotNull null
            ReportSection(heading, blocks)
        }.orEmpty()
        if (sections.isEmpty()) return null
        return ReportDocument(
            title = reportTitle(
                json.string("title") ?: outline.title,
                session.brief.question,
                session.brief.language
            ),
            subtitle = json.string("subtitle")?.let { cleanReportText(it) }.orEmpty(),
            executiveSummary = json.string("executive_summary", "executiveSummary")
                ?.let { cleanReportText(it) }
                .orEmpty(),
            methodology = json.string("methodology")?.let { cleanReportText(it) }.orEmpty(),
            keyMetrics = parseMetricCards(json.array("key_metrics"), sourceCount),
            sections = sections,
            contradictions = normalizeContradictions(json.string("contradictions")),
            limitations = json.string("limitations")?.let { cleanReportText(it) }.orEmpty(),
            conclusion = json.string("conclusion")?.let { cleanReportText(it) }.orEmpty(),
            language = session.brief.language,
            generatedAt = System.currentTimeMillis()
        )
    }

    private fun sectionAcceptsEvidence(
        session: ResearchSession,
        section: ResearchOutlineSection,
        text: String
    ): Boolean {
        val questions = session.questions.filter { it.id in section.questionIds }
        if (questions.isEmpty()) return true
        val termsByQuestion = session.questions.associate { question ->
            question.id to ResearchPromptCleaner.searchTerms(question.text).toSet()
        }
        val sectionTerms = questions
            .flatMap { termsByQuestion[it.id].orEmpty() }
            .distinct()
            .filter { it.length >= 3 }
        if (sectionTerms.isEmpty()) return true
        val distinctive = sectionTerms.filter { term ->
            session.questions.count { other ->
                term in termsByQuestion[other.id].orEmpty()
            } <= 1
        }
        val terms = if (distinctive.size >= 2) distinctive else sectionTerms
        return terms.any { ResearchTopicProfiler.containsTerm(text, it) }
    }

    private fun isNoDataSection(section: ReportSection): Boolean {
        if (section.blocks.size != 1) return false
        val block = section.blocks.first()
        if (block.type != "paragraph" || block.citations.isNotEmpty()) return false
        val text = block.text.lowercase()
        return text.startsWith("по этому разделу") ||
            text.startsWith("no sufficiently confirmed data")
    }

    internal fun fallbackReport(
        session: ResearchSession,
        outline: ResearchOutline
    ): ReportDocument {
        val sourceNumbers = session.sources.mapIndexed { index, source ->
            source.id to (index + 1)
        }.toMap()
        val usedEvidence = mutableSetOf<String>()
        val points = session.dataPoints.orEmpty()
            .ifEmpty { heuristicDataPoints(session) }
        val fallbackChart = buildFallbackChart(points, session.brief.language)
        val chartSectionIndex = fallbackChart?.let { chart ->
            outline.sections.indexOfFirst { chart.questionId in it.questionIds }
                .takeIf { it >= 0 }
        } ?: 0
        val renderedSections = outline.sections.mapIndexed { index, section ->
            val rendered = fallbackSection(session, section, sourceNumbers, usedEvidence)
            if (fallbackChart != null && index == chartSectionIndex) {
                val chartBlock = ReportBlock(
                    type = "chart",
                    chart = fallbackChart.spec,
                    citations = emptyList()
                )
                rendered.copy(blocks = listOf(chartBlock) + rendered.blocks)
            } else {
                rendered
            }
        }
        val sections = renderedSections.filterNot { isNoDataSection(it) }
        return ReportDocument(
            title = reportTitle(outline.title, session.brief.question, session.brief.language),
            subtitle = fallbackSubtitle(session),
            executiveSummary = fallbackSummary(session),
            methodology = fallbackMethodology(session),
            keyMetrics = fallbackMetrics(session, points),
            sections = sections,
            contradictions = "",
            limitations = fallbackLimitations(session),
            conclusion = fallbackConclusion(session),
            language = session.brief.language,
            generatedAt = System.currentTimeMillis()
        )
    }

    private data class FallbackChart(val spec: ChartSpec, val questionId: String)

    private fun shortChartLabel(label: String): String = label
        .replace(
            Regex(
                "^(Контрактные|Спотовые|Средние|Рыночные)\\s+цены\\s+(на\\s+)?",
                RegexOption.IGNORE_CASE
            ),
            "Цены "
        )
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(20)

    private fun buildFallbackChart(
        points: List<ResearchDataPoint>,
        language: String
    ): FallbackChart? {
        val english = language.lowercase().startsWith("en")
        // 1. Настоящий временной ряд: один показатель, одна единица,
        //    не меньше трёх разных периодов.
        val timeSeriesGroups = points.filter {
            it.numericValue != null &&
                it.unit.isNotBlank() &&
                it.label.isNotBlank() &&
                it.period.isNotBlank()
        }.groupBy { it.unit.lowercase() to it.label.lowercase().take(40) }
            .filter { (_, group) ->
                group.map { it.period }.distinct().size >= 2
            }
        val timeSeries = timeSeriesGroups.maxByOrNull { it.value.size }?.value
        if (timeSeries != null) {
            val pairs = timeSeries.mapNotNull { point ->
                val value = point.numericValue ?: return@mapNotNull null
                point.period to value
            }.distinctBy { it.first }
                .sortedBy { it.first }
                .take(12)
            if (pairs.size >= 2) {
                val unit = timeSeries.first().unit
                val metric = timeSeries.first().label
                return FallbackChart(
                    spec = ChartSpec(
                        type = if (pairs.size >= 3) "line" else "bar",
                        title = if (english) "Dynamics: $metric" else "Динамика: $metric",
                        labels = pairs.map { it.first },
                        series = listOf(
                            ChartSeries(
                                name = if (english) "Values" else "Значения",
                                values = pairs.map { it.second },
                                unit = unit
                            )
                        )
                    ),
                    questionId = timeSeries.first().questionId
                )
            }
        }

        // 2. Сравнение показателей из одной фразы источника
        //    (например, два сопоставимых значения из одной фразы).
        val comparisonGroups = points.filter {
            it.numericValue != null &&
                it.unit.isNotBlank() &&
                it.label.isNotBlank() &&
                it.quote.isNotBlank()
        }.groupBy { it.quote.lowercase().take(140) to it.unit.lowercase() }
            .filter { (_, group) ->
                group.map { it.label.lowercase() }.distinct().size >= 2
            }
        val comparison = comparisonGroups.maxByOrNull { it.value.size }?.value
            ?: return null
        val pairs = comparison
            .distinctBy { it.label.lowercase() }
            .mapNotNull { point ->
                val value = point.numericValue ?: return@mapNotNull null
                shortChartLabel(point.label) to value
            }
            .take(8)
        if (pairs.size < 2) return null
        val unit = comparison.first().unit
        return FallbackChart(
            spec = ChartSpec(
                type = "bar",
                title = if (english) {
                    "Comparison of indicators: $unit"
                } else {
                    "Сравнение показателей: $unit"
                },
                labels = pairs.map { it.first },
                series = listOf(
                    ChartSeries(
                        name = if (english) "Values" else "Значения",
                        values = pairs.map { it.second },
                        unit = unit
                    )
                )
            ),
            questionId = comparison.first().questionId
        )
    }

    private fun fallbackSection(
        session: ResearchSession,
        section: ResearchOutlineSection,
        sourceNumbers: Map<String, Int>,
        usedEvidence: MutableSet<String>
    ): ReportSection {
        var evidence = session.evidence.filter {
            it.questionId in section.questionIds && it.id !in usedEvidence
        }.take(6)
        usedEvidence += evidence.map { it.id }
        val items = evidence.mapNotNull { item ->
            val raw = item.claim.ifBlank { item.quote }
            if (isMetaStatement(raw) || hasNegatedQuantity(raw)) return@mapNotNull null
            if (!sectionAcceptsEvidence(session, section, raw)) return@mapNotNull null
            val text = displayEvidenceText(item, session.brief.language)
            if (text.length < 20) return@mapNotNull null
            sourceNumbers[item.sourceId]?.let { "$text [$it]" } ?: text
        }
        val blocks = if (items.isNotEmpty()) {
            listOf(ReportBlock(type = "bullets", items = items, citations = emptyList()))
        } else {
            listOf(
                ReportBlock(
                    type = "paragraph",
                    text = if (session.brief.language.lowercase().startsWith("en")) {
                        "No sufficiently confirmed data was found for this section."
                    } else {
                        "По этому разделу не удалось найти достаточно подтверждённых данных."
                    },
                    citations = emptyList()
                )
            )
        }
        return ReportSection(section.heading, blocks)
    }

    private fun metricScore(
        point: ResearchDataPoint,
        strong: List<String>
    ): Int {
        val label = point.label
        val labelLower = label.lowercase(Locale.getDefault())
        var score = 0
        if (strong.any { ResearchTopicProfiler.containsTerm(label, it) }) score += 3
        if (point.period.isNotBlank()) score += 1
        if (point.geography.isNotBlank()) score += 1
        if (label.length in 3..40) score += 1
        if (label.any(Char::isDigit)) score -= 2
        val labelWords = label.trim().split(Regex("\\s+")).count { it.isNotBlank() }
        if (labelWords > 4) score -= 1
        if (labelLower.contains(':')) score -= 1
        if (listOf(
                "estimates", "projects", "tight", "said", "according", "expected"
            ).any { labelLower.contains(it) }
        ) {
            score -= 2
        }
        if (Regex(
                "^(январ|феврал|март|апрел|ма[йя]|июн|июл|август|сентябр|" +
                    "октябр|ноябр|декабр|год|месяц|квартал|в |за |к |на )",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(label)
        ) {
            score -= 3
        }
        if (listOf(
                "page", "tracker", "tracking", "update", "chart", "kept",
                "digestion", "inventory", "audits"
            ).any { labelLower.contains(it) }
        ) {
            score -= 3
        }
        return score
    }

    private fun fallbackMetrics(
        session: ResearchSession,
        points: List<ResearchDataPoint>? = null
    ): List<MetricCard> {
        val sourceNumbers = session.sources.mapIndexed { index, source ->
            source.id to (index + 1)
        }.toMap()
        val values = points ?: session.dataPoints.orEmpty()
            .ifEmpty { heuristicDataPoints(session) }
        val strong = ResearchTopicProfiler.terms(
            session.topicProfile,
            session.brief.question
        )
        val ranked = values
            .filter { it.value.any(Char::isDigit) }
            .filterNot { isOffTopicDataPoint(it, session.topicProfile) }
            .map { it to metricScore(it, strong) }
            .sortedWith(
                compareByDescending<Pair<ResearchDataPoint, Int>> { it.second }
                    .thenByDescending { it.first.period }
            )
        val selected = ranked.filter { it.second >= 2 }
            .ifEmpty { ranked }
            .map { it.first }
            .distinctBy { it.label.lowercase() }
            .take(4)
        return selected
            .map { point ->
                val context = listOfNotNull(
                    point.period.takeIf { it.isNotBlank() },
                    point.geography.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                val detail = buildString {
                    if (context.isNotBlank()) {
                        append(context)
                        append(" · ")
                    }
                    append(point.quote.ifBlank { point.label }.take(160))
                }.trim()
                MetricCard(
                    label = point.label,
                    value = point.value,
                    detail = detail,
                    citation = sourceNumbers[point.sourceId]
                )
            }
    }

    private fun fallbackSummary(session: ResearchSession): String {
        val language = session.brief.language
        val sourceNumbers = session.sources.mapIndexed { index, source ->
            source.id to (index + 1)
        }.toMap()
        val selected = session.evidence
            .filterNot {
                hasNegatedQuantity(it.claim.ifBlank { it.quote })
            }
            .map { it to summaryScore(it, language) }
            .sortedByDescending { it.second }
            .map { it.first }
            .distinctBy { it.sourceId }
            .take(3)
        val items = selected.mapNotNull { item ->
            val text = displayEvidenceText(item, language)
            if (text.length < 20) return@mapNotNull null
            sourceNumbers[item.sourceId]?.let { "$text [$it]" } ?: text
        }
        if (items.isNotEmpty()) return items.joinToString("\n")
        return if (language.lowercase().startsWith("en")) {
            "Collected ${session.sources.size} ${sourcesWord(session.sources.size, language)} " +
                "and ${session.evidence.size} ${evidenceWord(session.evidence.size, language)}."
        } else {
            "Собрано ${session.sources.size} ${sourcesWord(session.sources.size, language)} " +
                "и ${session.evidence.size} ${evidenceWord(session.evidence.size, language)}."
        }
    }

    private fun summaryScore(item: ResearchEvidence, language: String): Int {
        val text = item.claim.ifBlank { item.quote }
        var score = if (matchesLanguage(text, language)) 4 else 0
        if (Regex("[0-9]").containsMatchIn(text)) score += 3
        if (Regex("[%$€₽]").containsMatchIn(text)) score += 1
        if (text.length in 60..320) score += 1
        if (isMetaStatement(text)) score -= 5
        return score
    }

    private fun isMetaStatement(text: String): Boolean {
        val lower = text.lowercase()
        val markers = listOf(
            "здесь только", "в этой статье", "в этом отчёте", "на этой странице",
            "this article", "this report examines", "this report aims",
            "this report provides", "this short report", "the report examines",
            "the report is complemented", "this edition includes",
            "in this report", "read online", "executive summary",
            "this page tracks", "we track", "we've compiled",
            "tracked side by side", "ранее мы рассказывали",
            "refreshed daily", "amazon creators api"
        )
        return markers.any { lower.startsWith(it) || lower.contains(it) }
    }

    private fun fallbackSubtitle(session: ResearchSession): String =
        if (session.brief.language.lowercase().startsWith("en")) {
            "Evidence digest from ${session.sources.size} " +
                sourcesWord(session.sources.size, session.brief.language)
        } else {
            "Дайджест подтверждённых фрагментов из ${session.sources.size} " +
                sourcesGenitiveWord(session.sources.size, session.brief.language)
        }

    private fun sourcesGenitiveWord(count: Int, language: String): String =
        if (language.lowercase().startsWith("en")) {
            if (count == 1) "source" else "sources"
        } else {
            pluralRu(count, "источника", "источников", "источников")
        }

    private fun fallbackMethodology(session: ResearchSession): String =
        if (session.brief.language.lowercase().startsWith("en")) {
            "Open-web search and source fetching, exact quote extraction and question coverage checks. " +
                "Sources: ${session.sources.size}, verified fragments: ${session.evidence.size}."
        } else {
            "Поиск и загрузка открытых источников, извлечение точных цитат и проверка покрытия вопросов. " +
                "Источников: ${session.sources.size}, подтверждённых фрагментов: ${session.evidence.size}."
        }

    private fun fallbackLimitations(session: ResearchSession): String = buildString {
        if (session.brief.language.lowercase().startsWith("en")) {
            append("Automatic cross-source contradiction analysis was not performed; ")
            append("some wording follows the source closely and may be in the original language.")
        } else {
            append("Автоматическое сопоставление противоречий не выполнялось; ")
            append("часть формулировок приведена близко к тексту источника и может быть на языке оригинала.")
        }
        val weak = session.questions.filter { it.evidenceIds.size < 2 }
        if (weak.isNotEmpty()) {
            append(
                if (session.brief.language.lowercase().startsWith("en")) {
                    " Weak coverage: "
                } else {
                    " Мало подтверждений по вопросам: "
                }
            )
            append(weak.joinToString("; ") { it.text.take(80) })
            append(".")
        }
    }

    private fun fallbackConclusion(session: ResearchSession): String =
        if (session.brief.language.lowercase().startsWith("en")) {
            "Collected ${session.sources.size} " +
                "${sourcesWord(session.sources.size, session.brief.language)} and " +
                "${session.evidence.size} " +
                "${evidenceWord(session.evidence.size, session.brief.language)}. " +
                "Research questions: ${session.questions.size}. Use the linked primary sources " +
                "for interpretation and comparison."
        } else {
            "Собрано ${session.sources.size} " +
                "${sourcesWord(session.sources.size, session.brief.language)} и " +
                "${session.evidence.size} " +
                "${evidenceWord(session.evidence.size, session.brief.language)}. " +
                "Исследовательских вопросов: ${session.questions.size}. Для интерпретации и сравнения " +
                "данных используйте ссылки на первоисточники в конце отчёта."
        }

    private fun sourcesWord(count: Int, language: String): String =
        if (language.lowercase().startsWith("en")) {
            if (count == 1) "source" else "sources"
        } else {
            pluralRu(count, "источник", "источника", "источников")
        }

    private fun evidenceWord(count: Int, language: String): String =
        if (language.lowercase().startsWith("en")) {
            if (count == 1) "verified fragment" else "verified fragments"
        } else {
            pluralRu(count, "подтверждённый фрагмент", "подтверждённых фрагмента", "подтверждённых фрагментов")
        }

    private fun pluralRu(count: Int, one: String, few: String, many: String): String {
        val mod100 = count % 100
        val mod10 = count % 10
        return when {
            mod100 in 11..14 -> many
            mod10 == 1 -> one
            mod10 in 2..4 -> few
            else -> many
        }
    }

    private fun displayEvidenceText(item: ResearchEvidence, language: String): String {
        val text = cleanEvidenceText(item.claim.ifBlank { item.quote })
        if (text.isBlank()) return ""
        val foreign = language.lowercase().startsWith("ru") &&
            !matchesLanguage(text, language)
        return if (foreign) "«${text.trimEnd('.')}»" else text
    }

    private fun hasCitations(report: ReportDocument): Boolean =
        report.sections.any { section ->
            section.blocks.any { it.citations.isNotEmpty() }
        }

    private fun decodeHtmlEntities(raw: String): String {
        var value = raw
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&#8220;", "\"")
            .replace("&#8221;", "\"")
            .replace("&#8216;", "'")
            .replace("&#8217;", "'")
            .replace("&#8212;", "—")
            .replace("&#8211;", "–")
            .replace("&#8230;", "…")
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
        return value
    }

    private fun cleanEvidenceText(raw: String): String {
        var value = decodeHtmlEntities(raw).replace(Regex("\\s+"), " ").trim()
        value = value.replace(
            Regex(
                "^(quick answer|answer|short answer|короткий ответ|ответ)\\s*:\\s*",
                RegexOption.IGNORE_CASE
            ),
            ""
        )
        value = value.replace(Regex("!\\[[^\\]]*]\\([^)]*\\)"), " ")
        value = value.replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
        value = value.replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
        value = value.replace(
            Regex("(?<![\\p{L}\\p{N}*])\\*([^*\\n]{1,400})\\*(?![*])"),
            "$1"
        )
        value = value.replace(
            Regex("(?<![\\p{L}\\p{N}_])_([^_\\n]{1,400})_(?![\\p{L}\\p{N}_])"),
            "$1"
        )
        value = value.replace(Regex("\\[\\d{1,3}]"), " ")
        value = value.replace(Regex("^[\\s>*#•\\-–—]+"), "")
        value = value.replace(Regex("^\\d{1,2}[.)]\\s+"), "")
        value = value.replace(Regex("(\\d)\\s+(\\d{1,3})(\\s?%)"), "$1–$2$3")
        value = value.replace(Regex("\\s+\\d{1,3}\\s+\\.$"), ".")
        value = value.replace(Regex("\\s+"), " ").trim()
        return value.trim('"', '«', '»', ' ', '-', '–', '—')
    }

    private fun cleanReportText(raw: String): String = raw.trim()
        .replace(Regex("^#{1,6}\\s*"), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun isJunkEvidence(text: String): Boolean {
        if (text.length < 40) return true
        if (ResearchPromptCleaner.isArtifactText(text)) return true
        val replacements = text.count { it == '�' }
        if (replacements >= 3 || replacements * 100 > text.length) return true
        val lower = text.lowercase()
        val hardJunk = listOf(
            "downside risk", "weekly spot", "spot board", "quick answer",
            "price tracking", "price tracker",
            "unsplash", "magnific", "источник:", "source:", "фото:", "image:",
            "refreshed daily", "amazon creators api", "поделитесь с друзьями",
            "share with friends", "revised april", "updated with the latest"
        )
        if (hardJunk.any { lower.contains(it) }) return true
        if (looksLikeScrapedTable(text)) return true
        if (looksLikeHeading(text)) return true
        val junk = listOf(
            "read online", "cookie policy", "subscribe to", "sign in",
            "log in", "all rights reserved", "privacy policy", "terms of use",
            "share this", "advertisement"
        )
        if (text.length < 240 && junk.any { lower.contains(it) }) return true
        if (lower.count { it == '/' } > 5) return true
        if (Regex("^[^\\p{L}\\p{N}]+$").matches(text)) return true
        return false
    }

    private fun looksLikeScrapedTable(text: String): Boolean {
        val dates = Regex("\\b20[0-9]{2}-[0-9]{2}-[0-9]{2}\\b").findAll(text).count()
        val digits = text.count { it.isDigit() }
        val semicolons = text.count { it == ';' }
        return dates >= 1 && digits >= 10 && semicolons >= 2 && text.length < 450
    }

    private fun looksLikeHeading(text: String): Boolean {
        val value = text.trim()
        if (value.length > 140) return false
        val endsSentence = value.any { it == '.' || it == '!' || it == '?' }
        if (endsSentence) {
            return value.endsWith("?") && Regex(
                "^(what|how|when|which|who|why|как|что|какие|какой|когда|почему|сколько)\\b",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(value)
        }
        val words = value.split(Regex("\\s+")).count { it.isNotBlank() }
        return words <= 20
    }

    private fun matchesLanguage(text: String, language: String): Boolean {
        val cyrillic = text.count { it in 'А'..'я' || it == 'ё' || it == 'Ё' }
        val latin = text.count { it in 'A'..'Z' || it in 'a'..'z' }
        return if (language.lowercase().startsWith("en")) {
            latin >= cyrillic
        } else {
            cyrillic > 0
        }
    }

    private fun normalizeContradictions(raw: String?): String {
        val value = raw?.let { cleanReportText(it) }.orEmpty()
        val lower = value.lowercase().trim(' ', '.', '!', '?')
        return if (lower in setOf(
                "", "нет", "не выявлены", "не выявлено",
                "нет данных", "none", "not found", "n/a"
            )
        ) {
            ""
        } else {
            value
        }
    }

    private fun fallbackTitle(question: String, language: String): String {
        val q = ResearchPromptCleaner.distill(question).trim()
        if (q.isBlank()) {
            return if (language.lowercase().startsWith("en")) {
                "Research report"
            } else {
                "Исследовательский отчёт"
            }
        }
        return q.take(160)
    }

    private fun evidenceLedger(session: ResearchSession): String = buildString {
        val sourceNumbers = session.sources.mapIndexed { index, source ->
            source.id to (index + 1)
        }.toMap()
        session.sources.forEach { source ->
            val number = sourceNumbers[source.id] ?: return@forEach
            appendLine("[$number] ${source.title} — ${source.url}")
            session.evidence.filter { it.sourceId == source.id }.take(4).forEach { item ->
                appendLine("  • [${item.questionId}] \"${item.quote.take(300)}\" — ${item.claim.take(220)}")
            }
        }
    }

    private fun dataPointsLedger(session: ResearchSession): String {
        val sourceNumbers = session.sources.mapIndexed { index, source ->
            source.id to (index + 1)
        }.toMap()
        return session.dataPoints.orEmpty().joinToString("\n") { point ->
            val source = sourceNumbers[point.sourceId]
            val citation = source?.let { " [$it]" }.orEmpty()
            val scope = listOf(point.period, point.geography)
                .filter { it.isNotBlank() }
                .joinToString(", ")
            val scopeText = if (scope.isBlank()) "" else " ($scope)"
            "- ${point.label}: ${point.value}$scopeText$citation" +
                if (point.quote.isNotBlank()) " — ${point.quote.take(180)}" else ""
        }
    }

    // ─────────────────────── AI helpers ───────────────────────

    private suspend fun askJson(
        prompt: String,
        system: String,
        maxTokens: Int
    ): JsonObject? {
        val response = runCatching {
            aiRepository.sendMessage(
                messages = listOf(Message.createUserMessage("research", prompt)),
                systemPrompt = system,
                memoryContext = "",
                plainCompletion = true,
                maxTokensOverride = maxTokens
            )
        }.getOrNull() ?: return null
        if (!response.isSuccess) return null
        val text = response.getOrThrow().text.trim()
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val json = text.substring(start, end + 1)
        return runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull()
    }

    private fun reportTitle(raw: String, question: String, language: String): String {
        val cleaned = cleanTitle(raw)
        val promptLike = cleaned.length > 110 ||
            cleaned.contains("составь", ignoreCase = true) ||
            cleaned.contains("интерактивный отчёт", ignoreCase = true) ||
            (cleaned.contains("html", ignoreCase = true) && cleaned.length > 60)
        return if (promptLike) fallbackTitle(question, language) else cleaned
    }

    private fun cleanTitle(raw: String): String = raw
        .trim()
        .replace(Regex("^[#>*\\-–—•\\s]+"), "")
        .trim('"', '«', '»')
        .take(140)
        .ifBlank { "Исследовательский отчёт" }

    private fun cleanHeading(raw: String): String {
        var value = raw.trim()
            .replace(Regex("^#{1,6} *"), "")
            .replace(Regex("^[-–—•*] *"), "")
            .replace(Regex("^[0-9]+[.)] *"), "")
            .replace(Regex("^[qQ][0-9]+[:.)] *"), "")
            .replace('_', ' ')
            .replace(Regex(" +"), " ")
            .trim()
            .trim('"', '«', '»')
        if (value.length > 90) value = value.take(90).trimEnd()
        return value.ifBlank { "Дополнительный раздел" }
    }


    // ─────────────────────── strings & URLs ───────────────────────

    private fun JsonObject.string(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key ->
            get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()
                ?.takeIf { it.isNotBlank() }
        }

    private fun JsonObject.array(key: String): JsonArray? =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray

    private fun JsonObject.jsonObject(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.strings(key: String): List<String> =
        array(key)?.mapNotNull {
            if (it.isJsonPrimitive) it.asString.takeIf { value -> value.isNotBlank() } else null
        }.orEmpty()

    private fun canonicalize(raw: String): String {
        return runCatching {
            val uri = URI(raw)
            val scheme = uri.scheme ?: "https"
            val host = uri.host?.lowercase(Locale.ROOT) ?: return@runCatching raw
            val path = uri.path.orEmpty()
            val query = uri.query.orEmpty()
                .split("&")
                .filter { it.isNotBlank() }
                .filterNot { part ->
                    val key = part.substringBefore("=").lowercase(Locale.ROOT)
                    key.startsWith("utm_") || key in setOf(
                        "fbclid", "gclid", "yclid", "ref", "source"
                    )
                }
                .joinToString("&")
            buildString {
                append(scheme.lowercase(Locale.ROOT)).append("://").append(host)
                if (path.isNotBlank() && path != "/") append(path)
                if (query.isNotBlank()) append('?').append(query)
            }
        }.getOrDefault(raw)
    }

    private fun cleanSourceTitle(raw: String): String = decodeHtmlEntities(raw)
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(200)

    private fun hostOf(url: String): String = runCatching {
        URI(url).host?.removePrefix("www.").orEmpty().ifBlank { url.take(80) }
    }.getOrDefault(url.take(80))

    private fun normalizeForMatch(value: String): String = value
        .lowercase(Locale.ROOT)
        .replace(Regex("\\s+"), " ")
        .replace(Regex("[^\\p{L}\\p{N} ]"), "")
        .trim()
}
