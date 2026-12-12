package com.pai.android.agent.delegate

import android.content.Context
import com.pai.android.agent.AgentResponse
import com.pai.android.agent.Intent
import com.pai.android.agent.ReActAgent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.SchedulerNotifier
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillRegistry
import com.pai.android.agent.SkillResult
import com.pai.android.agent.ToolRegistry
import com.pai.android.agent.capability.Capability
import com.pai.android.agent.capability.SkillCapability
import com.pai.android.agent.capability.ToolCapability
import com.pai.android.agent.runtime.AgentActionPolicy
import com.pai.android.worker.DelegateJobWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout

/**
 * Суб-агенты: несколько изолированных ReAct-исполнителей с ограниченным
 * набором инструментов. Основной агент получает их наблюдения и сам
 * синтезирует итог — поэтому контекст не раздувается чужими шагами.
 *
 * Поддерживает синхронный запуск и фоновые задания с журналом прогресса,
 * отменой и артефактами. Фоновые задания переживают перезапуск процесса
 * в виде журнала (незавершённые помечаются INTERRUPTED).
 */
@Singleton
class DelegateSkill @Inject constructor(
    @ApplicationContext private val context: Context,
    private val reactAgent: ReActAgent,
    private val toolRegistry: ToolRegistry,
    private val skillRegistry: SkillRegistry,
    private val actionPolicy: AgentActionPolicy,
    private val jobStore: DelegateJobStore,
    private val notifier: SchedulerNotifier
) : Skill {

    override val name: String = "delegate"
    override val description: String =
        "Run up to 4 isolated sub-agents in parallel or sequentially. Each gets a goal, " +
            "optional shared context and an allowlist of tools, then returns a compact result. " +
            "Use sync mode for quick branches; use delegate_start for a background job, then " +
            "delegate_status/delegate_result/delegate_cancel. Sub-agents report created files " +
            "as ARTIFACT: <path>; those paths are collected and returned."

    private val jobs = ConcurrentHashMap<String, DelegateJobSnapshot>()

    init {
        runCatching { jobStore.load() }
            .getOrDefault(emptyList())
            .forEach { jobs[it.id] = it }
        // После смерти процесса WorkManager поднимет незавершённые job.
        resumePendingJobs()
    }

    /** Повторно ставит в очередь задания, пережившие перезапуск процесса. */
    fun resumePendingJobs() {
        jobs.values.filter { it.status == DelegateJobStatus.RUNNING }.forEach { job ->
            runCatching { DelegateJobWorker.enqueue(context, job.id) }
        }
    }

    override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean {
        val command = (params["command"] ?: params["action"])?.toString()?.lowercase()
        return command == name || command in COMMANDS
    }

    override fun getToolSchema(): String = """
        {
          "type": "object",
          "properties": {
            "command": {
              "enum": ["run", "delegate_start", "delegate_status", "delegate_cancel", "delegate_result", "delegate_list"],
              "description": "run = wait for results (default); delegate_start = background job; delegate_status/delegate_result/delegate_cancel/delegate_list work with job_id."
            },
            "job_id": {"type": "string", "description": "Background delegate job id."},
            "name": {"type": "string", "description": "Human-readable job name."},
            "tasks": {
              "type": "array",
              "items": {"type": "string"},
              "description": "Up to 4 independent subtask prompts. Each runs as a separate agent with its own context."
            },
            "task": {"type": "string", "description": "Single subtask when tasks is omitted."},
            "goal": {"type": "string", "description": "Overall goal shared with every sub-agent."},
            "context": {"type": "string", "description": "Shared facts/constraints, e.g. the user question and known data."},
            "allowed_tools": {
              "type": "array",
              "items": {"type": "string"},
              "description": "Tool allowlist. Default: web_search, web_fetch. Use only read-oriented tools unless the user explicitly asked for writes."
            },
            "allowed_skills": {
              "type": "array",
              "items": {"type": "string"},
              "description": "Optional skill allowlist (web_fetch, web_search, weather, location, app_help, rag, office, diagram, email, calendar, contacts, browser). Dangerous commands still stop for approval."
            },
            "parallel": {"type": "boolean", "description": "Run subtasks in parallel, default true."},
            "max_steps": {"type": "integer", "description": "Max ReAct steps per sub-agent, default 12."},
            "timeout_minutes": {"type": "integer", "description": "Per-subtask timeout, default 5 minutes."}
          },
          "required": []
        }
    """.trimIndent()

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val command = (params["command"] ?: params["action"])
            ?.toString()?.trim()?.lowercase()
        return when (command) {
            null, "", "run", "delegate" -> runSync(params)
            "delegate_start", "start" -> startJob(params)
            "delegate_status", "status" -> jobStatus(params)
            "delegate_list", "list" -> listJobs()
            "delegate_cancel", "cancel", "stop" -> cancelJob(params)
            "delegate_result", "result", "results" -> jobResult(params)
            else -> runSync(params)
        }
    }

    private suspend fun runSync(params: Map<String, Any>): SkillResult {
        val outcome = prepare(params)
        val prepared = outcome.prepared ?: return outcome.error ?: SkillResult.Error("Не удалось подготовить делегирование")
        val results = runPrepared(prepared)
        return formatSyncResult(prepared, results)
    }

    private fun startJob(params: Map<String, Any>): SkillResult {
        val outcome = prepare(params)
        val prepared = outcome.prepared ?: return outcome.error ?: SkillResult.Error("Не удалось подготовить делегирование")
        val id = DelegateJobIds.newId()
        val now = System.currentTimeMillis()
        val job = DelegateJobSnapshot(
            id = id,
            name = prepared.name,
            goal = prepared.goal,
            createdAt = now,
            updatedAt = now,
            tasks = prepared.tasks.mapIndexed { index, task ->
                DelegateTaskState(index = index, task = task)
            },
            sharedContext = prepared.sharedContext,
            allowedTools = prepared.allowedTools,
            allowedSkills = prepared.allowedSkills,
            maxSteps = prepared.maxSteps,
            timeoutMinutes = prepared.timeoutMinutes,
            parallel = prepared.parallel
        )
        jobs[id] = job
        persist()
        // WorkManager, а не корутина процесса: job переживёт kill и продолжит
        // с невыполненных задач.
        DelegateJobWorker.enqueue(context, id)
        return SkillResult.Success(
            "🚀 Фоновое делегирование запущено: ${prepared.tasks.size} суб-агент(ов)\n" +
                "ID: $id\n" +
                "Проверить: delegate_status job_id=$id\n" +
                "Результат: delegate_result job_id=$id\n" +
                "Остановить: delegate_cancel job_id=$id",
            mapOf(
                "job_id" to id,
                "status" to DelegateJobStatus.RUNNING.name,
                "tasks" to prepared.tasks.size
            ),
            ResponseType.TEXT
        )
    }

    /**
     * Точка входа WorkManager. Возвращает true, когда job терминален;
     * false — WorkManager должен повторить попытку (лимит времени/процесс).
     */
    suspend fun executeBackgroundJob(id: String): Boolean {
        val snapshot = jobs[id] ?: runCatching {
            jobStore.load().firstOrNull { it.id == id }
        }.getOrNull()?.also { jobs[id] = it } ?: return true
        if (snapshot.isTerminal || snapshot.status == DelegateJobStatus.INTERRUPTED) {
            return true
        }
        val prepared = runCatching { preparedFromSnapshot(snapshot) }.getOrNull()
        if (prepared == null) {
            updateJob(id) {
                it.copy(
                    status = DelegateJobStatus.FAILED,
                    error = "Не удалось восстановить параметры фонового задания"
                )
            }
            notifyJob(id)
            return true
        }
        updateJob(id) {
            if (it.isTerminal) it else it.copy(
                status = DelegateJobStatus.RUNNING,
                error = ""
            )
        }
        runJob(id, prepared)
        return jobs[id]?.isTerminal == true
    }

    fun failBackgroundJob(id: String, reason: String) {
        updateJob(id) {
            if (it.isTerminal) it else it.copy(
                status = DelegateJobStatus.FAILED,
                error = reason
            )
        }
        notifyJob(id)
    }

    private fun preparedFromSnapshot(job: DelegateJobSnapshot): Prepared {
        val result = prepare(
            mapOf(
                "tasks" to job.tasks.sortedBy { it.index }.map { it.task },
                "name" to job.name,
                "goal" to job.goal,
                "context" to job.sharedContext,
                "allowed_tools" to job.allowedTools,
                "allowed_skills" to job.allowedSkills,
                "max_steps" to job.maxSteps,
                "timeout_minutes" to job.timeoutMinutes,
                "parallel" to job.parallel
            )
        )
        return result.prepared
            ?: throw IllegalStateException(
                (result.error as? SkillResult.Error)?.message
                    ?: "Нет sub-agent конфигурации"
            )
    }

    private suspend fun runJob(id: String, prepared: Prepared) {
        try {
            val pendingIndexes = jobs[id]?.tasks
                ?.filter {
                    it.status == DelegateTaskStatus.PENDING ||
                        it.status == DelegateTaskStatus.RUNNING
                }
                ?.map { it.index }
                ?: prepared.tasks.indices.toList()
            if (prepared.parallel) {
                supervisorScope {
                    pendingIndexes.map { index ->
                        async(Dispatchers.IO) {
                            runTrackedTask(id, index, prepared.tasks[index], prepared)
                        }
                    }.awaitAll()
                }
            } else {
                pendingIndexes.forEach { index ->
                    runTrackedTask(id, index, prepared.tasks[index], prepared)
                }
            }
            val snapshot = jobs[id] ?: return
            if (snapshot.status == DelegateJobStatus.CANCELLED) return
            val succeeded = snapshot.succeeded
            val status = when {
                succeeded == 0 -> DelegateJobStatus.FAILED
                succeeded < snapshot.tasks.size -> DelegateJobStatus.PARTIAL
                else -> DelegateJobStatus.COMPLETED
            }
            updateJob(id) { job ->
                if (job.status == DelegateJobStatus.CANCELLED ||
                    job.status == DelegateJobStatus.INTERRUPTED
                ) {
                    job
                } else {
                    job.copy(
                        status = status,
                        error = if (status == DelegateJobStatus.FAILED) {
                            job.tasks.joinToString("; ") { it.error }.take(500)
                        } else {
                            ""
                        }
                    )
                }
            }
            notifyJob(id)
        } catch (e: CancellationException) {
            // Пользовательская отмена уже помечена. Остановка WorkManager
            // системой не должна превращать job в CANCELLED — её надо
            // продолжить при следующем запуске.
            if (jobs[id]?.status == DelegateJobStatus.CANCELLED) {
                markJobCancelled(id)
            }
            throw e
        } catch (e: Exception) {
            updateJob(id) {
                it.copy(
                    status = DelegateJobStatus.FAILED,
                    error = e.message ?: e.javaClass.simpleName
                )
            }
            notifyJob(id)
        }
    }

    private suspend fun runTrackedTask(
        id: String,
        index: Int,
        task: String,
        prepared: Prepared
    ): SubAgentResult {
        markTask(id, index, DelegateTaskStatus.RUNNING, startedAt = System.currentTimeMillis())
        val result = runOne(index, task, prepared.context, prepared.capabilities, prepared.maxSteps, prepared.timeoutMs)
        val artifacts = DelegateArtifacts.extract(result.answer)
        markTask(
            id = id,
            index = index,
            status = if (result.error == null) {
                DelegateTaskStatus.COMPLETED
            } else {
                DelegateTaskStatus.ERROR
            },
            answer = result.answer,
            error = result.error.orEmpty(),
            artifacts = artifacts,
            finishedAt = System.currentTimeMillis()
        )
        return result.copy(artifacts = artifacts)
    }

    private fun markTask(
        id: String,
        index: Int,
        status: DelegateTaskStatus,
        answer: String = "",
        error: String = "",
        artifacts: List<String> = emptyList(),
        startedAt: Long = 0L,
        finishedAt: Long = 0L
    ) {
        updateJob(id) { job ->
            if (job.status == DelegateJobStatus.CANCELLED) return@updateJob job
            job.copy(
                tasks = job.tasks.map { task ->
                    if (task.index != index) {
                        task
                    } else {
                        task.copy(
                            status = status,
                            answer = answer,
                            error = error,
                            artifacts = artifacts,
                            startedAt = if (startedAt > 0) startedAt else task.startedAt,
                            finishedAt = if (finishedAt > 0) finishedAt else task.finishedAt
                        )
                    }
                }
            )
        }
    }

    private fun markJobCancelled(id: String) {
        updateJob(id) { job ->
            if (job.status in setOf(
                    DelegateJobStatus.CANCELLED,
                    DelegateJobStatus.COMPLETED,
                    DelegateJobStatus.PARTIAL,
                    DelegateJobStatus.FAILED,
                    DelegateJobStatus.INTERRUPTED
                )
            ) {
                return@updateJob job
            }
            val now = System.currentTimeMillis()
            job.copy(
                status = DelegateJobStatus.CANCELLED,
                error = "Отменено пользователем",
                tasks = job.tasks.map { task ->
                    if (task.status == DelegateTaskStatus.PENDING ||
                        task.status == DelegateTaskStatus.RUNNING
                    ) {
                        task.copy(
                            status = DelegateTaskStatus.CANCELLED,
                            error = "Отменено пользователем",
                            finishedAt = now
                        )
                    } else {
                        task
                    }
                }
            )
        }
    }

    private fun cancelJob(params: Map<String, Any>): SkillResult {
        val id = jobId(params)
            ?: return SkillResult.Error("Укажите job_id фонового делегирования")
        val job = jobs[id]
            ?: return SkillResult.Error("Задание $id не найдено")
        if (job.status != DelegateJobStatus.RUNNING &&
            job.status != DelegateJobStatus.INTERRUPTED
        ) {
            return SkillResult.Error(
                "Задание $id уже завершено: ${statusLabel(job.status)}"
            )
        }
        markJobCancelled(id)
        DelegateJobWorker.cancel(context, id)
        return SkillResult.Success(
            "⏹ Задание $id остановлено",
            mapOf("job_id" to id, "status" to DelegateJobStatus.CANCELLED.name),
            ResponseType.TEXT
        )
    }

    private fun jobStatus(params: Map<String, Any>): SkillResult {
        val id = jobId(params) ?: return listJobs()
        val job = jobs[id]
            ?: return SkillResult.Error("Задание $id не найдено")
        return SkillResult.Success(
            formatJob(job, includeAnswers = false),
            mapOf(
                "job_id" to job.id,
                "status" to job.status.name,
                "succeeded" to job.succeeded,
                "tasks" to job.tasks.size,
                "artifacts" to job.tasks.flatMap { it.artifacts }
            ),
            ResponseType.TEXT
        )
    }

    private fun listJobs(): SkillResult {
        val all = jobs.values.sortedByDescending { it.createdAt }
        if (all.isEmpty()) {
            return SkillResult.Success(
                "Фоновых делегирований пока нет",
                data = mapOf("count" to 0),
                responseType = ResponseType.TEXT
            )
        }
        val message = buildString {
            appendLine("🤖 Фоновые делегирования (${all.size}):")
            all.forEach { job ->
                appendLine(
                    "• [${job.id}] ${statusLabel(job.status)} · ${job.succeeded}/${job.tasks.size} · " +
                        job.name.take(120)
                )
            }
        }.trim()
        return SkillResult.Success(
            message,
            mapOf(
                "count" to all.size,
                "jobs" to all.joinToString("\n") {
                    "${it.id}\t${it.status.name}\t${it.succeeded}/${it.tasks.size}\t${it.name}"
                }
            ),
            ResponseType.TEXT
        )
    }

    private fun jobResult(params: Map<String, Any>): SkillResult {
        val id = jobId(params)
            ?: return SkillResult.Error("Укажите job_id фонового делегирования")
        val job = jobs[id]
            ?: return SkillResult.Error("Задание $id не найдено")
        if (job.status == DelegateJobStatus.RUNNING) {
            return SkillResult.Success(
                "⏳ Задание $id ещё выполняется.\n\n" +
                    formatJob(job, includeAnswers = false),
                mapOf("job_id" to id, "status" to job.status.name, "running" to true),
                ResponseType.TEXT
            )
        }
        return SkillResult.Success(
            formatJob(job, includeAnswers = true),
            mapOf(
                "job_id" to id,
                "status" to job.status.name,
                "succeeded" to job.succeeded,
                "artifacts" to job.tasks.flatMap { it.artifacts },
                "results" to job.tasks.map {
                    mapOf(
                        "task" to it.task,
                        "answer" to it.answer.take(6_000),
                        "error" to it.error,
                        "artifacts" to it.artifacts
                    )
                }
            ),
            ResponseType.TEXT
        )
    }

    private fun formatJob(job: DelegateJobSnapshot, includeAnswers: Boolean): String = buildString {
        appendLine("🤖 ${job.name.ifBlank { job.id }} · ${statusLabel(job.status)}")
        appendLine("ID: ${job.id} · ${job.succeeded}/${job.tasks.size} успешно")
        job.tasks.sortedBy { it.index }.forEach { task ->
            appendLine()
            appendLine(
                "${taskSymbol(task.status)} ${task.index + 1}. ${task.task.take(200)}"
            )
            append("   ${taskStatusLabel(task.status)}")
            if (task.finishedAt > 0 && task.startedAt > 0) {
                append(" · ${(task.finishedAt - task.startedAt) / 1000} с")
            }
            appendLine()
            if (task.error.isNotBlank()) appendLine("   Ошибка: ${task.error.take(500)}")
            if (includeAnswers && task.answer.isNotBlank()) {
                appendLine(task.answer.take(4_000))
            } else if (!includeAnswers && task.answer.isNotBlank()) {
                appendLine("   ${task.answer.take(160).replace("\n", " ")}")
            }
            task.artifacts.forEach { appendLine("   📎 $it") }
        }
        if (job.error.isNotBlank()) appendLine().append("Ошибка задания: ${job.error.take(500)}")
    }.trim()

    private fun notifyJob(id: String) {
        val job = jobs[id] ?: return
        val artifacts = job.tasks.flatMap { it.artifacts }
        val text = buildString {
            appendLine("Суб-агенты: ${job.succeeded}/${job.tasks.size}")
            job.tasks.sortedBy { it.index }.forEach { task ->
                appendLine("${taskSymbol(task.status)} ${task.task.take(100)}")
                if (task.error.isNotBlank()) appendLine("  ${task.error.take(160)}")
            }
            if (artifacts.isNotEmpty()) {
                appendLine()
                appendLine("Артефакты:")
                artifacts.forEach { appendLine(it) }
            }
        }.trim()
        runCatching { notifier.post("delegate-${job.id}", job.name, text) }
    }

    private fun updateJob(
        id: String,
        transform: (DelegateJobSnapshot) -> DelegateJobSnapshot
    ): DelegateJobSnapshot? {
        val updated = jobs.compute(id) { _, current ->
            current?.let { transform(it.copy(updatedAt = System.currentTimeMillis())) }
        }
        if (updated != null) persist()
        return updated
    }

    private fun persist() {
        jobStore.save(jobs.values.toList())
    }

    private suspend fun runPrepared(prepared: Prepared): List<SubAgentResult> =
        if (prepared.parallel) {
            supervisorScope {
                prepared.tasks.mapIndexed { index, task ->
                    async(Dispatchers.IO) {
                        runOne(
                            index,
                            task,
                            prepared.context,
                            prepared.capabilities,
                            prepared.maxSteps,
                            prepared.timeoutMs
                        )
                    }
                }.awaitAll()
            }
        } else {
            prepared.tasks.mapIndexed { index, task ->
                runOne(
                    index,
                    task,
                    prepared.context,
                    prepared.capabilities,
                    prepared.maxSteps,
                    prepared.timeoutMs
                )
            }
        }

    private suspend fun runOne(
        index: Int,
        task: String,
        context: String,
        capabilities: List<Capability>,
        maxSteps: Int,
        timeoutMs: Long
    ): SubAgentResult {
        return try {
            val response = withTimeout(timeoutMs) {
                reactAgent.processRequest(
                    query = task,
                    context = context,
                    maxSteps = maxSteps,
                    capabilities = capabilities
                )
            }
            when (response) {
                is AgentResponse.Success -> SubAgentResult(
                    index = index,
                    task = task,
                    answer = response.answer
                )
                is AgentResponse.Error -> SubAgentResult(
                    index = index,
                    task = task,
                    error = response.error
                )
                else -> SubAgentResult(
                    index = index,
                    task = task,
                    error = "Неизвестный ответ суб-агента"
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            SubAgentResult(index, task, error = "Таймаут ${timeoutMs / 60_000} мин")
        } catch (e: Exception) {
            SubAgentResult(index, task, error = e.message ?: e.javaClass.simpleName)
        }
    }

    private data class SubAgentResult(
        val index: Int,
        val task: String,
        val answer: String = "",
        val error: String? = null,
        val artifacts: List<String> = emptyList()
    )

    private data class Prepared(
        val tasks: List<String>,
        val name: String,
        val goal: String,
        val context: String,
        val capabilities: List<Capability>,
        val allowedNames: Set<String>,
        val maxSteps: Int,
        val timeoutMs: Long,
        val timeoutMinutes: Int,
        val parallel: Boolean,
        val sharedContext: String,
        val allowedTools: List<String>,
        val allowedSkills: List<String>
    )

    private data class PrepareResult(
        val prepared: Prepared? = null,
        val error: SkillResult? = null
    )

    private fun prepare(params: Map<String, Any>): PrepareResult {
        val tasks = parseTasks(params)
        if (tasks.isEmpty()) {
            return PrepareResult(
                error = SkillResult.Error("Укажите tasks — до 4 независимых подзадач")
            )
        }
        if (tasks.size > 4) {
            return PrepareResult(
                error = SkillResult.Error(
                    "Максимум 4 суб-агента за один вызов, получено ${tasks.size}"
                )
            )
        }
        val requestedTools = parseTools(params["allowed_tools"])
        val requestedSkills = parseTools(params["allowed_skills"])
        val toolNames = if (requestedTools.isEmpty() && requestedSkills.isEmpty()) {
            DEFAULT_TOOLS
        } else {
            requestedTools.filter { it in toolRegistry.getToolNames() }.toSet()
        }
        val knownSkills = requestedSkills.filter { it in SUBAGENT_SAFE_SKILLS }
        val capabilities = buildList {
            toolNames.forEach { name ->
                toolRegistry.getTool(name)?.let { add(ToolCapability(it)) }
            }
            knownSkills.forEach { name ->
                skillRegistry.getSkill(name)
                    ?.takeIf { it.getToolSchema() != null }
                    ?.let { add(SkillCapability(it, actionPolicy)) }
            }
        }.distinctBy { it.name }
        if (capabilities.isEmpty()) {
            return PrepareResult(
                error = SkillResult.Error(
                    "Ни один из запрошенных инструментов/навыков не доступен",
                    details = "tools: ${requestedTools.joinToString()}; " +
                        "skills: ${requestedSkills.joinToString()}. " +
                        "Доступные навыки для суб-агентов: " +
                        SUBAGENT_SAFE_SKILLS.sorted().joinToString()
                )
            )
        }
        val allowedNames = capabilities.map { it.name }.toSet()
        val goal = params["goal"]?.toString()?.trim().orEmpty()
        val sharedContext = params["context"]?.toString()?.trim().orEmpty().take(4_000)
        val maxSteps = intParam(params, "max_steps")?.coerceIn(5, 30) ?: 12
        val timeoutMinutes = intParam(params, "timeout_minutes")?.coerceIn(1, 15) ?: 5
        val timeoutMs = timeoutMinutes * 60_000L
        val parallel = boolParam(params["parallel"], default = true)
        val context = buildString {
            if (goal.isNotBlank()) appendLine("Overall goal: $goal")
            if (sharedContext.isNotBlank()) {
                appendLine("Shared context:")
                appendLine(sharedContext)
            }
            appendLine(
                "You are one sub-agent. Work only on your subtask, use only the allowed " +
                    "tools, and return a compact factual result with source URLs when available."
            )
            appendLine(
                "If you create a file, report it on its own line as " +
                    "`ARTIFACT: <absolute path>`; do not list unrelated existing files."
            )
        }.trim()
        val name = params["name"]?.toString()?.trim()?.takeIf { it.isNotBlank() }
            ?: goal.take(60).ifBlank { "Суб-агенты" }
        return PrepareResult(
            prepared = Prepared(
                tasks = tasks,
                name = name,
                goal = goal,
                context = context,
                capabilities = capabilities,
                allowedNames = allowedNames,
                maxSteps = maxSteps,
                timeoutMs = timeoutMs,
                timeoutMinutes = timeoutMinutes,
                parallel = parallel,
                sharedContext = sharedContext,
                allowedTools = toolNames.toList(),
                allowedSkills = knownSkills.toList()
            )
        )
    }

    private fun formatSyncResult(
        prepared: Prepared,
        results: List<SubAgentResult>
    ): SkillResult {
        val succeeded = results.count { it.error == null }
        if (succeeded == 0) {
            return SkillResult.Error(
                "Все суб-агенты завершились ошибкой",
                details = results.joinToString("\n\n") { "### ${it.task}\n${it.error}" }
            )
        }
        val message = buildString {
            appendLine("🤖 Суб-агенты: $succeeded/${results.size} успешно")
            results.forEach { result ->
                appendLine()
                appendLine("### ${result.index + 1}. ${result.task.take(200)}")
                appendLine(
                    result.error?.let { "Ошибка: $it" }
                        ?: result.answer.take(6_000).ifBlank { "(пустой ответ)" }
                )
                result.artifacts.forEach { appendLine("📎 $it") }
            }
        }.trim()
        return SkillResult.Success(
            message,
            mapOf(
                "count" to results.size,
                "succeeded" to succeeded,
                "allowed_tools" to prepared.allowedNames.sorted(),
                "artifacts" to results.flatMap { it.artifacts },
                "results" to results.map {
                    mapOf(
                        "task" to it.task,
                        "answer" to it.answer.take(6_000),
                        "error" to (it.error ?: ""),
                        "artifacts" to it.artifacts
                    )
                }
            ),
            ResponseType.TEXT
        )
    }

    private fun jobId(params: Map<String, Any>): String? =
        (params["job_id"] ?: params["id"] ?: params["target"])
            ?.toString()?.trim()?.takeIf { it.isNotBlank() }

    private fun statusLabel(status: DelegateJobStatus): String = when (status) {
        DelegateJobStatus.RUNNING -> "выполняется"
        DelegateJobStatus.COMPLETED -> "готово"
        DelegateJobStatus.PARTIAL -> "частично"
        DelegateJobStatus.FAILED -> "ошибка"
        DelegateJobStatus.CANCELLED -> "отменено"
        DelegateJobStatus.INTERRUPTED -> "прервано перезапуском"
    }

    private fun taskStatusLabel(status: DelegateTaskStatus): String = when (status) {
        DelegateTaskStatus.PENDING -> "ожидает"
        DelegateTaskStatus.RUNNING -> "выполняется"
        DelegateTaskStatus.COMPLETED -> "готово"
        DelegateTaskStatus.ERROR -> "ошибка"
        DelegateTaskStatus.CANCELLED -> "отменено"
    }

    private fun taskSymbol(status: DelegateTaskStatus): String = when (status) {
        DelegateTaskStatus.PENDING -> "⚪"
        DelegateTaskStatus.RUNNING -> "⏳"
        DelegateTaskStatus.COMPLETED -> "✅"
        DelegateTaskStatus.ERROR -> "❌"
        DelegateTaskStatus.CANCELLED -> "⏹"
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseTasks(params: Map<String, Any>): List<String> {
        val raw = params["tasks"] ?: params["task"]
        val list = when (raw) {
            null -> emptyList()
            is List<*> -> raw.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotBlank) }
            else -> raw.toString().split('\n', ';')
                .map { it.trim() }
                .filter { it.isNotBlank() }
        }
        return list.distinct().take(4)
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseTools(raw: Any?): Set<String> = when (raw) {
        null -> emptySet()
        is List<*> -> raw.mapNotNull { it?.toString()?.trim()?.lowercase() }
            .filter { it.isNotBlank() }
            .toSet()
        else -> raw.toString()
            .removeSurrounding("[", "]")
            .replace("\"", "")
            .replace("'", "")
            .split(',', ';', ' ')
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .toSet()
    }

    private fun intParam(params: Map<String, Any>, key: String): Int? = when (val value = params[key]) {
        is Number -> value.toInt()
        is String -> value.toIntOrNull()
        else -> null
    }

    private fun boolParam(raw: Any?, default: Boolean): Boolean = when (raw) {
        null -> default
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        else -> when (raw.toString().trim().lowercase()) {
            "true", "1", "yes", "on" -> true
            "false", "0", "no", "off" -> false
            else -> default
        }
    }

    companion object {
        private val DEFAULT_TOOLS = setOf("web_search", "web_fetch")

        private val COMMANDS = setOf(
            "run", "start", "status", "list", "cancel", "stop", "result", "results",
            "delegate_start", "delegate_status", "delegate_list",
            "delegate_cancel", "delegate_result"
        )

        /**
         * Навыки, которые можно отдавать суб-агенту. Опасные команды внутри
         * них всё равно останавливаются SkillCapability по AgentActionPolicy.
         */
        private val SUBAGENT_SAFE_SKILLS = setOf(
            "web_fetch", "web_search", "weather", "location", "app_help",
            "rag", "office", "diagram", "email", "calendar", "contacts", "browser"
        )
    }
}
