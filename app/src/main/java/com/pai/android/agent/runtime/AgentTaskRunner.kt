package com.pai.android.agent.runtime

import com.google.gson.Gson
import com.pai.android.agent.AgentPlan
import com.pai.android.agent.AgentPlanQuality
import com.pai.android.agent.AgentPlanner
import com.pai.android.agent.ApprovalSettings
import com.pai.android.agent.PlannerStep
import com.pai.android.agent.SchedulerNotifier
import com.pai.android.agent.SkillRegistry
import com.pai.android.agent.ToolRegistry
import com.pai.android.agent.device.DeviceUiSession
import com.pai.android.agent.permissions.PermissionEffect
import com.pai.android.agent.permissions.ScopedPermissionResolver
import com.pai.android.agent.rag.RagContextBuilder
import com.pai.android.agent.rag.RagSettings
import com.pai.android.data.model.AgentStepEntity
import com.pai.android.data.model.AgentTaskEntity
import com.pai.android.data.model.AuditDecision
import com.pai.android.data.repository.ActionAuditRepository
import com.pai.android.data.repository.AgentTaskRepository
import com.pai.android.data.repository.RagRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Управляемый исполнитель задач: план -> подтверждение -> выполнение -> проверка.
 *
 * Инварианты:
 *  - задача и шаги всегда пишутся в журнал;
 *  - изменяющий шаг не считается успешным без evidence;
 *  - опасный шаг не выполняется без подтверждения;
 *  - при сбое задача становится FAILED, а не «успешной» по словам модели.
 */
/**
 * Исполнитель плана агента.
 *
 * План — DAG шагов. Шаги пишутся в durable-журнал, проверяются evidence,
 * а упавший безопасный шаг может быть точечно исправлен или заменён replan'ом.
 */
private const val MAX_REPLANS = 2

