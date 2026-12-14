package com.pai.android.agent.research

import android.content.Context
import com.pai.android.agent.Intent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.worker.ResearchWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay

/**
 * Агентский навык глубокого исследования.
 *
 * start  — запускает ResearchWorker и ждёт результат (для чата/задачи);
 * status — состояние сессии;
 * list   — последние исследования;
 * export — пересобрать отчёты в нужных форматах;
 * cancel — остановить фоновую работу.
 */
@Singleton
class ResearchSkill @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: ResearchRepository,
    private val reportRenderer: ReportRenderer
) : Skill {

    override val name: String = "deep_research"
    override val description: String =
        "Глубокое исследование: поиск и чтение источников, доказательства, цитаты и отчёт в MD/HTML/DOCX/PPTX/PDF. " +
            "Оформление отчёта: editorial (журнальный), dashboard (дашборд), brief (кратко), academic (академический). " +
            "Может доработать готовый отчёт по замечаниям пользователя."

    override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean {
        if (params["command"] == name) return true
        val lower = query.lowercase()
        return lower.contains("глубокое исследование") || lower.contains("deep research") ||
            lower.contains("исследуй") || lower.contains("research report") ||
            lower.contains("подготовь отчёт по") || lower.contains("доработай отчёт")
    }

    override fun getToolSchema(): String = """
        {
          "type": "object",
          "properties": {
            "action": {"enum": ["start", "status", "list", "export", "cancel", "revise"]},
            "question": {"type": "string"},
            "instructions": {"type": "string"},
            "depth": {"enum": ["quick", "standard", "deep"]},
            "language": {"type": "string"},
            "formats": {"type": "array", "items": {"enum": ["md", "html", "docx", "pptx", "pdf", "xlsx"]}},
            "deadline_minutes": {"type": "integer"},
            "max_sources": {"type": "integer"},
            "include_local_rag": {"type": "boolean"},
            "style": {"enum": ["editorial", "dashboard", "brief", "academic"]},
            "session_id": {"type": "string"}
          },
          "required": ["action"]
        }
    """.trimIndent()

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        return when ((params["action"] ?: params["command"])?.toString()?.lowercase() ?: "start") {
            "status" -> status(params)
            "list" -> list()
            "export" -> export(params)
            "cancel" -> cancel(params)
            "revise" -> revise(params)
            else -> start(params)
        }
    }

    private suspend fun start(params: Map<String, Any>): SkillResult {
        val question = (params["question"] ?: params["query"])?.toString()?.trim().orEmpty()
        if (question.isBlank()) {
            return SkillResult.Error("Укажите вопрос для исследования")
        }
        val formats = parseFormats(params["formats"])
            .ifEmpty { listOf("md", "html", "docx") }
        val brief = ResearchBrief(
            question = question,
            depth = params["depth"]?.toString()?.lowercase() ?: "standard",
            language = params["language"]?.toString()?.takeIf { it.isNotBlank() } ?: "ru",
            formats = formats,
            maxSources = (params["max_sources"] as? Number)?.toInt() ?: 0,
            deadlineMinutes = (params["deadline_minutes"] as? Number)?.toInt() ?: 0,
            includeLocalRag = parseBoolean(params["include_local_rag"]),
            reportStyle = ResearchReportStyle.normalize(params["style"]?.toString())
        )
        val session = repository.create(brief)
        ResearchWorker.enqueue(context, session.id)

        val preset = ResearchPresets.forDepth(brief.depth, brief.deadlineMinutes)
        val timeoutMs = (preset.deadlineMinutes.coerceIn(3, 45) + 3) * 60_000L
        val deadline = System.currentTimeMillis() + timeoutMs
        var current = session
        while (System.currentTimeMillis() < deadline) {
            delay(2_000)
            current = repository.load(session.id) ?: break
            if (ResearchStatus.isTerminal(current.status)) break
        }

        return when (current.status) {
            ResearchStatus.COMPLETED -> completedResult(current)
            ResearchStatus.FAILED -> SkillResult.Error(
                "Исследование не удалось: ${current.error ?: "неизвестная ошибка"}",
                details = "ID: ${current.id}"
            )
            ResearchStatus.CANCELLED -> SkillResult.Error("Исследование отменено")
            else -> SkillResult.Success(
                message = "🔎 Исследование запущено в фоне.\nID: ${current.id}\n" +
                    "Этап: ${current.stage}, источников: ${current.sources.size}",
                data = mapOf(
                    "research_id" to current.id,
                    "status" to current.status,
                    "stage" to current.stage
                ),
                responseType = ResponseType.TEXT
            )
        }
    }

    private fun completedResult(session: ResearchSession): SkillResult {
        val reports = session.reports
        val primary = reports["docx"] ?: reports["html"] ?: reports["md"]
            ?: reports["pdf"] ?: reports["pptx"] ?: reports.values.firstOrNull()
        val reportLines = reports.entries.joinToString("\n") { (format, path) ->
            "• ${format.uppercase()}: $path"
        }
        val summary = session.report?.executiveSummary?.take(1200)
            ?: session.message
        val message = buildString {
            append("✅ Исследование готово\n")
            append("Источников: ${session.sources.size}, доказательств: ${session.evidence.size}\n")
            if (!summary.isNullOrBlank()) appendLine().appendLine(summary)
            if (reportLines.isNotBlank()) appendLine().appendLine(reportLines)
        }.trim()
        val data = mutableMapOf<String, Any>(
            "research_id" to session.id,
            "status" to session.status,
            "verified" to reports.isNotEmpty(),
            "sources" to session.sources.size,
            "evidence" to session.evidence.size,
            "reports" to reports.values.joinToString("\n")
        )
        primary?.let {
            data["path"] = it
            data["primary_report"] = it
        }
        reports.forEach { (format, path) -> data["${format}_path"] = path }
        return SkillResult.Success(message = message, data = data, responseType = ResponseType.TEXT)
    }

    private fun status(params: Map<String, Any>): SkillResult {
        val id = params["session_id"]?.toString()?.trim()
        val session = if (id.isNullOrBlank()) {
            repository.listSummaries().firstOrNull()?.let { repository.load(it.id) }
        } else {
            repository.load(id)
        } ?: return SkillResult.Error("Исследование не найдено")
        val reportLines = session.reports.entries.joinToString("\n") { "${it.key}: ${it.value}" }
        return SkillResult.Success(
            message = buildString {
                append("🔎 ${session.brief.question}\n")
                append("Статус: ${session.status}, этап: ${session.stage}, прогресс: ${(session.progress * 100).toInt()}%\n")
                append("Источников: ${session.sources.size}, доказательств: ${session.evidence.size}")
                if (reportLines.isNotBlank()) appendLine().appendLine(reportLines)
                session.error?.let { appendLine().appendLine("Ошибка: $it") }
            },
            data = mapOf(
                "research_id" to session.id,
                "status" to session.status,
                "stage" to session.stage,
                "progress" to session.progress,
                "verified" to session.reports.isNotEmpty()
            ),
            responseType = ResponseType.TEXT
        )
    }

    private fun list(): SkillResult {
        val summaries = repository.listSummaries().take(15)
        if (summaries.isEmpty()) {
            return SkillResult.Success("Исследований пока нет.", responseType = ResponseType.TEXT)
        }
        val text = summaries.joinToString("\n\n") { summary ->
            "• ${summary.question.take(120)}\n" +
                "  ${summary.status} / ${summary.stage} · источников: ${summary.sourceCount}"
        }
        return SkillResult.Success(
            message = "Исследования:\n\n$text",
            data = mapOf("count" to summaries.size),
            responseType = ResponseType.TEXT
        )
    }

    private suspend fun export(params: Map<String, Any>): SkillResult {
        val id = params["session_id"]?.toString()?.trim()
            ?: return SkillResult.Error("Укажите session_id")
        val session = repository.load(id)
            ?: return SkillResult.Error("Исследование не найдено")
        if (session.report == null) {
            return SkillResult.Error("У исследования ещё нет текста отчёта")
        }
        val formats = parseFormats(params["formats"])
            .ifEmpty { session.brief.formats }
        val style = params["style"]?.toString()?.takeIf { it.isNotBlank() }
        val brief = session.brief.copy(
            formats = formats,
            reportStyle = style?.let { ResearchReportStyle.normalize(it) } ?: session.brief.reportStyle
        )
        val version = session.revisions.orEmpty()
            .maxOfOrNull { it.version }
            ?: 1
        val rendered = reportRenderer.renderAll(
            session.copy(brief = brief),
            version = version
        )
        val updated = session.copy(
            brief = brief,
            reports = session.reports + rendered.reports,
            message = if (rendered.errors.isEmpty()) session.message
            else "Экспорт с замечаниями: ${rendered.errors.joinToString("; ")}"
        )
        repository.save(updated)
        if (rendered.reports.isEmpty()) {
            return SkillResult.Error(
                "Не удалось собрать отчёты",
                details = rendered.errors.joinToString("; ")
            )
        }
        val primary = rendered.reports["docx"] ?: rendered.reports["html"] ?: rendered.reports.values.first()
        val data = mutableMapOf<String, Any>(
            "research_id" to session.id,
            "path" to primary,
            "verified" to true
        )
        rendered.reports.forEach { (format, path) -> data["${format}_path"] = path }
        return SkillResult.Success(
            message = "✅ Отчёты обновлены:\n" + rendered.reports.entries.joinToString("\n") {
                "• ${it.key.uppercase()}: ${it.value}"
            },
            data = data,
            responseType = ResponseType.TEXT
        )
    }

    private suspend fun revise(params: Map<String, Any>): SkillResult {
        val id = params["session_id"]?.toString()?.trim()
            ?: return SkillResult.Error("Укажите session_id исследования")
        val instructions = (params["instructions"] ?: params["query"])
            ?.toString()?.trim().orEmpty()
        if (instructions.isBlank()) {
            return SkillResult.Error("Опишите, что нужно доработать в отчёте")
        }
        val session = repository.load(id)
            ?: return SkillResult.Error("Исследование не найдено")
        if (session.status == ResearchStatus.RUNNING || session.status == ResearchStatus.QUEUED) {
            return SkillResult.Error("Исследование ещё выполняется; дождитесь результата")
        }
        if (session.report == null) {
            return SkillResult.Error("У исследования ещё нет готового отчёта")
        }
        repository.save(
            session.copy(
                status = ResearchStatus.QUEUED,
                stage = ResearchStage.DRAFT,
                progress = 0f,
                message = "Доработка отчёта",
                error = null,
                updatedAt = System.currentTimeMillis()
            )
        )
        ResearchWorker.enqueueRevision(context, id, instructions)

        val deadline = System.currentTimeMillis() + 10 * 60_000L
        var current = repository.load(id) ?: session
        while (System.currentTimeMillis() < deadline) {
            delay(2_000)
            current = repository.load(id) ?: break
            if (ResearchStatus.isTerminal(current.status)) break
        }
        return when (current.status) {
            ResearchStatus.COMPLETED -> completedResult(current)
            ResearchStatus.FAILED -> SkillResult.Error(
                "Не удалось доработать отчёт: ${current.error ?: "неизвестная ошибка"}",
                details = "ID: ${current.id}"
            )
            ResearchStatus.CANCELLED -> SkillResult.Error("Доработка отменена")
            else -> SkillResult.Success(
                message = "✍️ Доработка запущена в фоне.\nID: ${current.id}\n" +
                    "Этап: ${current.stage}",
                data = mapOf(
                    "research_id" to current.id,
                    "status" to current.status,
                    "stage" to current.stage
                ),
                responseType = ResponseType.TEXT
            )
        }
    }

    private fun cancel(params: Map<String, Any>): SkillResult {
        val id = params["session_id"]?.toString()?.trim()
            ?: return SkillResult.Error("Укажите session_id")
        val session = repository.load(id)
            ?: return SkillResult.Error("Исследование не найдено")
        ResearchWorker.cancel(context, id)
        repository.save(
            session.copy(
                status = ResearchStatus.CANCELLED,
                stage = ResearchStage.DONE,
                message = "Исследование отменено",
                finishedAt = System.currentTimeMillis()
            )
        )
        return SkillResult.Success(
            message = "Исследование ${session.id} отменено",
            data = mapOf("research_id" to session.id, "status" to ResearchStatus.CANCELLED)
        )
    }

    private fun parseBoolean(raw: Any?): Boolean = when (raw) {
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        else -> raw?.toString()?.trim()?.lowercase() in setOf("true", "1", "yes", "on")
    }

    private fun parseFormats(raw: Any?): List<String> {
        return when (raw) {
            null -> emptyList()
            is List<*> -> raw.mapNotNull { it?.toString()?.trim()?.lowercase() }
            else -> raw.toString()
                .trim()
                .removeSurrounding("[", "]")
                .replace("\"", "")
                .replace("'", "")
                .split(",", ";", " ")
                .map { it.trim().lowercase() }
                .filter { it.isNotBlank() }
        }.distinct()
    }
}
