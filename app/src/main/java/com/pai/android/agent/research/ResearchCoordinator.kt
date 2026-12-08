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

            session = collectLocalEvidence(session, preset, maxSources)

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
                        ?: fallbackQueries(question.text, session.brief.language)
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
                            val fetched = fetchSource(result)
                            if (fetched == null) continue
                            val source = ResearchSource(
                                id = "S${session.sources.size + 1}",
                                url = result.link,
                                canonicalUrl = canonical,
                                title = result.title.ifBlank { fetched.title },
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
                            if (extracted.isNotEmpty()) {
                                newEvidence += extracted.size
                                session = update(
                                    session.copy(
                                        evidence = session.evidence + extracted,
                                        questions = applyEvidenceToQuestions(
                                            session.questions,
                                            extracted,
                                            preset
                                        ),
                                        message = "Доказательств: ${session.evidence.size + extracted.size}"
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
        maxSources: Int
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
                val canonical = "rag://$key"
                if (current.sources.any { it.canonicalUrl == canonical }) continue
                val id = "S${current.sources.size + 1}"
                val contentFile = repository.saveSourceText(session.id, id, hit.text)
                val source = ResearchSource(
                    id = id,
                    url = hit.sourceKey.ifBlank { canonical },
                    canonicalUrl = canonical,
                    title = hit.documentTitle,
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
                if (extracted.isNotEmpty()) {
                    current = update(
                        current.copy(
                            evidence = current.evidence + extracted,
                            questions = applyEvidenceToQuestions(
                                current.questions,
                                extracted,
                                preset
                            ),
                            message = "Доказательства из локальных документов: ${current.evidence.size + extracted.size}"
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
        return facets.take(limit).mapIndexed { index, facet ->
            ResearchQuestion(
                id = "q${index + 1}",
                text = if (index == 0) question else "$question — $facet"
            )
        }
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
                map[question.id] = fallbackQueries(question.text, session.brief.language)
            }
        }
        return map
    }

    private fun fallbackQueries(question: String, language: String): List<String> {
        val suffix = if (language.lowercase().startsWith("en")) listOf(
            "latest data statistics",
            "research report",
            "risks limitations"
        ) else listOf(
            "последние данные статистика",
            "исследование обзор",
            "риски ограничения"
        )
        return (listOf(question) + suffix.map { "$question $it" }).distinct()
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
        val prompt = """
            Ты извлекаешь доказательства из источника для исследования.
            Верни ТОЛЬКО JSON: {"evidence":[{"question_id":"q1","quote":"...","claim":"..."}]}.
            quote — точная цитата из текста источника (не пересказ), до 400 символов.
            claim — краткое утверждение на языке исследования, которое подтверждает цитата.
            Для каждого вопроса возьми не более 2 цитат, всего не более 6.
            Не выдумывай факты. Если источник не относится к вопросу — пропусти его.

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
            val quote = obj.string("quote")?.trim()?.takeIf { it.length >= 25 } ?: return@forEach
            if (!sourceNormalized.contains(normalizeForMatch(quote).take(180))) return@forEach
            val claim = obj.string("claim")?.trim()?.take(500) ?: quote
            if (result.any { it.questionId == questionId && it.quote == quote }) return@forEach
            result += ResearchEvidence(
                id = "E${session.evidence.size + result.size + 1}",
                sourceId = source.id,
                questionId = questionId,
                quote = quote.take(400),
                claim = claim
            )
        }
        if (result.isNotEmpty()) return result.take(6)

        // Fallback без AI: выбираем содержательные предложения с ключевыми словами.
        val keywords = questions.flatMap { it.text.lowercase().split(Regex("\\W+")) }
            .filter { it.length > 4 }
            .distinct()
            .take(12)
        val sentences = text.split(Regex("(?<=[.!?])\\s+|\\n+"))
            .map { it.trim().replace(Regex("\\s+"), " ") }
            .filter { it.length in 80..500 }
        val picked = sentences.map { sentence ->
            val lower = sentence.lowercase()
            sentence to keywords.count { lower.contains(it) }
        }.sortedByDescending { it.second }
            .filter { it.second > 0 }
            .take(4)
        val assignedCount = questions.associate { question ->
            question.id to session.evidence.count { it.questionId == question.id }
        }.toMutableMap()
        return picked.mapIndexed { index, (sentence, _) ->
            val lower = sentence.lowercase()
            val scores = questions.map { question ->
                question.id to question.text.lowercase().split(Regex("\\W+"))
                    .filter { it.length > 3 }
                    .count { lower.contains(it) }
            }
            val maxScore = scores.maxOfOrNull { it.second } ?: 0
            val questionId = scores.filter { it.second == maxScore }
                .minByOrNull { assignedCount[it.first] ?: 0 }
                ?.first
                ?: questions.firstOrNull()?.id.orEmpty()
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

    // ─────────────────────── outline & report ───────────────────────

    private suspend fun buildOutline(session: ResearchSession): ResearchOutline {
        val evidenceBlock = evidenceLedger(session)
        val prompt = """
            Составь структуру аналитического отчёта.
            Верни ТОЛЬКО JSON: {"title":"...","sections":[{"heading":"...","question_ids":["q1"],"key_points":["..."]}]}.
            Язык: ${session.brief.language}. 4–7 разделов.
            Разделы должны опираться на вопросы и доказательства, не добавляй новые факты.
            В конце предусмотри выводы.

            ВОПРОС: ${session.brief.question}
            ВОПРОСЫ: ${session.questions.joinToString("; ") { "${it.id}: ${it.text}" }}
            ДОКАЗАТЕЛЬСТВА:
            ${evidenceBlock.take(10_000)}
        """.trimIndent()
        val json = askJson(prompt, "Return only valid JSON for the report outline.", 1400)
        val title = json?.string("title") ?: session.brief.question
        val sections = json?.array("sections")?.mapIndexedNotNull { _, element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapIndexedNotNull null
            val heading = obj.string("heading", "title") ?: return@mapIndexedNotNull null
            val questionIds = obj.array("question_ids")?.mapNotNull {
                if (it.isJsonPrimitive) it.asString else null
            }.orEmpty()
            val keyPoints = obj.array("key_points")?.mapNotNull {
                if (it.isJsonPrimitive) it.asString else null
            }.orEmpty()
            ResearchOutlineSection(heading, questionIds, keyPoints)
        }.orEmpty()
        if (sections.isNotEmpty()) return ResearchOutline(title, sections)
        return ResearchOutline(
            title = session.brief.question,
            sections = session.questions.map { question ->
                ResearchOutlineSection(
                    heading = question.text,
                    questionIds = listOf(question.id),
                    keyPoints = session.evidence
                        .filter { it.questionId == question.id }
                        .take(3)
                        .map { it.claim }
                )
            }
        )
    }

    private suspend fun buildReport(
        session: ResearchSession,
        outline: ResearchOutline
    ): ReportDocument {
        val evidenceBlock = evidenceLedger(session)
        val outlineBlock = outline.sections.joinToString("\n") {
            "- ${it.heading} (${it.questionIds.joinToString(",")})"
        }
        val prompt = """
            Ты аналитик. Напиши отчёт строго по доказательствам.
            Верни ТОЛЬКО JSON:
            {
              "title":"...",
              "subtitle":"...",
              "executive_summary":"...",
              "methodology":"...",
              "sections":[{"heading":"...","blocks":[
                 {"type":"paragraph","text":"...","citations":[1,2]},
                 {"type":"bullets","items":["..."],"citations":[1]},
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
            - Используй только сведения из блока ДОКАЗАТЕЛЬСТВА.
            - Каждый факт в paragraph/bullets/table подкрепляй номерами источников [n].
            - Не выдумывай URL, цифры и названия.
            - Если данных мало, прямо напиши об этом в limitations.
            - Секции — по структуре ниже.
            - executive_summary: 3–5 предложений.
            - methodology: как искали и сколько источников.
            - contradictions: противоречия или "Не выявлены".
            - conclusion: выводы 3–5 предложений.

            ВОПРОС: ${session.brief.question}
            СТРУКТУРА:
            $outlineBlock
            ДОКАЗАТЕЛЬСТВА:
            ${evidenceBlock.take(14_000)}
        """.trimIndent()
        val json = askJson(prompt, "Return only valid JSON for a grounded research report.", 3000)
        val report = json?.let { parseReport(it, outline, session) }
        val hasCitations = report?.sections?.any { section ->
            section.blocks.any { it.citations.isNotEmpty() }
        } == true
        return if (report != null && report.sections.isNotEmpty() && hasCitations) {
            report
        } else {
            fallbackReport(session, outline)
        }
    }

    private fun parseReport(
        json: JsonObject,
        outline: ResearchOutline,
        session: ResearchSession
    ): ReportDocument? {
        val sourceCount = session.sources.size
        val sections = json.array("sections")?.mapIndexedNotNull { _, element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapIndexedNotNull null
            val heading = obj.string("heading", "title") ?: return@mapIndexedNotNull null
            val blocks = obj.array("blocks")?.mapNotNull { blockElement ->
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
                ReportBlock(
                    type = block.string("type") ?: "paragraph",
                    text = block.string("text") ?: "",
                    items = block.strings("items"),
                    columns = block.strings("columns"),
                    rows = block.array("rows")?.map { row ->
                        row.takeIf { it.isJsonArray }?.asJsonArray?.map {
                            if (it.isJsonPrimitive) it.asString else ""
                        }.orEmpty()
                    }.orEmpty(),
                    citations = citations
                )
            }.orEmpty()
            if (blocks.isEmpty()) return@mapIndexedNotNull null
            ReportSection(heading, blocks)
        }.orEmpty()
        if (sections.isEmpty()) return null
        return ReportDocument(
            title = json.string("title") ?: outline.title,
            subtitle = json.string("subtitle").orEmpty(),
            executiveSummary = json.string("executive_summary", "executiveSummary").orEmpty(),
            methodology = json.string("methodology").orEmpty(),
            sections = sections,
            contradictions = json.string("contradictions").orEmpty(),
            limitations = json.string("limitations").orEmpty(),
            conclusion = json.string("conclusion").orEmpty(),
            language = session.brief.language,
            generatedAt = System.currentTimeMillis()
        )
    }

    private fun fallbackReport(
        session: ResearchSession,
        outline: ResearchOutline
    ): ReportDocument {
        val sourceNumbers = session.sources.mapIndexed { index, source ->
            source.id to (index + 1)
        }.toMap()
        val usedEvidence = mutableSetOf<String>()
        val sections = outline.sections.map { section ->
            var evidence = session.evidence.filter {
                it.questionId in section.questionIds && it.id !in usedEvidence
            }.take(4)
            if (evidence.isEmpty()) {
                evidence = session.evidence.filter { it.id !in usedEvidence }.take(2)
            }
            usedEvidence += evidence.map { it.id }
            val blocks = mutableListOf<ReportBlock>()
            evidence.forEach { item ->
                val number = sourceNumbers[item.sourceId] ?: 0
                blocks += ReportBlock(
                    type = "paragraph",
                    text = item.claim.ifBlank { item.quote },
                    citations = listOfNotNull(number.takeIf { it > 0 })
                )
            }
            if (blocks.isEmpty()) {
                blocks += ReportBlock(
                    type = "paragraph",
                    text = "По этому разделу не удалось найти достаточно подтверждённых данных.",
                    citations = emptyList()
                )
            }
            ReportSection(section.heading, blocks)
        }
        val summaryEvidence = session.evidence
            .distinctBy { it.sourceId }
            .take(3)
        val summary = summaryEvidence.mapNotNull { item ->
            val number = sourceNumbers[item.sourceId] ?: return@mapNotNull null
            "${item.claim.ifBlank { item.quote }} [$number]"
        }.joinToString(" ")
        val conclusion = session.evidence
            .distinctBy { it.claim.take(80) }
            .takeLast(3)
            .joinToString(" ") { it.claim.ifBlank { it.quote } }
        return ReportDocument(
            title = outline.title,
            subtitle = "Исследование по запросу: ${session.brief.question}",
            executiveSummary = summary.ifBlank {
                "Собрано ${session.sources.size} источников и ${session.evidence.size} доказательств."
            },
            methodology = "Поиск и загрузка открытых источников, извлечение цитат и проверка покрытия. " +
                "Источников: ${session.sources.size}, доказательств: ${session.evidence.size}.",
            sections = sections,
            contradictions = "Автоматический анализ не выявил явных противоречий; проверьте источники вручную.",
            limitations = "Отчёт собран без финального аналитического прохода AI; " +
                "часть выводов может требовать ручной проверки.",
            conclusion = conclusion,
            language = session.brief.language
        )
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

    private fun hostOf(url: String): String = runCatching {
        URI(url).host?.removePrefix("www.").orEmpty().ifBlank { url.take(80) }
    }.getOrDefault(url.take(80))

    private fun normalizeForMatch(value: String): String = value
        .lowercase(Locale.ROOT)
        .replace(Regex("\\s+"), " ")
        .replace(Regex("[^\\p{L}\\p{N} ]"), "")
        .trim()
}