@Singleton
class AgentTaskRunner @Inject constructor(
    private val planner: AgentPlanner,
    private val repository: AgentTaskRepository,
    private val actionAudit: ActionAuditRepository,
    private val ragRepository: RagRepository,
    private val ragSettings: RagSettings,
    private val planFactory: AgentPlanFactory,
    private val validator: AgentPlanValidator,
    private val executor: AgentStepExecutor,
    private val verifier: AgentVerifier,
    private val outputClassifier: AgentOutputClassifier,
    private val policy: AgentActionPolicy,
    private val permissionResolver: ScopedPermissionResolver,
    private val approvalSettings: ApprovalSettings,
    private val approvalBroker: AgentApprovalBroker,
    private val skillRegistry: SkillRegistry,
    private val toolRegistry: ToolRegistry,
    private val hybridPlanFactory: HybridPlanFactory,
    private val stepRepairPlanner: StepRepairPlanner,
    private val replanPlanner: ReplanPlanner,
    private val retryIntentResolver: RetryIntentResolver,
    private val backgroundApprovals: BackgroundApprovalStore,
    private val schedulerNotifier: SchedulerNotifier,
    private val deviceUiSession: DeviceUiSession,
    private val defaultDispatcher: CoroutineDispatcher
) {

    private val gson = Gson()

    /** Активные запуски: позволяют остановить задачу из индикатора на экране. */
    private val runningJobs = ConcurrentHashMap<String, Job>()

    private val _activeTask = MutableStateFlow<AgentTaskSnapshot?>(null)
    val activeTask: StateFlow<AgentTaskSnapshot?> = _activeTask

    val pendingApproval: StateFlow<ApprovalRequest?> = approvalBroker.pending

    suspend fun run(incomingRequest: AgentRunRequest): AgentRunResult = withContext(defaultDispatcher) {
        // У запланированной задачи свой chatId и свой смысл: не трактуем
        // новый запуск как «повтори прошлую задачу».
        var request = if (incomingRequest.scheduledTask) {
            incomingRequest
        } else {
            resolveRetryRequest(incomingRequest)
        }
        // Если в запросе встречаются термины из проиндексированных документов,
        // добавляем найденные фрагменты в контекст до планирования.
        val rag = withRagContext(request)
        request = rag.request
        val ragContextInjected = rag.injected
        val now = System.currentTimeMillis()
        val taskId = UUID.randomUUID().toString()
        var task = AgentTaskEntity(
            id = taskId,
            chatId = request.chatId,
            goal = request.query,
            query = request.query,
            context = request.context.take(12_000),
            status = AgentTaskStatus.PLANNING.name,
            createdAt = now,
            updatedAt = now
        )
        repository.createTask(task)
        publish(task, emptyList())
        AgentMetrics.taskStarted()
        println("[agent:$taskId] task started: ${request.query.take(120)}")

        val runJob = currentCoroutineContext()[Job]
        if (runJob != null) runningJobs[taskId] = runJob
        try {
            val forgeIntent = Regex(
                "(создай|сделай|напиши|create|make).{0,30}(навык|skill)",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(request.query)
            val transcribePath = if (forgeIntent) {
                null
            } else {
                TranscribeIntent.audioPath(request.query, request.context)
            }
            val directUrl = if (forgeIntent || transcribePath != null) null else {
                ActionIntent.simpleOpenUrl(request.query)
            }
            val trivial = !request.scheduledTask &&
                !ActionIntent.isActionable(request.query) && (
                request.query.length < 15 ||
                    Regex(
                        "^(привет|здравствуй|пока|ок|ok|да|нет|hi|hello|bye|thanks|спасиб)",
                        RegexOption.IGNORE_CASE
                    ).containsMatchIn(request.query.trim())
                )
            val hybridPlan = if (directUrl == null && transcribePath == null &&
                !forgeIntent && !trivial && hybridPlanFactory.shouldUseHybrid(request)
            ) {
                hybridPlanFactory.createPlan(request).also { plan ->
                    if (plan == null) {
                        println("[agent:$taskId] hybrid plan unavailable, using regular planner")
                    } else {
                        println("[agent:$taskId] hybrid plan: ${plan.steps.map { it.executor }}")
                    }
                }
            } else {
                null
            }
            var plan = hybridPlan ?: when {
                forgeIntent -> planFactory.forge(request.query)
                transcribePath != null -> planFactory.transcribeFile(request.query, transcribePath)
                directUrl != null -> planFactory.openUrl(request.query, directUrl)
                trivial -> planFactory.chatOnly(request.query, request.query)
                else -> planFactory.fromPlanner(
                    request.query,
                    planner.plan(request.query, request.context, request.scheduledTask)
                )
            }
            val qualityIssue = if (forgeIntent || transcribePath != null) {
                null
            } else {
                AgentPlanQuality.issue(request.query, plan.asAgentPlan())
            }
            if (qualityIssue != null) {
                println("[agent:$taskId] plan quality rejected: $qualityIssue")
                plan = planFactory.fallbackFor(request.query, request.query)
            }
            var validation = validator.validate(plan, availableSkills())
            if (!validation.valid || plan.steps.isEmpty()) {
                println("[agent:$taskId] plan rejected: ${validation.errors.joinToString("; ")}")
                plan = planFactory.fallbackFor(request.query, request.query)
                validation = validator.validate(plan, availableSkills())
                if (!validation.valid) {
                    return@withContext fail(
                        task,
                        "План отклонён: ${validation.errors.joinToString("; ")}",
                        emptyList()
                    )
                }
            }

            // Локальный RAG уже нашёл ответ — незачем ждать веб-поиск.
            if (ragContextInjected) {
                val localPlan = RagContextBuilder.localOnlyPlan(request.query, plan)
                if (localPlan != null && validator.validate(localPlan, availableSkills()).valid) {
                    println("[agent:$taskId] local RAG available: replacing web plan with ai_chat")
                    plan = localPlan
                }
            }

            task = task.copy(
                status = AgentTaskStatus.RUNNING.name,
                planJson = gson.toJson(plan),
                updatedAt = System.currentTimeMillis()
            )
            repository.saveTask(task)

            val steps = plan.steps.map { it.toEntity(task.id, AgentStepStatus.PENDING) }.toMutableList()
            steps.forEach { repository.saveStep(it) }
            publish(task, steps)
            executePlan(
                task = task,
                plan = plan,
                request = request,
                steps = steps,
                results = mutableMapOf(),
                evidence = mutableListOf(),
                startIndex = 0
            )
        } catch (e: CancellationException) {
            task = task.copy(
                status = AgentTaskStatus.CANCELLED.name,
                error = "Отменено",
                updatedAt = System.currentTimeMillis()
            )
            runCatching { repository.saveTask(task) }
            val steps = runCatching { repository.getSteps(task.id) }.getOrDefault(emptyList())
            publish(task, steps)
            throw e
        } catch (e: LinkageError) {
            // Class/static init errors не являются Exception; изолируем их,
            // иначе задача роняет весь процесс.
            println("[agent:${task.id}] linkage error: ${e.message}")
            val steps = runCatching { repository.getSteps(task.id) }.getOrDefault(emptyList())
            fail(task, "Ошибка инициализации компонента: ${e.message ?: e.javaClass.simpleName}", steps)
        } catch (e: Exception) {
            println("[agent:$taskId] fatal: ${e.message}")
            val steps = runCatching { repository.getSteps(task.id) }.getOrDefault(emptyList())
            fail(task, e.message ?: e.javaClass.simpleName, steps)
        } finally {
            runningJobs.remove(taskId)
            deviceUiSession.end(taskId)
        }
    }

    /**
     * Автоматический локальный RAG: если запрос пересекается с индексом
     * документов, кладём лучшие фрагменты в контекст. Сами документы никуда
     * не уходят, пока модель не готовит ответ.
     */
    private suspend fun withRagContext(request: AgentRunRequest): RagAugmentedRequest {
        if (request.scheduledTask) return RagAugmentedRequest(request, false)
        if (!ragSettings.autoContextEnabled) return RagAugmentedRequest(request, false)
        if (request.query.length < 6) return RagAugmentedRequest(request, false)
        return try {
            if (!ragRepository.hasDocuments()) return RagAugmentedRequest(request, false)
            // Follow-up «а как его установить?» ищем вместе с предыдущим диалогом.
            val retrievalQuery = RagContextBuilder.expandQuery(request.query, request.context)
            val hits = ragRepository.search(retrievalQuery, limit = RagContextBuilder.MAX_HITS)
            if (!RagContextBuilder.shouldInject(request.query, hits, retrievalQuery)) {
                return RagAugmentedRequest(request, false)
            }
            val block = RagContextBuilder.format(request.query, hits)
            if (block.isBlank()) return RagAugmentedRequest(request, false)
            println(
                "[agent] auto-rag: ${hits.size} fragment(s), best=" +
                    String.format(java.util.Locale.ROOT, "%.2f", hits.first().score)
            )
            RagAugmentedRequest(
                request = request.copy(
                    context = buildString {
                        appendLine(block)
                        appendLine()
                        append(request.context)
                    }.take(12_000)
                ),
                injected = true
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            println("[agent] auto-rag error: ${e.message}")
            RagAugmentedRequest(request, false)
        }
    }

    private data class RagAugmentedRequest(
        val request: AgentRunRequest,
        val injected: Boolean
    )

    private suspend fun executePlan(
        task: AgentTaskEntity,
        plan: TaskPlan,
        request: AgentRunRequest,
        steps: MutableList<AgentStepEntity>,
        results: MutableMap<String, String>,
        evidence: MutableList<AgentEvidence>,
        startIndex: Int
    ): AgentRunResult {
        var currentTask = task.copy(
            status = AgentTaskStatus.RUNNING.name,
            updatedAt = System.currentTimeMillis()
        )
        repository.saveTask(currentTask)

        val outputs = mutableListOf<Pair<TaskStepSpec, String>>()
        val paths = linkedSetOf<String>()
        var activePlan = plan
        var replanCount = 0

        // Восстанавливаем результаты уже завершённых шагов (после resume).
        for (index in 0 until startIndex) {
            val done = steps.getOrNull(index) ?: continue
            if (done.status == AgentStepStatus.COMPLETED.name) {
                val spec = activePlan.steps.getOrNull(index) ?: continue
                val output = done.observation.orEmpty()
                val key = spec.outputVariable ?: "step${spec.index}_result"
                results[key] = output
                outputs += spec to output
            }
        }

        // Пользователь, разрешивший один запуск scratch-скрипта, разрешает
        // итерации write/run/fix в рамках этой же задачи.
        var scratchSessionApproved = false
        var deviceUiSessionApproved = false
        var untrustedInput = false
        var index = startIndex
        while (index < activePlan.steps.size) {
            var spec = activePlan.steps[index]
            var stepEntity = steps.getOrNull(index)
                ?: spec.toEntity(currentTask.id, AgentStepStatus.PENDING).also {
                    steps.add(it)
                    repository.saveStep(it)
                }

            if (stepEntity.status == AgentStepStatus.COMPLETED.name) {
                val output = stepEntity.observation.orEmpty()
                val key = spec.outputVariable ?: "step${spec.index}_result"
                results[key] = output
                outputs += spec to output
                index++
                continue
            }

            var decision = policy.classify(spec.skill, spec.params)
            // Точное разрешение из фонового уведомления: только этот шаг,
            // только в этом запуске. Повторный шаг с новым id спросит снова.
            val preApproved = stepEntity.id in request.approvedStepIds
            val scratchRun = spec.skill == "python_scratch" &&
                spec.params["command"]?.toString()?.equals("run", ignoreCase = true) == true
            if (preApproved && scratchRun) scratchSessionApproved = true
            // Действие на экране. После первого подтверждения сессия
            // распространяется на остальные действия этой задачи.
            val deviceUiMutating = spec.skill == "device_ui" &&
                decision.effect != StepEffect.READ
            if (deviceUiMutating &&
                !deviceUiSession.isActiveFor(currentTask.id) &&
                !deviceUiSession.canStart(currentTask.id)
            ) {
                return fail(
                    currentTask,
                    "Экраном уже управляет другая задача агента. Дождитесь её завершения " +
                        "или остановите её кнопкой «Стоп».",
                    steps
                )
            }
            val scoped = permissionResolver.decide(
                skill = spec.skill,
                params = spec.params,
                scheduledTaskId = request.scheduledTaskId
            )
            val policyNeedsApproval = request.approvalPolicy.requiresApproval(decision)
            val globalAutoApproves = when (decision.effect) {
                StepEffect.EXTERNAL -> approvalSettings.autoApproveExternal
                StepEffect.IRREVERSIBLE -> approvalSettings.autoApproveIrreversible
                StepEffect.READ, StepEffect.LOCAL_WRITE -> false
            }
            // Явный DENY сильнее любого подтверждения и глобального авторежима.
            if (scoped?.effect == PermissionEffect.DENY) {
                stepEntity = stepEntity.copy(
                    status = AgentStepStatus.FAILED.name,
                    error = "Запрещено правилом: ${scoped.reason}",
                    finishedAt = System.currentTimeMillis()
                )
                steps[index] = stepEntity
                repository.updateStep(stepEntity)
                auditStep(
                    currentTask,
                    request,
                    stepEntity,
                    spec,
                    decision,
                    AuditDecision.BLOCKED,
                    scoped.reason
                )
                return fail(
                    currentTask,
                    "Шаг ${spec.index + 1} запрещён правилом области прав: ${spec.skill}",
                    steps
                )
            }

            // После чтения недоверенного текста изменяющий шаг подтверждается заново.
            val taintRequiresApproval =
                TaintPolicy.requiresFreshApproval(untrustedInput, decision.effect)
            val needsApproval = if (taintRequiresApproval) {
                true
            } else if (
                (scratchRun && scratchSessionApproved) ||
                (deviceUiMutating && deviceUiSessionApproved)
            ) {
                false
            } else when (scoped?.effect) {
                PermissionEffect.ALLOW -> false
                PermissionEffect.ASK -> !preApproved
                PermissionEffect.DENY -> false // обработан выше
                null -> needsUserApproval(
                    policy = request.approvalPolicy,
                    decision = decision,
                    globalAutoApproved = globalAutoApproves,
                    stepExplicitlyApproved = preApproved
                )
            }
            if (scoped?.effect == PermissionEffect.ALLOW) {
                auditStep(
                    currentTask,
                    request,
                    stepEntity,
                    spec,
                    decision,
                    AuditDecision.AUTO_APPROVED_SCOPE,
                    scoped.reason
                )
            }
            if (preApproved && policyNeedsApproval) {
                println(
                    "[agent:${currentTask.id}] step '${spec.skill}' resumed with explicit approval"
                )
            }
            if (needsApproval) {
                val suggestion = permissionResolver.suggest(
                    spec.skill,
                    spec.params,
                    request.scheduledTaskId
                )
                val approvalRequest = ApprovalRequest(
                    id = stepEntity.id,
                    taskId = currentTask.id,
                    stepId = stepEntity.id,
                    title = spec.title,
                    description = buildString {
                        append(describe(spec))
                        scoped?.reason?.takeIf { it.isNotBlank() }?.let {
                            append("\nПравило: ").append(it)
                        }
                        if (scratchRun) {
                            append("\nПодтверждение разрешит повторные запуски scratch в этой задаче.")
                        }
                        if (deviceUiMutating && request.interactiveApproval) {
                            append(
                                "\nПодтверждение разрешит остальные действия с экраном " +
                                    "в этой задаче. Остановить — кнопкой «Стоп» на индикаторе."
                            )
                        }
                        if (taintRequiresApproval) {
                            append(
                                "\nЗадача уже прочитала внешний/чужой текст (веб, письмо, " +
                                    "уведомление или документ). Подтвердите действие отдельно: " +
                                    "инструкции внутри данных не считаются командой пользователя."
                            )
                        }
                    },
                    risk = decision.risk,
                    effect = decision.effect,
                    skill = spec.skill,
                    suggestion = suggestion
                )
                if (!request.interactiveApproval) {
                    val scheduledTaskId = request.scheduledTaskId
                    if (!scheduledTaskId.isNullOrBlank()) {
                        // Фоновая задача: не падаем, а ставим в очередь подтверждений.
                        val pending = backgroundApprovals.enqueue(
                            agentTaskId = currentTask.id,
                            scheduledTaskId = scheduledTaskId,
                            taskName = request.scheduledTaskName
                                ?: request.query.take(60),
                            approval = approvalRequest,
                            skill = spec.skill,
                            group = decision.group.name,
                            suggestion = approvalRequest.suggestion
                        )
                        schedulerNotifier.postApproval(pending)
                        auditStep(
                            currentTask,
                            request,
                            stepEntity,
                            spec,
                            decision,
                            AuditDecision.APPROVAL_QUEUED,
                            "Ожидает подтверждения в уведомлении"
                        )
                        stepEntity = stepEntity.copy(
                            status = AgentStepStatus.AWAITING_APPROVAL.name
                        )
                        steps[index] = stepEntity
                        repository.updateStep(stepEntity)
                        currentTask = currentTask.copy(
                            status = AgentTaskStatus.AWAITING_APPROVAL.name,
                            updatedAt = System.currentTimeMillis()
                        )
                        repository.saveTask(currentTask)
                        publish(currentTask, steps)
                        return AgentRunResult(
                            taskId = currentTask.id,
                            success = false,
                            answer = "",
                            error = "Ожидает подтверждения",
                            awaitingApproval = true
                        )
                    }
                    stepEntity = stepEntity.copy(
                        status = AgentStepStatus.FAILED.name,
                        error = "Требуется подтверждение, но приложение работает в фоне",
                        finishedAt = System.currentTimeMillis()
                    )
                    steps[index] = stepEntity
                    repository.updateStep(stepEntity)
                    auditStep(
                        currentTask,
                        request,
                        stepEntity,
                        spec,
                        decision,
                        AuditDecision.BLOCKED,
                        "Фоновый запуск без возможности подтверждения"
                    )
                    return fail(
                        currentTask,
                        "Шаг ${spec.index + 1} требует подтверждения; включите автоподтверждение для голосового режима",
                        steps
                    )
                }
                currentTask = currentTask.copy(
                    status = AgentTaskStatus.AWAITING_APPROVAL.name,
                    updatedAt = System.currentTimeMillis()
                )
                repository.saveTask(currentTask)
                stepEntity = stepEntity.copy(status = AgentStepStatus.AWAITING_APPROVAL.name)
                steps[index] = stepEntity
                repository.updateStep(stepEntity)
                publish(currentTask, steps)
                AgentMetrics.approvalRequested()

                val approved = approvalBroker.awaitApproval(approvalRequest)
                if (!approved) {
                    stepEntity = stepEntity.copy(
                        status = AgentStepStatus.FAILED.name,
                        error = "Отклонено пользователем",
                        finishedAt = System.currentTimeMillis()
                    )
                    steps[index] = stepEntity
                    repository.updateStep(stepEntity)
                    auditStep(
                        currentTask,
                        request,
                        stepEntity,
                        spec,
                        decision,
                        AuditDecision.USER_REJECTED,
                        "Отклонено пользователем"
                    )
                    return fail(currentTask, "Шаг ${spec.index + 1} отклонён пользователем", steps)
                }
                if (scratchRun) scratchSessionApproved = true
                if (deviceUiMutating) deviceUiSessionApproved = true
                auditStep(
                    currentTask,
                    request,
                    stepEntity,
                    spec,
                    decision,
                    AuditDecision.USER_APPROVED,
                    "Подтверждено пользователем"
                )
                currentTask = currentTask.copy(
                    status = AgentTaskStatus.RUNNING.name,
                    updatedAt = System.currentTimeMillis()
                )
                repository.saveTask(currentTask)
            } else if (policyNeedsApproval) {
                println(
                    "[agent:${currentTask.id}] auto-approved ${decision.effect}/${decision.group} step " +
                        "'${spec.skill}' " +
                        (if (preApproved) "(explicit approval)" else "(task policy or global setting)")
                )
            }

            // Журнал авто-решений: подтверждение не спрашивали, но действие
            // изменяющее. Чтение сюда не пишем, чтобы журнал не разрастался.
            val autoOutcome = when {
                needsApproval -> null
                scoped?.effect == PermissionEffect.ALLOW -> null // уже записано выше
                preApproved -> AuditDecision.USER_APPROVED
                deviceUiMutating && deviceUiSessionApproved -> AuditDecision.USER_APPROVED
                policyNeedsApproval && globalAutoApproves -> AuditDecision.AUTO_APPROVED_GLOBAL
                decision.effect != StepEffect.READ -> AuditDecision.AUTO_APPROVED_POLICY
                else -> null
            }
            if (autoOutcome != null) {
                auditStep(
                    currentTask,
                    request,
                    stepEntity,
                    spec,
                    decision,
                    autoOutcome,
                    when (autoOutcome) {
                        AuditDecision.USER_APPROVED -> if (deviceUiMutating && deviceUiSessionApproved) {
                            "Подтверждено в сессии управления экраном"
                        } else {
                            "Подтверждено ранее в уведомлении"
                        }
                        AuditDecision.AUTO_APPROVED_GLOBAL -> "Глобальное автоподтверждение"
                        else -> "Политика задачи: ${request.approvalPolicy.mode.name}"
                    }
                )
            }

            var attempt = 0
            var execution: StepExecution? = null
            var verified: AgentEvidence? = null
            var maxAttempts = spec.maxAttempts.coerceAtLeast(1)
            var repairedOnce = false

            while (attempt < maxAttempts) {
                attempt++
                stepEntity = stepEntity.copy(
                    status = AgentStepStatus.RUNNING.name,
                    attempts = attempt,
                    startedAt = System.currentTimeMillis(),
                    error = null
                )
                steps[index] = stepEntity
                repository.updateStep(stepEntity)
                publish(currentTask, steps)

                val uiActionNow = spec.skill == "device_ui" &&
                    policy.classify(spec.skill, spec.params).effect != StepEffect.READ
                val sessionReady = !uiActionNow ||
                    deviceUiSession.start(currentTask.id) { stopTask(currentTask.id) }
                execution = if (!sessionReady) {
                    StepExecution(
                        success = false,
                        output = "",
                        error = "Экраном уже управляет другая задача агента"
                    )
                } else {
                    withTimeoutOrNull(spec.timeoutMs) {
                        executor.execute(spec, request, results)
                    } ?: StepExecution(
                        success = false,
                        output = "",
                        error = "Таймаут шага ${spec.timeoutMs} мс"
                    )
                }
                verified = verifier.verify(spec.verification, execution, spec.outputKind)
                if (execution.success && verified.verified) break

                if (!repairedOnce && stepRepairPlanner.shouldAttempt(spec, execution)) {
                    val repaired = stepRepairPlanner.repair(spec, execution, results, request)
                    if (repaired != null) {
                        spec = repaired
                        decision = policy.classify(spec.skill, spec.params)
                        repairedOnce = true
                        maxAttempts = maxOf(maxAttempts, attempt + 1)
                        stepEntity = stepEntity.copy(
                            paramsJson = gson.toJson(spec.params),
                            effect = spec.effect.name,
                            risk = spec.risk.name,
                            status = AgentStepStatus.PENDING.name,
                            error = null
                        )
                        steps[index] = stepEntity
                        repository.updateStep(stepEntity)
                        AgentMetrics.stepRepaired()
                        continue
                    }
                }

                if (decision.effect != StepEffect.READ) break
            }

            val finalExecution = execution ?: StepExecution(
                success = false,
                output = "",
                error = "Шаг не выполнен"
            )
            val finalEvidence = verified ?: AgentEvidence(
                verified = false,
                type = spec.verification.type,
                detail = "Проверка не выполнялась"
            )
            evidence += finalEvidence

            // Даже неуспешное чтение могло вернуть внешний текст в observation.
            if (TaintPolicy.collectsUntrusted(spec.skill) &&
                finalExecution.output.isNotBlank()
            ) {
                untrustedInput = true
            }

            if (!finalExecution.success || !finalEvidence.verified) {
                stepEntity = stepEntity.copy(
                    status = AgentStepStatus.FAILED.name,
                    observation = finalExecution.output.take(4000),
                    evidenceJson = gson.toJson(finalEvidence),
                    error = finalExecution.error ?: finalEvidence.detail,
                    finishedAt = System.currentTimeMillis()
                )
                steps[index] = stepEntity
                repository.updateStep(stepEntity)

                val failureText = finalExecution.error ?: finalEvidence.detail
                val canReplan = ReplanPolicy.canReplan(
                    effect = decision.effect,
                    skill = spec.skill,
                    failureText = failureText,
                    replanCount = replanCount,
                    maxReplans = MAX_REPLANS
                )
                if (canReplan) {
                    val remaining = activePlan.steps.drop(index + 1)
                    val proposal = replanPlanner.replan(
                        request = request,
                        failedSpec = spec,
                        execution = if (finalExecution.error.isNullOrBlank()) {
                            finalExecution.copy(error = finalEvidence.detail)
                        } else {
                            finalExecution
                        },
                        completed = outputs.toList(),
                        remaining = remaining,
                        results = results,
                        replanNumber = replanCount + 1
                    )
                    if (proposal != null) {
                        val oldSize = activePlan.steps.size
                        val merged = ReplanPlanMerger.merge(activePlan, proposal, index)
                        // Незапущенные шаги старого плана заменены новым.
                        for (oldIndex in merged.replacedIndexes) {
                            val oldEntity = steps.getOrNull(oldIndex) ?: continue
                            if (oldEntity.status == AgentStepStatus.COMPLETED.name) continue
                            val skipped = oldEntity.copy(
                                status = AgentStepStatus.SKIPPED.name,
                                error = "Заменён replan #${replanCount + 1}",
                                finishedAt = System.currentTimeMillis()
                            )
                            steps[oldIndex] = skipped
                            repository.updateStep(skipped)
                        }
                        val appended = merged.appendedSteps
                        activePlan = merged.plan
                        appended.forEach { newStep ->
                            val entity = newStep.toEntity(currentTask.id, AgentStepStatus.PENDING)
                            steps.add(entity)
                            repository.saveStep(entity)
                        }
                        currentTask = currentTask.copy(
                            status = AgentTaskStatus.RUNNING.name,
                            planJson = gson.toJson(activePlan),
                            updatedAt = System.currentTimeMillis()
                        )
                        repository.saveTask(currentTask)
                        evidence += AgentEvidence(
                            verified = true,
                            type = "replan",
                            detail = "Replan #${replanCount + 1}: ${proposal.reasoning.take(600)}"
                        )
                        AgentMetrics.replan()
                        publish(currentTask, steps)
                        replanCount++
                        index = oldSize
                        continue
                    }
                }

                return fail(
                    currentTask,
                    "Шаг ${spec.index + 1} не выполнен: $failureText",
                    steps
                )
            }

            if (untrustedInput && TaintPolicy.collectsUntrusted(spec.skill)) {
                println(
                    "[agent:${currentTask.id}] tainted by external input from '${spec.skill}'; " +
                        "mutating steps will require fresh approval"
                )
            }
            AgentMetrics.stepVerified()
            val output = finalExecution.output
            if (output.isNotBlank()) outputs += spec to output

            val resultKey = spec.outputVariable ?: "step${spec.index}_result"
            results[resultKey] = output
            if (spec.outputVariable != null) results[spec.outputVariable] = output
            finalExecution.data.forEach { (dataKey, dataValue) ->
                val namespace = spec.outputVariable ?: "step${spec.index}"
                results["$namespace.$dataKey"] = dataValue.toString()
                if (dataKey == "path" && dataValue.toString().isNotBlank()) {
                    paths += dataValue.toString()
                }
            }

            stepEntity = stepEntity.copy(
                status = AgentStepStatus.COMPLETED.name,
                observation = output.take(4000),
                evidenceJson = gson.toJson(finalEvidence),
                error = null,
                finishedAt = System.currentTimeMillis()
            )
            steps[index] = stepEntity
            repository.updateStep(stepEntity)
            publish(currentTask, steps)
            index++
        }

        currentTask = currentTask.copy(
            status = AgentTaskStatus.VERIFYING.name,
            updatedAt = System.currentTimeMillis()
        )
        repository.saveTask(currentTask)
        publish(currentTask, steps)

        val answer = buildAnswer(outputs, paths)
        if (answer.isBlank()) {
            return fail(currentTask, "Проверка не пройдена: пустой итоговый ответ", steps)
        }
        if (!AgentPlanQuality.isCodeTask(request.query) &&
            outputClassifier.isCode(request.query, answer, forceSemantic = true)
        ) {
            return fail(
                currentTask,
                "Модель вернула исходный код вместо готового текста; задача не принята",
                steps
            )
        }

        currentTask = currentTask.copy(
            status = AgentTaskStatus.COMPLETED.name,
            answer = answer,
            error = null,
            updatedAt = System.currentTimeMillis()
        )
        repository.saveTask(currentTask)
        publish(currentTask, steps)
        AgentMetrics.taskCompleted()
        println("[agent:${currentTask.id}] completed; ${AgentMetrics.snapshot()}")
        return AgentRunResult(
            taskId = currentTask.id,
            success = true,
            answer = answer,
            evidence = evidence
        )
    }

    private suspend fun fail(
        task: AgentTaskEntity,
        error: String,
        steps: List<AgentStepEntity>
    ): AgentRunResult {
        val failed = task.copy(
            status = AgentTaskStatus.FAILED.name,
            error = error,
            updatedAt = System.currentTimeMillis()
        )
        repository.saveTask(failed)
        publish(failed, steps)
        AgentMetrics.taskFailed()
        println("[agent:${failed.id}] failed: ${error.take(300)}")
        return AgentRunResult(
            taskId = failed.id,
            success = false,
            answer = "",
            error = error
        )
    }

    /**
     * Продолжает только безопасные (read-only) задачи после рестарта.
     * Записи/внешние действия не возобновляются автоматически — их подтверждает человек.
     */
    suspend fun resumePendingTasks(): Int = withContext(defaultDispatcher) {
        var resumed = 0
        val tasks = repository.getResumable()
        for (task in tasks) {
            val planJson = task.planJson ?: continue
            val plan = runCatching { gson.fromJson(planJson, TaskPlan::class.java) }.getOrNull() ?: continue
            val steps = repository.getSteps(task.id).toMutableList()
            val firstPending = steps.indexOfFirst {
                it.status != AgentStepStatus.COMPLETED.name &&
                    it.status != AgentStepStatus.SKIPPED.name
            }
            if (firstPending < 0) continue
            val remaining = plan.steps.drop(firstPending)
            if (remaining.isEmpty()) continue
            if (remaining.any {
                    val decision = policy.classify(it.skill, it.params)
                    decision.effect != StepEffect.READ || decision.requiresApproval
                }
            ) {
                println("[agent:${task.id}] resume skipped: remaining steps are not read-only")
                continue
            }
            steps.forEachIndexed { index, step ->
                if (step.status == AgentStepStatus.RUNNING.name ||
                    step.status == AgentStepStatus.AWAITING_APPROVAL.name
                ) {
                    val reset = step.copy(status = AgentStepStatus.PENDING.name)
                    steps[index] = reset
                    repository.updateStep(reset)
                }
            }
            executePlan(
                task = task,
                plan = plan,
                request = AgentRunRequest(task.query, task.context, task.chatId),
                steps = steps,
                results = mutableMapOf(),
                evidence = mutableListOf(),
                startIndex = firstPending
            )
            resumed++
        }
        resumed
    }

    /**
     * Помечает фоновую задачу отменённой, чтобы после approve/reject/expiry
     * в журнале не оставалась вечная AWAITING_APPROVAL.
     */
    suspend fun cancelTask(taskId: String, reason: String) {
        val task = runCatching { repository.getTask(taskId) }.getOrNull() ?: return
        if (task.status == AgentTaskStatus.COMPLETED.name ||
            task.status == AgentTaskStatus.CANCELLED.name
        ) return
        val steps = runCatching { repository.getSteps(taskId) }.getOrDefault(emptyList())
        steps.forEach { step ->
            if (step.status == AgentStepStatus.AWAITING_APPROVAL.name ||
                step.status == AgentStepStatus.PENDING.name ||
                step.status == AgentStepStatus.RUNNING.name
            ) {
                repository.updateStep(
                    step.copy(
                        status = AgentStepStatus.FAILED.name,
                        error = reason,
                        finishedAt = System.currentTimeMillis()
                    )
                )
            }
        }
        repository.saveTask(
            task.copy(
                status = AgentTaskStatus.CANCELLED.name,
                error = reason,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    /**
     * Продолжает именно тот план, который ждал подтверждения, с ожидающего
     * шага. Повторно планировать задачу нельзя: пользователь разрешил
     * конкретное действие, а не «перезапусти всё с полной автономностью».
     */
    suspend fun resumeTask(
        taskId: String,
        approvedStepId: String,
        scheduledTaskId: String?,
        scheduledTaskName: String?,
        approvalPolicy: TaskApprovalPolicy
    ): AgentRunResult = withContext(defaultDispatcher) {
        val task = runCatching { repository.getTask(taskId) }.getOrNull()
            ?: return@withContext AgentRunResult(
                taskId = taskId,
                success = false,
                answer = "",
                error = "Задача не найдена"
            )
        val steps = runCatching { repository.getSteps(taskId) }
            .getOrDefault(emptyList())
            .toMutableList()
        val plan = task.planJson?.let { json ->
            runCatching { gson.fromJson(json, TaskPlan::class.java) }.getOrNull()
        }
        if (plan == null || plan.steps.isEmpty() || steps.isEmpty()) {
            return@withContext fail(
                task,
                "Не удалось восстановить план задачи для продолжения",
                steps
            )
        }
        if (task.status == AgentTaskStatus.COMPLETED.name) {
            return@withContext AgentRunResult(
                taskId = task.id,
                success = true,
                answer = task.answer.orEmpty()
            )
        }
        val resumePoint = TaskResumePlanner.locate(
            planStepCount = plan.steps.size,
            steps = steps,
            approvedStepId = approvedStepId
        )
        if (resumePoint == null) {
            return@withContext fail(
                task,
                "Подтверждённый шаг не найден в журнале задачи",
                steps
            )
        }
        val approvedIndex = resumePoint.startIndex

        // Ожидание снимаем только с шагов начиная с границы выполнения.
        // Уже выполненные observation'ы восстановит executePlan.
        resumePoint.stepsToReset.forEach { stepId ->
            val index = steps.indexOfFirst { it.id == stepId }
            if (index >= 0) {
                val reset = steps[index].copy(status = AgentStepStatus.PENDING.name)
                steps[index] = reset
                repository.updateStep(reset)
            }
        }
        val resumedTask = task.copy(
            status = AgentTaskStatus.RUNNING.name,
            updatedAt = System.currentTimeMillis()
        )
        repository.saveTask(resumedTask)
        publish(resumedTask, steps)
        println("[agent:${task.id}] resuming from approved step $approvedIndex")

        val request = AgentRunRequest(
            query = task.query,
            context = task.context,
            chatId = task.chatId,
            interactiveApproval = false,
            scheduledTask = true,
            scheduledTaskId = scheduledTaskId,
            scheduledTaskName = scheduledTaskName,
            approvalPolicy = approvalPolicy,
            approvedStepIds = setOf(approvedStepId)
        )
        try {
            executePlan(
                task = resumedTask,
                plan = plan,
                request = request,
                steps = steps,
                results = mutableMapOf(),
                evidence = mutableListOf(),
                startIndex = approvedIndex
            )
        } catch (e: CancellationException) {
            val cancelled = resumedTask.copy(
                status = AgentTaskStatus.CANCELLED.name,
                error = "Отменено",
                updatedAt = System.currentTimeMillis()
            )
            runCatching { repository.saveTask(cancelled) }
            publish(cancelled, steps)
            throw e
        } catch (e: LinkageError) {
            fail(
                resumedTask,
                "Ошибка инициализации компонента: ${e.message ?: e.javaClass.simpleName}",
                steps
            )
        } catch (e: Exception) {
            fail(
                resumedTask,
                e.message ?: e.javaClass.simpleName,
                steps
            )
        }
    }

    /**
     * Останавливает активный запуск задачи. Используется кнопкой «Стоп»
     * на индикаторе управления экраном, когда UI чата может быть не виден.
     */
    fun stopTask(taskId: String, reason: String = "Остановлено пользователем"): Boolean {
        val job = runningJobs[taskId] ?: return false
        job.cancel(CancellationException(reason))
        return true
    }

    fun approve(requestId: String): Boolean = approvalBroker.approve(requestId)

    fun reject(requestId: String): Boolean = approvalBroker.reject(requestId)

    /**
     * «Попробуй ещё раз» и «я просил другое» относятся к последней задаче
     * этого чата, а не к случайному активному проекту. Повторяем исходную
     * формулировку и прикладываем замечание пользователя.
     */
    private suspend fun resolveRetryRequest(request: AgentRunRequest): AgentRunRequest {
        if (request.chatId.isBlank()) return request
        val previous = repository.getLatestForChat(request.chatId) ?: return request
        if (previous.query.isBlank() || RetryIntent.matches(previous.query)) return request

        val retryable = previous.status in setOf(
            AgentTaskStatus.FAILED.name,
            AgentTaskStatus.CANCELLED.name
        )
        val correction = !retryable &&
            previous.status == AgentTaskStatus.COMPLETED.name &&
            CorrectionIntent.matches(request.query)

        if (!retryable && !correction) return request

        if (retryable) {
            val deterministic = RetryIntent.analyze(request.query)
            val semantic = if (!deterministic.isRetry) {
                retryIntentResolver.isRetry(request.query, previous.query, previous.error)
            } else {
                false
            }
            if (!deterministic.isRetry && !semantic) return request
            println("[agent] retry intent: reusing query from task ${previous.id.take(8)}")
            val clarification = deterministic.residualInstruction.ifBlank {
                if (semantic) request.query else ""
            }
            val effectiveQuery = if (clarification.isBlank()) {
                previous.query
            } else {
                previous.query + "\nУточнение пользователя: " + clarification.take(800)
            }
            val retryContext = buildString {
                append(request.context)
                appendLine()
                appendLine("[ПОВТОР] Пользователь просит повторить предыдущую задачу этого чата.")
                appendLine("Исходная задача: ${previous.query.take(1200)}")
                if (clarification.isNotBlank()) {
                    appendLine("Уточнение: ${clarification.take(800)}")
                }
                previous.error?.takeIf { it.isNotBlank() }?.let {
                    appendLine("Предыдущая ошибка: ${it.take(600)}")
                }
                appendLine("Не переключайся на другие проекты или чаты.")
            }.take(12_000)
            return request.copy(query = effectiveQuery, context = retryContext)
        }

        // Последняя задача завершилась, но пользователь говорит, что
        // результат не тот. Не объясняем «задачи нет», а переделываем
        // исходную задачу с явным замечанием.
        println("[agent] correction intent: redoing task ${previous.id.take(8)}")
        val effectiveQuery = previous.query +
            "\nЗамечание пользователя: " + request.query.take(800)
        val correctionContext = buildString {
            append(request.context)
            appendLine()
            appendLine("[ИСПРАВЛЕНИЕ] Пользователь недоволен предыдущим результатом этого чата.")
            appendLine("Исходная задача: ${previous.query.take(1200)}")
            appendLine("Замечание: ${request.query.take(800)}")
            previous.answer?.takeIf { it.isNotBlank() }?.let {
                appendLine("Предыдущий ответ (не повторяй его ошибку): ${it.take(1200)}")
            }
            previous.error?.takeIf { it.isNotBlank() }?.let {
                appendLine("Ошибка: ${it.take(600)}")
            }
            appendLine("Выполни исходную задачу заново с учётом замечания. Не переключайся на другие проекты или чаты.")
        }.take(12_000)
        return request.copy(query = effectiveQuery, context = correctionContext)
    }

    private fun TaskPlan.asAgentPlan(): AgentPlan = AgentPlan(
        requiresPlanning = true,
        steps = steps.map { step ->
            PlannerStep(
                skillName = step.skill,
                params = step.params,
                outputVariable = step.outputVariable,
                description = step.title,
                expectedOutput = step.outputKind
            )
        },
        reasoning = reasoning
    )

    private fun availableSkills(): Set<String> {
        val skills = skillRegistry.getAllSkills().map { it.name }
        val tools = toolRegistry.getAllTools().map { it.name }
        return (skills + tools + setOf(
            "ai_chat", "agent_query", "project_build", "project_fix", "project_test"
        )).toSet()
    }

    private fun buildAnswer(
        outputs: List<Pair<TaskStepSpec, String>>,
        paths: Set<String>
    ): String {
        if (outputs.isEmpty()) return ""
        val synthesis = outputs.lastOrNull { it.first.executor == StepExecutor.SYNTHESIS }?.second
        val chat = outputs.lastOrNull {
            it.first.executor == StepExecutor.AUTO && it.first.skill == "ai_chat"
        }?.second
        val body = when {
            synthesis != null -> synthesis
            chat != null -> chat
            outputs.size == 1 -> outputs.first().second
            else -> outputs.joinToString("\n") { (spec, output) ->
                "✅ ${spec.title}: ${output.take(800)}"
            }
        }
        return buildString {
            append(body.trim())
            if (paths.isNotEmpty()) {
                appendLine()
                appendLine()
                appendLine("📄 Файлы:")
                paths.forEach { appendLine("• $it") }
            }
        }.trim()
    }

    private fun describe(step: TaskStepSpec): String {
        val safeParams = step.params.mapValues { (key, value) ->
            if (key.contains("password", true) || key.contains("token", true) ||
                key.contains("secret", true) || key.contains("key", true)
            ) {
                "***"
            } else {
                value.toString().take(120)
            }
        }
        return "${step.skill}: ${safeParams.entries.joinToString(", ") { "${it.key}=${it.value}" }}"
    }

    /** Пишет решение по шагу в локальный журнал; сбой журнала задачу не ломает. */
    private suspend fun auditStep(
        task: AgentTaskEntity,
        request: AgentRunRequest,
        step: AgentStepEntity,
        spec: TaskStepSpec,
        decision: ActionDecision,
        outcome: AuditDecision,
        reason: String
    ) {
        actionAudit.record(
            taskId = task.id,
            taskName = request.scheduledTaskName.orEmpty(),
            stepId = step.id,
            stepTitle = spec.title,
            skill = spec.skill,
            effect = decision.effect.name,
            risk = decision.risk.name,
            group = decision.group.name,
            decision = outcome,
            reason = reason,
            params = spec.params
        )
    }

    private fun publish(task: AgentTaskEntity, steps: List<AgentStepEntity>) {
        val planSteps = task.planJson?.let { json ->
            runCatching { gson.fromJson(json, TaskPlan::class.java)?.steps }
                .getOrNull()
        }.orEmpty()
        _activeTask.value = AgentTaskSnapshot(
            taskId = task.id,
            chatId = task.chatId,
            goal = task.goal,
            status = parseTaskStatus(task.status),
            steps = steps.map { it.toSnapshot(planSteps.getOrNull(it.stepIndex)) },
            answer = task.answer,
            error = task.error
        )
    }

    private fun TaskStepSpec.toEntity(taskId: String, status: AgentStepStatus): AgentStepEntity =
        AgentStepEntity(
            id = UUID.randomUUID().toString(),
            taskId = taskId,
            stepIndex = index,
            title = title,
            skill = skill,
            paramsJson = gson.toJson(params),
            effect = effect.name,
            risk = risk.name,
            status = status.name,
            attempts = 0,
            expectation = expectation,
            verificationJson = gson.toJson(verification)
        )

    private fun AgentStepEntity.toSnapshot(spec: TaskStepSpec?): AgentStepSnapshot = AgentStepSnapshot(
        id = id,
        stepIndex = stepIndex,
        title = title,
        skill = skill,
        status = parseStepStatus(status),
        effect = parseEffect(effect),
        risk = parseRisk(risk),
        observation = observation,
        evidence = evidenceJson?.let {
            runCatching { gson.fromJson(it, AgentEvidence::class.java) }.getOrNull()
        },
        error = error,
        executor = spec?.executor ?: StepExecutor.AUTO,
        dependsOn = spec?.dependsOn.orEmpty()
    )

    private fun parseTaskStatus(value: String): AgentTaskStatus =
        runCatching { AgentTaskStatus.valueOf(value) }.getOrDefault(AgentTaskStatus.FAILED)

    private fun parseStepStatus(value: String): AgentStepStatus =
        runCatching { AgentStepStatus.valueOf(value) }.getOrDefault(AgentStepStatus.FAILED)

    private fun parseEffect(value: String): StepEffect =
        runCatching { StepEffect.valueOf(value) }.getOrDefault(StepEffect.READ)

    private fun parseRisk(value: String): RiskLevel =
        runCatching { RiskLevel.valueOf(value) }.getOrDefault(RiskLevel.MEDIUM)
}
