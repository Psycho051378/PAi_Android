package com.pai.android.agent

import com.pai.android.PaiApplication
import com.pai.android.agent.runtime.AgentRunRequest
import com.pai.android.agent.runtime.AgentRunResult
import com.pai.android.agent.runtime.AgentTaskRunner
import com.pai.android.agent.runtime.PendingBackgroundApproval
import com.pai.android.agent.runtime.TaskApprovalPolicy
import com.pai.android.data.model.AuditDecision
import com.pai.android.data.repository.ActionAuditRepository
import com.pai.android.data.repository.MemoryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * Планировщик задач.
 *
 * Долгоживущий цикл запускается из SchedulerService (а не из Activity) и
 * проверяет задачи раз в 30 секунд. Состояние каждого запуска хранится в
 * самой задаче: lastRunAt, lastStatus, lastResult. Это переживает смерть
 * процесса и даёт корректный catch-up после сна.
 *
 * WorkManager — только резервный путь, если foreground-сервис не работает.
 */
@Singleton
class TaskScheduler @Inject constructor(
    private val decisionEngineProvider: Provider<DecisionEngine>,
    private val agentTaskRunner: dagger.Lazy<AgentTaskRunner>,
    private val persistentContext: PersistentContext,
    private val memoryRepository: MemoryRepository,
    private val contextEngine: ContextEngine? = null,
    private val resultStore: SchedulerResultStore,
    private val notifier: SchedulerNotifier,
    private val alarmScheduler: SchedulerAlarmScheduler,
    private val runHistory: SchedulerRunHistory,
    private val actionAudit: ActionAuditRepository
) {
    private val _tasks = MutableStateFlow(ScheduledTask.DEFAULT_TASKS)
    val tasks: StateFlow<List<ScheduledTask>> = _tasks.asStateFlow()

    private val tasksLock = Any()
    private val runningTaskIds = ConcurrentHashMap.newKeySet<String>()
    private val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val persistChannel = Channel<List<ScheduledTask>>(Channel.CONFLATED)
    private var schedulerJob: Job? = null
    private var lastProactiveCheck = 0L
    @Volatile
    private var isRunning = false

    init {
        persistenceScope.launch {
            for (snapshot in persistChannel) {
                try {
                    memoryRepository.savePermanentFactFull(
                        category = "scheduler",
                        key = "tasks",
                        value = SchedulerTaskCodec.encode(snapshot),
                        confidence = 0.5f,
                        scope = "user",
                        tags = null
                    )
                } catch (e: Exception) {
                    println("TaskScheduler: save error: ${e.message}")
                }
            }
        }
        loadPersistedTasks()
    }

    private fun loadPersistedTasks() {
        try {
            val fact = runBlocking(Dispatchers.IO) {
                memoryRepository.getFactByCategoryAndKey("scheduler", "tasks")
            }
            if (fact == null) {
                alarmScheduler.reschedule(_tasks.value)
                return
            }
            val loaded = SchedulerTaskCodec.decode(fact.value).toMutableList()
            // Добавляем новые системные задачи, но не трогаем пользовательские.
            val loadedIds = loaded.map { it.id }.toSet()
            val missingDefaults = ScheduledTask.DEFAULT_TASKS.filter { it.id !in loadedIds }
            loaded.addAll(missingDefaults)
            _tasks.value = loaded
            println("TaskScheduler: loaded ${loaded.size} tasks (${missingDefaults.size} new defaults)")
            alarmScheduler.reschedule(loaded)
            if (missingDefaults.isNotEmpty()) persistTasks()
        } catch (e: Exception) {
            println("TaskScheduler: load error: ${e.message}")
        }
    }

    private fun persistTasks() {
        val snapshot = _tasks.value
        alarmScheduler.reschedule(snapshot)
        persistChannel.trySend(snapshot)
    }

    /**
     * Запускает периодический цикл. Вызывается из SchedulerService.
     * Повторный вызов безопасен.
     */
    fun start(scope: CoroutineScope) {
        if (isRunning) return
        isRunning = true
        println("TaskScheduler: service loop started")
        schedulerJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    runDueTasks(System.currentTimeMillis(), maxTasks = 4)
                    checkProactive()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    println("TaskScheduler: loop error: ${e.message}")
                    delay(30_000L)
                }
                delay(30_000L)
            }
        }
    }

    /**
     * Один проход по созревшим задачам. Используется и циклом сервиса, и
     * WorkManager-фолбэком, поэтому не зависит от Activity.
     */
    suspend fun runDueTasks(now: Long = System.currentTimeMillis(), maxTasks: Int = 4): Int {
        // Одноразовая задача, созданная уже после своей даты, не должна
        // висеть включённой без следующего запуска.
        val expired = synchronized(tasksLock) {
            _tasks.value.filter {
                it.enabled &&
                    it.lastStatus != "AWAITING_APPROVAL" &&
                    ScheduleCalculator.isExpiredOneTime(it, now)
            }
        }
        expired.forEach { task ->
            updateTask(task.id) {
                it.copy(
                    enabled = false,
                    lastStatus = "FAILED",
                    lastResult = "Пропущено: дата запуска уже прошла"
                )
            }
        }

        val due = synchronized(tasksLock) {
            _tasks.value.filter { ScheduleCalculator.isDue(it, now) }
        }
        var executed = 0
        for (task in due) {
            if (executed >= maxTasks) break
            if (!runningTaskIds.add(task.id)) continue
            // Фиксируем запуск до выполнения: падение процесса не должно
            // привести к повторному запуску той же occurrence.
            val started = task.copy(
                lastRunAt = now,
                lastStatus = "RUNNING",
                lastResult = ""
            )
            updateTask(task.id) { started }
            try {
                executeTask(started, now, deliver = true)
            } finally {
                runningTaskIds.remove(task.id)
            }
            executed++
        }
        return executed
    }

    private suspend fun checkProactive() {
        val engine = contextEngine ?: return
        val now = System.currentTimeMillis()
        if (now - lastProactiveCheck < 300_000L) return
        lastProactiveCheck = now
        try {
            engine.refreshContext()
        } catch (e: Exception) {
            println("TaskScheduler: proactive error: ${e.message}")
        }
    }

    /**
     * Выполняет одну задачу. Возвращает ответ или null при ошибке.
     */
    private suspend fun executeTask(
        task: ScheduledTask,
        nowMs: Long,
        deliver: Boolean,
        approvalOverride: TaskApprovalPolicy? = null
    ): String? {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(nowMs))
        val now = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMs))
        val context = buildString {
            appendLine("Запланированная задача: ${task.name}")
            appendLine("Дата: $today Время: $now")
            appendLine("Выполняй только эту задачу. Не путай её с прошлыми запросами пользователя.")
            appendLine("Не создавай новую задачу в планировщике — это уже её выполнение.")
            val device = runCatching { contextEngine?.formatForPrompt() }.getOrNull().orEmpty()
            if (device.isNotBlank()) {
                appendLine()
                appendLine("КОНТЕКСТ УСТРОЙСТВА:")
                appendLine(device.trim())
            }
            val daily = runCatching { memoryRepository.getDailyMemory() }.getOrNull()
            if (!daily?.content.isNullOrBlank()) {
                appendLine()
                appendLine("ДНЕВНАЯ ПАМЯТЬ ЗА СЕГОДНЯ:")
                appendLine(daily.content.trim().take(4000))
            }
        }

        return try {
            // Почта, файлы, календарь, приложения и другие действия идут
            // через тот же supervised-рантайм, что и обычный чат. Резюме,
            // напоминания и Home-команды остаются на быстром пути.
            if (ScheduledTaskRouter.shouldUseAgentRuntime(task.prompt)) {
                val runner = runCatching { agentTaskRunner.get() }.getOrNull()
                if (runner != null) {
                    val result = runner.run(
                        AgentRunRequest(
                            query = task.prompt,
                            context = context,
                            chatId = "scheduler_${task.id}",
                            interactiveApproval = false,
                            scheduledTask = true,
                            scheduledTaskId = task.id,
                            scheduledTaskName = task.name,
                            approvalPolicy = approvalOverride
                                ?: TaskApprovalPolicy.fromStored(task.approvalMode)
                        )
                    )
                    return handleAgentResult(task, nowMs, result, deliver)
                }
            }

            val response = decisionEngineProvider.get().processScheduledTask(
                query = task.prompt,
                context = context
            )
            when (response) {
                is AgentResponse.Success -> {
                    val raw = response.answer
                    val answer = AssistantOutputSanitizer.sanitize(raw).trim()
                    if (answer.isBlank() && raw.isNotBlank()) {
                        val error = "Модель вернула технический ответ без текста. " +
                            "Повторите задачу или выберите другую модель."
                        val retry = finishTask(task, nowMs, "FAILED", error)
                        if (deliver && !retry) deliverResult(task, "❌ $error")
                        null
                    } else {
                        finishTask(task, nowMs, "SUCCESS", answer)
                        if (deliver) deliverResult(task, answer)
                        answer
                    }
                }
                is AgentResponse.Error -> {
                    val error = response.error.ifBlank { "неизвестная ошибка" }
                    val retry = finishTask(task, nowMs, "FAILED", error)
                    if (deliver && !retry) deliverResult(task, "❌ $error")
                    null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val error = e.message ?: e.javaClass.simpleName
            val retry = finishTask(task, nowMs, "FAILED", error)
            if (deliver && !retry) deliverResult(task, "❌ $error")
            null
        }
    }

    /** Общая обработка результата агентного запуска: успех, ошибка, ожидание. */
    private fun handleAgentResult(
        task: ScheduledTask,
        nowMs: Long,
        result: AgentRunResult,
        deliver: Boolean,
        allowRetry: Boolean = true
    ): String? {
        if (result.awaitingApproval) {
            markAwaitingApproval(task, nowMs)
            return null
        }
        if (result.success) {
            val answer = AssistantOutputSanitizer.sanitize(result.answer).trim()
            if (answer.isNotBlank()) {
                finishTask(task, nowMs, "SUCCESS", answer)
                if (deliver) deliverResult(task, answer)
                return answer
            }
        }
        val error = result.error ?: "Агент не вернул текстовый результат"
        val retry = finishTask(task, nowMs, "FAILED", error, allowRetry)
        if (deliver && !retry) deliverResult(task, "❌ $error")
        return null
    }

    /** @return true, если запланирован retry и результат пока не доставляем. */
    private fun finishTask(
        task: ScheduledTask,
        nowMs: Long,
        status: String,
        result: String,
        allowRetry: Boolean = true
    ): Boolean {
        val current = synchronized(tasksLock) {
            _tasks.value.firstOrNull { it.id == task.id }
        } ?: return false
        val oneTime = ScheduleCalculator.isExpiredOneTime(
            current.copy(lastRunAt = nowMs, enabled = true, nextRetryAt = 0),
            nowMs
        )
        val attemptNumber = current.attempts + 1
        val retryScheduled = allowRetry &&
            status == "FAILED" &&
            attemptNumber < current.maxAttempts
        val retryAt = if (retryScheduled) nowMs + retryDelayMs(attemptNumber) else 0L
        val effectiveStatus = if (retryScheduled) "RETRY" else status
        runHistory.record(
            taskId = current.id,
            taskName = current.name,
            status = effectiveStatus,
            result = result,
            startedAt = current.lastRunAt.takeIf { it > 0 } ?: nowMs,
            finishedAt = nowMs
        )
        val askedToDelete = current.prompt.contains("одноразов", ignoreCase = true) ||
            current.name.contains("одноразов", ignoreCase = true) ||
            current.prompt.contains("one-time", ignoreCase = true) ||
            current.prompt.contains("after execution delete", ignoreCase = true)
        if (!retryScheduled && status == "SUCCESS" && (oneTime || askedToDelete)) {
            // Одноразовые задачи и старые «watch»-задачи с пометкой
            // «удали после выполнения» не должны висеть в списке вечно.
            removeTask(current.id)
            return false
        }
        updateTask(current.id) {
            it.copy(
                lastRunAt = nowMs,
                lastStatus = effectiveStatus,
                lastResult = if (retryScheduled) {
                    "$result\nПовтор через ${retryDelayMs(attemptNumber) / 60_000} мин " +
                        "(попытка $attemptNumber из ${current.maxAttempts})"
                } else {
                    result.take(8000)
                },
                attempts = if (status == "SUCCESS") 0 else attemptNumber,
                nextRetryAt = retryAt,
                enabled = when {
                    retryScheduled -> true
                    oneTime -> false
                    else -> it.enabled
                }
            )
        }
        return retryScheduled
    }

    private fun retryDelayMs(attempt: Int): Long = when (attempt) {
        1 -> 5 * 60_000L
        2 -> 15 * 60_000L
        else -> 30 * 60_000L
    }

    private fun deliverResult(task: ScheduledTask, text: String) {
        val clean = AssistantOutputSanitizer.sanitize(text).trim()
        if (clean.isBlank()) return
        val silent = clean.equals("ok", ignoreCase = true) || clean.length < 5
        if (silent) return
        val prefix = if (clean.startsWith("❌")) "" else "✅ "
        val message = "$prefix${task.name}: ${clean.take(8000)}"
        resultStore.enqueue(task.id, task.name, message)
        // В foreground результат заберёт открытый чат из очереди; в фоне
        // дополнительно показываем системное уведомление.
        if (!PaiApplication.isForeground) {
            notifier.post(task.id, task.name, message)
        }
    }

    /**
     * Немедленный запуск из UI/инструмента. Результат возвращается вызывающему,
     * в чат повторно не дублируется.
     */
    suspend fun runNow(
        taskId: String,
        approvalOverride: TaskApprovalPolicy? = null,
        deliver: Boolean = false
    ): String? {
        val task = synchronized(tasksLock) { _tasks.value.firstOrNull { it.id == taskId } } ?: return null
        if (!runningTaskIds.add(task.id)) return "Задача уже выполняется"
        val now = System.currentTimeMillis()
        val started = task.copy(lastRunAt = now, lastStatus = "RUNNING", lastResult = "")
        updateTask(task.id) { started }
        return try {
            executeTask(
                started,
                now,
                deliver = deliver,
                approvalOverride = approvalOverride
            )
        } finally {
            runningTaskIds.remove(task.id)
        }
    }

    /**
     * Немедленный запуск произвольного промпта (событийная автоматизация).
     * Задача не сохраняется в списке планировщика и не участвует в расписании.
     */
    suspend fun runPromptNow(
        name: String,
        prompt: String,
        approvalMode: String = "BALANCED"
    ): String? {
        if (prompt.isBlank()) return null
        val task = ScheduledTask(
            id = "automation_${java.util.UUID.randomUUID()}",
            name = name.ifBlank { "Automation" },
            prompt = prompt,
            approvalMode = approvalMode
        )
        return executeTask(task, System.currentTimeMillis(), deliver = true)
    }

    private fun markAwaitingApproval(task: ScheduledTask, nowMs: Long) {
        updateTask(task.id) {
            it.copy(
                lastRunAt = nowMs,
                lastStatus = "AWAITING_APPROVAL",
                lastResult = "Ожидает подтверждения действия",
                nextRetryAt = 0L
            )
        }
    }

    /**
     * Пользователь разрешил действие в уведомлении. Продолжаем сохранённый
     * план с ожидавшего шага, не перезапуская задачу: предыдущие шаги уже
     * выполнены, а разрешение выдано конкретному действию, а не всей задаче.
     */
    suspend fun approveAndRun(pending: PendingBackgroundApproval): String? {
        val task = synchronized(tasksLock) {
            _tasks.value.firstOrNull { it.id == pending.scheduledTaskId }
        }
        if (task == null) {
            runCatching {
                agentTaskRunner.get().cancelTask(
                    pending.agentTaskId,
                    "Задача планировщика удалена до подтверждения"
                )
            }
            return null
        }
        if (!runningTaskIds.add(task.id)) return "Задача уже выполняется"
        val now = System.currentTimeMillis()
        val started = task.copy(
            lastRunAt = now,
            lastStatus = "RUNNING",
            lastResult = "",
            nextRetryAt = 0L
        )
        updateTask(task.id) { started }
        return try {
            val result = agentTaskRunner.get().resumeTask(
                taskId = pending.agentTaskId,
                approvedStepId = pending.requestId,
                scheduledTaskId = pending.scheduledTaskId,
                scheduledTaskName = pending.taskName,
                approvalPolicy = TaskApprovalPolicy.fromStored(task.approvalMode)
            )
            handleAgentResult(started, now, result, deliver = true, allowRetry = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val error = e.message ?: e.javaClass.simpleName
            // Часть шагов уже выполнена, поэтому автоматический перезапуск
            // задачи с нуля недопустим: он повторил бы их побочные эффекты.
            finishTask(started, System.currentTimeMillis(), "FAILED", error, allowRetry = false)
            deliverResult(started, "❌ $error")
            null
        } finally {
            runningTaskIds.remove(task.id)
        }
    }

    suspend fun rejectApproval(pending: PendingBackgroundApproval): String? {
        auditPending(pending, AuditDecision.USER_REJECTED, "Отклонено из уведомления")
        runCatching {
            agentTaskRunner.get().cancelTask(pending.agentTaskId, "Отклонено пользователем")
        }
        val task = synchronized(tasksLock) {
            _tasks.value.firstOrNull { it.id == pending.scheduledTaskId }
        } ?: return null
        val error = "Действие отклонено пользователем"
        finishTask(task, System.currentTimeMillis(), "REJECTED", error)
        deliverResult(task, "❌ $error")
        return null
    }

    suspend fun expireApproval(pending: PendingBackgroundApproval): String? {
        auditPending(pending, AuditDecision.EXPIRED, "Подтверждение не получено")
        runCatching {
            agentTaskRunner.get().cancelTask(pending.agentTaskId, "Подтверждение истекло")
        }
        val task = synchronized(tasksLock) {
            _tasks.value.firstOrNull { it.id == pending.scheduledTaskId }
        } ?: return null
        val error = "Подтверждение не получено, задача отменена"
        finishTask(task, System.currentTimeMillis(), "EXPIRED", error)
        deliverResult(task, "❌ $error")
        return null
    }

    private suspend fun auditPending(
        pending: PendingBackgroundApproval,
        outcome: AuditDecision,
        reason: String
    ) {
        actionAudit.record(
            taskId = pending.agentTaskId,
            taskName = pending.taskName,
            stepId = pending.requestId,
            stepTitle = pending.title,
            skill = pending.skill.orEmpty(),
            effect = pending.effect,
            risk = pending.risk,
            group = pending.group.orEmpty(),
            decision = outcome,
            reason = reason
        )
    }

    fun addTask(task: ScheduledTask) {
        val now = System.currentTimeMillis()
        val normalized = task.copy(
            createdAt = task.createdAt.takeIf { it > 0 } ?: now,
            lastRunAt = task.lastRunAt.coerceAtLeast(0),
            name = task.name.trim().ifBlank { "Задача" },
            prompt = task.prompt.trim().ifBlank { task.name.ifBlank { "Задача" } }
        )
        synchronized(tasksLock) {
            val current = _tasks.value.toMutableList()
            val idx = current.indexOfFirst { it.id == task.id }
            if (idx >= 0) {
                current[idx] = normalized
            } else {
                current.add(normalized)
            }
            _tasks.value = current
        }
        persistTasks()
    }

    fun removeTask(taskId: String) {
        synchronized(tasksLock) {
            _tasks.value = _tasks.value.filter { it.id != taskId }
        }
        persistTasks()
    }

    fun setEnabled(taskId: String, enabled: Boolean) {
        updateTask(taskId) {
            it.copy(enabled = enabled, lastStatus = if (enabled) "IDLE" else it.lastStatus)
        }
    }

    /** Отметка для WorkManager, чтобы одно напоминание не повторялось. */
    fun markNotified(taskId: String, at: Long = System.currentTimeMillis()) {
        updateTask(taskId) { it.copy(lastNotifiedAt = at) }
    }

    private fun updateTask(taskId: String, transform: (ScheduledTask) -> ScheduledTask) {
        synchronized(tasksLock) {
            _tasks.value = _tasks.value.map { if (it.id == taskId) transform(it) else it }
        }
        persistTasks()
    }

    fun stop() {
        schedulerJob?.cancel()
        schedulerJob = null
        isRunning = false
        println("TaskScheduler: stopped")
    }

    fun isActive(): Boolean = isRunning
}
