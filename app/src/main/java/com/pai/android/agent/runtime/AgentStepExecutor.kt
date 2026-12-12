package com.pai.android.agent.runtime

import com.pai.android.agent.AgentAnswerQuality
import com.pai.android.agent.AgentPlanQuality
import com.pai.android.agent.AgentResponse
import com.pai.android.agent.DecisionEngine
import com.pai.android.agent.SkillRegistry
import com.pai.android.agent.help.AppHelpCatalog
import com.pai.android.agent.SkillResult
import com.pai.android.agent.ToolRegistry
import com.pai.android.agent.ToolSkillAdapter
import com.pai.android.agent.project.ProjectCoordinator
import com.pai.android.agent.project.ProjectTestCoordinator
import com.pai.android.data.model.Message
import com.pai.android.data.repository.AiRepository
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Исполняет один шаг плана: навык, инструмент, ai_chat или legacy-движок.
 * Не решает, можно ли действие — это делает политика/рантайм до вызова.
 */
@Singleton
class AgentStepExecutor @Inject constructor(
    private val skillRegistry: SkillRegistry,
    private val toolRegistry: ToolRegistry,
    private val aiRepository: AiRepository,
    private val decisionEngine: DecisionEngine,
    private val hybridGateway: HybridModelGateway,
    private val outputClassifier: AgentOutputClassifier,
    private val projectCoordinator: ProjectCoordinator,
    private val projectTestCoordinator: ProjectTestCoordinator,
    private val egressSettings: com.pai.android.agent.security.EgressSettings
) {

    suspend fun execute(
        step: TaskStepSpec,
        request: AgentRunRequest,
        results: Map<String, String>
    ): StepExecution {
        if (!egressSettings.allows(step.skill)) {
            return StepExecution(
                success = false,
                output = "",
                error = "Сетевые навыки отключены в настройках подтверждений: ${step.skill}"
            )
        }
        val params = ToolCommandAliases.normalize(
            step.skill,
            AgentVariableResolver.resolve(step.params, results)
        )
        return try {
            when (step.executor) {
                StepExecutor.LOCAL -> executeHybridLocal(step, params, request, results)
                StepExecutor.CLOUD -> executeHybridCloud(step, params, request, results)
                StepExecutor.SYNTHESIS -> executeHybridSynthesis(step, params, request, results)
                StepExecutor.AUTO, StepExecutor.TOOL -> when (step.skill) {
                    "project_build" -> executeProjectBuild(params, request)
                    "project_fix" -> executeProjectFix(params, request)
                    "project_test" -> executeProjectTest(params, request)
                    "ai_chat" -> executeChat(step, params, request)
                    "agent_query" -> executeLegacy(step, params, request)
                    else -> executeSkill(step.skill, params, request)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Ошибка одного шага (включая LinkageError из неудачной статической
            // инициализации) не должна ронять процесс: задача станет FAILED.
            StepExecution(
                success = false,
                output = "",
                error = e.message ?: e.javaClass.simpleName
            )
        }
    }

    private suspend fun executeProjectBuild(
        params: Map<String, Any>,
        request: AgentRunRequest
    ): StepExecution {
        val goal = params["goal"]?.toString()?.takeIf { it.isNotBlank() }
            ?: params["query"]?.toString()?.takeIf { it.isNotBlank() }
            ?: request.query
        val result = projectCoordinator.build(goal, request.context, request.chatId)
            ?: return StepExecution(
                success = false,
                output = "",
                error = "Планировщик проекта не вернул спецификацию"
            )
        return when {
            result.writtenFiles.isEmpty() -> StepExecution(
                success = false,
                output = "",
                error = result.error ?: "Проект не создан"
            )
            !result.accepted -> StepExecution(
                success = false,
                output = result.summary,
                error = result.summary
            )
            else -> StepExecution(
                success = true,
                output = result.summary,
                data = mapOf(
                    "project_path" to result.projectPath,
                    "files" to result.writtenFiles,
                    "accepted" to true
                )
            )
        }
    }

    private suspend fun executeProjectFix(
        params: Map<String, Any>,
        request: AgentRunRequest
    ): StepExecution {
        val feedback = params["feedback"]?.toString()?.takeIf { it.isNotBlank() }
            ?: params["goal"]?.toString()?.takeIf { it.isNotBlank() }
            ?: params["query"]?.toString()?.takeIf { it.isNotBlank() }
            ?: request.query
        val projectPath = params["project_path"]?.toString()?.takeIf { it.isNotBlank() }
        val result = projectCoordinator.fix(projectPath, feedback, request.context, request.chatId)
            ?: return StepExecution(
                success = false,
                output = "",
                error = "Не найден проект для исправления"
            )
        return if (result.writtenFiles.isEmpty()) {
            StepExecution(
                success = false,
                output = result.summary,
                error = result.error ?: "Ни один файл проекта не был изменён"
            )
        } else {
            StepExecution(
                success = true,
                output = result.summary,
                data = mapOf(
                    "project_path" to result.projectPath,
                    "files" to result.writtenFiles,
                    "accepted" to result.accepted
                )
            )
        }
    }

    private suspend fun executeProjectTest(
        params: Map<String, Any>,
        request: AgentRunRequest
    ): StepExecution {
        val projectPath = params["project_path"]?.toString()?.takeIf { it.isNotBlank() }
        val result = projectTestCoordinator.test(projectPath, request.context)
            ?: return StepExecution(
                success = false,
                output = "",
                error = "Не найден проект для проверки"
            )
        return when {
            !result.supported -> StepExecution(
                success = true,
                output = result.summary,
                data = mapOf(
                    "project_path" to result.projectPath,
                    "runtime_verified" to false,
                    "supported" to false
                )
            )
            result.verified -> StepExecution(
                success = true,
                output = result.summary,
                data = mapOf(
                    "project_path" to result.projectPath,
                    "runtime_verified" to true,
                    "supported" to true
                )
            )
            else -> StepExecution(
                success = false,
                output = result.summary,
                error = result.error ?: "Проверка проекта не прошла"
            )
        }
    }

    private suspend fun modelStepExecution(
        step: TaskStepSpec,
        request: AgentRunRequest,
        text: String,
        forceSemantic: Boolean = false
    ): StepExecution {
        val check = checkModelOutput(step, request, text, forceSemantic)
        return if (check.valid) {
            StepExecution(
                success = true,
                output = check.text,
                data = mapOf("output_kind" to check.kind.name)
            )
        } else {
            StepExecution(
                success = false,
                output = check.text.take(4000),
                error = check.reason ?: "Ответ не соответствует ожидаемому типу"
            )
        }
    }

    private suspend fun executeHybridLocal(
        step: TaskStepSpec,
        params: Map<String, Any>,
        request: AgentRunRequest,
        results: Map<String, String>
    ): StepExecution {
        val prompt = buildHybridPrompt(step, params, request, results, compact = true)
        val maxTokens = params["max_tokens"]?.toString()?.toIntOrNull()?.coerceIn(128, 4096) ?: 512
        val system = buildString {
            append("Ты выполняешь подзадачу мобильного агента. Ответь кратко, ")
            append("только по делу и на основе переданных данных.")
            if (step.outputKind != OutputKind.ANY) {
                appendLine()
                append(AgentStructuredOutput.instruction(step.outputKind))
            }
        }
        val local = hybridGateway.runLocal(prompt, system, maxTokens)
        if (local.isSuccess) {
            val text = local.getOrThrow().trim()
            if (text.isNotBlank()) {
                AgentMetrics.localStep()
                return modelStepExecution(step, request, text)
            }
        }
        if (step.localOnly) {
            return StepExecution(
                success = false,
                output = "",
                error = "Локальная модель недоступна, а шаг помечен local-only: " +
                    (local.exceptionOrNull()?.message ?: "нет ответа")
            )
        }
        // Простой шаг можно безопасно повторить в облаке.
        AgentMetrics.localToCloudFallback()
        val cloud = hybridGateway.runCloud(prompt, system, maxTokens.coerceAtLeast(512))
        return if (cloud.isSuccess && cloud.getOrThrow().isNotBlank()) {
            AgentMetrics.cloudStep()
            modelStepExecution(step, request, cloud.getOrThrow())
        } else {
            StepExecution(
                success = false,
                output = "",
                error = "Ни local, ни cloud не ответили: " +
                    (cloud.exceptionOrNull()?.message ?: local.exceptionOrNull()?.message ?: "нет ответа")
            )
        }
    }

    private suspend fun executeHybridCloud(
        step: TaskStepSpec,
        params: Map<String, Any>,
        request: AgentRunRequest,
        results: Map<String, String>
    ): StepExecution {
        val prompt = buildHybridPrompt(step, params, request, results)
        val maxTokens = params["max_tokens"]?.toString()?.toIntOrNull()?.coerceIn(256, 4096) ?: 1024
        val effectiveMaxTokens = if (isCodeRequest(prompt)) 4096 else maxTokens
        val system = buildString {
            append("Ты выполняешь подзадачу мобильного агента. Опирайся на исходный ")
            append("запрос и результаты зависимых шагов. Не выдумывай факты.")
            if (step.outputKind != OutputKind.ANY) {
                appendLine()
                append(AgentStructuredOutput.instruction(step.outputKind))
            }
        }
        val cloud = hybridGateway.runCloud(prompt, system, effectiveMaxTokens)
        if (cloud.isSuccess && cloud.getOrThrow().isNotBlank()) {
            AgentMetrics.cloudStep()
            return modelStepExecution(step, request, cloud.getOrThrow())
        }
        // Если облако упало, сложный шаг всё равно пытаемся спасти локально,
        // кроме случаев, когда шаг приватный.
        if (!step.localOnly) {
            AgentMetrics.cloudToLocalFallback()
            val local = hybridGateway.runLocal(prompt, system, 512)
            if (local.isSuccess && local.getOrThrow().isNotBlank()) {
                AgentMetrics.localStep()
                return modelStepExecution(step, request, local.getOrThrow())
            }
        }
        return StepExecution(
            success = false,
            output = "",
            error = "Облачный шаг не выполнен: " +
                (cloud.exceptionOrNull()?.message ?: "нет ответа")
        )
    }

    private suspend fun executeHybridSynthesis(
        step: TaskStepSpec,
        params: Map<String, Any>,
        request: AgentRunRequest,
        results: Map<String, String>
    ): StepExecution {
        val prompt = buildHybridPrompt(step, params, request, results, isSynthesis = true)
        val maxTokens = params["max_tokens"]?.toString()?.toIntOrNull()?.coerceIn(256, 4096) ?: 1200
        val effectiveMaxTokens = if (isCodeRequest(prompt)) 4096 else maxTokens
        val system = buildString {
            append("Ты — управляющая модель. Собери один цельный ответ пользователю ")
            append("из результатов шагов. Не перечисляй служебные шаги, не добавляй факты, ")
            append("которых нет в результатах. Если часть данных отсутствует — скажи об этом.")
            if (step.outputKind != OutputKind.ANY) {
                appendLine()
                append(AgentStructuredOutput.instruction(step.outputKind))
            }
        }
        if (step.localOnly) {
            val localOnly = hybridGateway.runLocal(prompt, system, effectiveMaxTokens)
            return if (localOnly.isSuccess && localOnly.getOrThrow().isNotBlank()) {
                AgentMetrics.localStep()
                AgentMetrics.synthesisStep()
                modelStepExecution(step, request, localOnly.getOrThrow(), forceSemantic = true)
            } else {
                StepExecution(
                    success = false,
                    output = "",
                    error = "Не удалось собрать приватный ответ локально: " +
                        (localOnly.exceptionOrNull()?.message ?: "нет ответа")
                )
            }
        }
        val cloud = hybridGateway.runCloud(prompt, system, effectiveMaxTokens)
        if (cloud.isSuccess && cloud.getOrThrow().isNotBlank()) {
            AgentMetrics.cloudStep()
            AgentMetrics.synthesisStep()
            return modelStepExecution(step, request, cloud.getOrThrow(), forceSemantic = true)
        }
        AgentMetrics.cloudToLocalFallback()
        val local = hybridGateway.runLocal(prompt, system, effectiveMaxTokens)
        if (local.isSuccess && local.getOrThrow().isNotBlank()) {
            AgentMetrics.localStep()
            AgentMetrics.synthesisStep()
            return modelStepExecution(step, request, local.getOrThrow(), forceSemantic = true)
        }
        return StepExecution(
            success = false,
            output = "",
            error = "Не удалось собрать финальный ответ: " +
                (cloud.exceptionOrNull()?.message ?: local.exceptionOrNull()?.message ?: "нет ответа")
        )
    }

    private fun buildHybridPrompt(
        step: TaskStepSpec,
        params: Map<String, Any>,
        request: AgentRunRequest,
        results: Map<String, String>,
        isSynthesis: Boolean = false,
        compact: Boolean = false
    ): String {
        val goal = params["goal"]?.toString()?.takeIf { it.isNotBlank() } ?: step.title
        val dependencies = if (isSynthesis) {
            // Финальный synthesis собирает всё, включая результаты шагов,
            // выполненных до replan'а.
            results.entries.take(16).map { it.key to it.value }
        } else {
            step.dependsOn.mapNotNull { id ->
                results[id]?.takeIf { it.isNotBlank() }?.let { id to it }
            }
        }
        val contextLimit = when {
            compact -> 2_000
            isSynthesis -> 7_000
            else -> 4_000
        }
        val dependencyLimit = if (compact) 2_000 else 5_000
        return buildString {
            appendLine("ИСХОДНЫЙ ЗАПРОС ПОЛЬЗОВАТЕЛЯ:")
            appendLine(request.query.take(if (compact) 1_500 else 4_000))
            if (request.context.isNotBlank()) {
                appendLine()
                appendLine("КОНТЕКСТ И ПАМЯТЬ:")
                appendLine(request.context.take(contextLimit))
            }
            if (dependencies.isNotEmpty()) {
                appendLine()
                appendLine("РЕЗУЛЬТАТЫ ЗАВИСИМЫХ ШАГОВ:")
                dependencies.forEach { (id, output) ->
                    appendLine("[$id]")
                    appendLine(output.take(dependencyLimit))
                    appendLine()
                }
            }
            appendLine()
            appendLine(if (isSynthesis) "ЗАДАЧА СБОРКИ:" else "ЗАДАЧА ШАГА:")
            append(goal.take(2_000))
        }
    }

    private suspend fun executeChat(
        step: TaskStepSpec,
        params: Map<String, Any>,
        request: AgentRunRequest
    ): StepExecution {
        val query = params["query"]?.toString()?.takeIf { it.isNotBlank() } ?: request.query
        val expected = step.outputKind
        // Для старого плана без expected_output сохраняем прежнюю эвристику,
        // но типизированный план имеет приоритет.
        val codeExpected = expected == OutputKind.CODE ||
            (expected == OutputKind.ANY &&
                AgentPlanQuality.isCodeTask(request.query) &&
                isCodeRequest(query))
        val maxTokens = when {
            codeExpected || expected == OutputKind.TEXT -> 4096
            else -> null
        }
        val messages = listOf(Message.createUserMessage("agent_step", query))
        val originalIntent = request.query.take(800)
        val baseSystem = buildString {
            if (codeExpected) {
                append("Ты выполняешь шаг задачи агента. Исходный запрос пользователя: ")
                append(originalIntent)
                append(". Верни полный рабочий код без пояснений и без markdown-обёрток. ")
                append("Не оставляй заглушек.")
            } else {
                append("Ты выполняешь шаг задачи агента. Исходный запрос пользователя: ")
                append(originalIntent)
                append(". Ответь по делу и не выдумывай результат. Не создавай программы ")
                append("и скрипты, если пользователь не просил код: верни готовый текст.")
            }
            if (expected != OutputKind.ANY) {
                appendLine()
                append(AgentStructuredOutput.instruction(expected))
            }
            if (request.scheduledTask) {
                appendLine()
                append(
                    "Это запланированная задача, а не новый чат-запрос. " +
                        "Верни только готовый результат для пользователя. " +
                        "Не создавай новых задач в планировщике и не выводи tool-call/DSML/код."
                )
            }
            if (AppHelpCatalog.looksLikeHelpQuery(request.query)) {
                appendLine()
                append(AppHelpCatalog.compactPrompt(java.util.Locale.getDefault().language))
                appendLine()
                append("If exact steps matter, call app_help instead of guessing.")
            }
        }

        suspend fun request(system: String): Result<com.pai.android.data.model.AiResponse> =
            if (request.attachments.isNotEmpty()) {
                aiRepository.sendMessageWithAttachments(
                    messages = messages,
                    attachments = request.attachments,
                    systemPrompt = system,
                    memoryContext = request.context,
                    maxTokensOverride = maxTokens
                )
            } else {
                aiRepository.sendMessage(
                    messages = messages,
                    systemPrompt = system,
                    memoryContext = request.context,
                    maxTokensOverride = maxTokens
                )
            }

        fun clean(value: String): String {
            val trimmed = value.trim()
            // Не трогаем structured-конверт: внутри его content могут быть
            // markdown-обёртки, и stripCodeFences испортит JSON.
            if (!codeExpected || AgentStructuredOutput.parse(trimmed) != null) return trimmed
            return stripCodeFences(trimmed)
        }

        fun success(check: OutputCheck): StepExecution =
            StepExecution(
                success = true,
                output = check.text,
                data = mapOf("output_kind" to check.kind.name)
            )

        fun failure(check: OutputCheck): StepExecution =
            StepExecution(
                success = false,
                output = check.text.take(4000),
                error = check.reason ?: "Ответ не соответствует ожидаемому типу"
            )

        // Кодовые артефакты сначала пробуем явным облачным маршрутом:
        // локальная модель часто обрезает или вовсе не отдаёт большой HTML.
        if (codeExpected && hybridGateway.cloudAvailable()) {
            val cloudFirst = hybridGateway.runCloud(
                prompt = buildString {
                    appendLine(query)
                    if (request.context.isNotBlank()) {
                        appendLine()
                        appendLine(request.context.take(3000))
                    }
                },
                systemPrompt = baseSystem,
                maxTokens = 4096
            )
            val cloudText = clean(cloudFirst.getOrNull().orEmpty())
            if (cloudText.isNotBlank()) {
                val check = checkModelOutput(step, request, cloudText)
                if (check.valid) {
                    AgentMetrics.cloudStep()
                    return success(check)
                }
            }
        }

        var result = request(baseSystem)
        var text = clean(result.getOrNull()?.text.orEmpty())
        if (text.isBlank()) {
            println("⚠️ AgentStepExecutor: пустой ответ AI, повторяю с усиленным промптом")
            result = request(
                "$baseSystem\nПредыдущая попытка вернула пустой ответ. " +
                    "Верни полный содержательный ответ на запрос пользователя."
            )
            text = clean(result.getOrNull()?.text.orEmpty())
        }
        if (text.isBlank()) {
            // Последний шанс: явный сетевой провайдер в обход Smart Router.
            println("⚠️ AgentStepExecutor: повтор пуст, пробую явный cloud")
            val fallback = hybridGateway.runCloud(
                prompt = buildString {
                    appendLine(request.query)
                    if (request.context.isNotBlank()) {
                        appendLine()
                        appendLine(request.context.take(3000))
                    }
                },
                systemPrompt = baseSystem,
                maxTokens = maxTokens ?: 2048
            )
            text = clean(fallback.getOrNull().orEmpty())
        }
        if (text.isBlank()) {
            return StepExecution(
                success = false,
                output = "",
                error = result.exceptionOrNull()?.message
                    ?: "AI вернул пустой ответ (модель/провайдер или лимит токенов)"
            )
        }

        var check = checkModelOutput(
            step = step,
            request = request,
            raw = text,
            forceSemantic = expected == OutputKind.TEXT && step.outputVariable == "final_answer"
        )
        if (check.valid) return success(check)

        println("⚠️ AgentStepExecutor: ответ не прошёл контракт (${check.reason}), повторяю")
        result = request(
            buildString {
                appendLine(baseSystem)
                appendLine("Предыдущий ответ не соответствовал контракту: ${check.reason}.")
                appendLine("Верни результат заново строго в заданном формате.")
                if (expected != OutputKind.ANY) appendLine(AgentStructuredOutput.instruction(expected))
            }
        )
        text = clean(result.getOrNull()?.text.orEmpty())
        check = checkModelOutput(
            step = step,
            request = request,
            raw = text,
            forceSemantic = expected == OutputKind.TEXT
        )
        return if (check.valid) success(check) else failure(check)
    }

    private data class OutputCheck(
        val valid: Boolean,
        val text: String,
        val kind: OutputKind,
        val reason: String? = null
    )

    /**
     * Проверяет контракт типа результата. Основной сигнал — expectedOutput
     * и structured-конверт; семантический классификатор подключается для
     * текста, который может оказаться замаскированным кодом.
     */
    private suspend fun checkModelOutput(
        step: TaskStepSpec,
        request: AgentRunRequest,
        raw: String,
        forceSemantic: Boolean = false
    ): OutputCheck {
        val expected = step.outputKind
        val trimmed = raw.trim()
        if (trimmed.isBlank()) {
            return OutputCheck(false, "", expected, "пустой ответ")
        }
        if (expected == OutputKind.ANY) {
            return OutputCheck(true, trimmed, OutputKind.ANY)
        }
        val structured = AgentStructuredOutput.parse(trimmed)
        val content = structured?.content?.trim().orEmpty().ifBlank { trimmed }
        val declared = structured?.kind
        if (declared != null && declared != expected) {
            return OutputCheck(
                false,
                content,
                declared,
                "модель объявила тип $declared, ожидался $expected"
            )
        }
        return when (expected) {
            OutputKind.TEXT -> {
                val semantic = forceSemantic || step.outputVariable == "final_answer"
                if (outputClassifier.isCode(request.query, content, semantic)) {
                    OutputCheck(false, content, OutputKind.CODE, "получен код вместо текста")
                } else {
                    OutputCheck(true, content, OutputKind.TEXT)
                }
            }
            OutputKind.CODE -> {
                if (declared == OutputKind.CODE ||
                    AgentAnswerQuality.looksLikeCodeAnswer(content) ||
                    outputClassifier.isCode(request.query, content, forceSemantic = true)
                ) {
                    OutputCheck(true, content, OutputKind.CODE)
                } else {
                    OutputCheck(false, content, OutputKind.TEXT, "ожидался код, получен текст")
                }
            }
            OutputKind.FILE, OutputKind.JSON ->
                OutputCheck(true, content, expected)
            OutputKind.ANY ->
                OutputCheck(true, content, OutputKind.ANY)
        }
    }

    private fun isCodeRequest(text: String): Boolean = Regex(
        "html|css|javascript|\\bjs\\b|код|игр|тетрис|tetris|сайт|страниц|script|python|kotlin|java|программ"
    ).containsMatchIn(text.lowercase())

    private fun stripCodeFences(text: String): String {
        val blocks = Regex(
            "```(?:html|css|javascript|js|python|kotlin|java)?\\s*\\n?(.*?)\\n?```",
            RegexOption.DOT_MATCHES_ALL
        ).findAll(text).map { it.groupValues[1].trim() }.filter { it.isNotBlank() }.toList()
        return if (blocks.isNotEmpty()) {
            blocks.maxByOrNull { it.length } ?: text
        } else {
            text
        }
    }

    private suspend fun executeLegacy(
        step: TaskStepSpec,
        params: Map<String, Any>,
        request: AgentRunRequest
    ): StepExecution {
        val query = params["query"]?.toString()?.takeIf { it.isNotBlank() } ?: request.query
        return when (val response = decisionEngine.processQuery(
            query = query,
            context = request.context,
            fileAttachments = request.attachments
        )) {
            is AgentResponse.Success -> modelStepExecution(
                step = step,
                request = request,
                text = response.answer,
                forceSemantic = step.outputKind == OutputKind.TEXT
            )
            is AgentResponse.Error -> StepExecution(
                success = false,
                output = "",
                error = buildString {
                    append(response.error)
                    response.details?.takeIf { it.isNotBlank() }?.let { append(": ").append(it) }
                }
            )
        }
    }

    private suspend fun executeSkill(
        skillName: String,
        params: Map<String, Any>,
        request: AgentRunRequest
    ): StepExecution {
        // External-навыку всегда доступен исходный запрос: планировщик мог
        // подставить пример/тестовый input из описания вместо реального текста.
        val effectiveParams = if (skillName.startsWith("ext_")) {
            params + ("_original_query" to request.query)
        } else {
            params
        }
        val directSkill = skillRegistry.getSkill(skillName)
        if (directSkill != null) {
            return mapSkillResult(directSkill.execute(effectiveParams))
        }

        val tool = toolRegistry.getTool(skillName)
        if (tool != null) {
            return mapSkillResult(ToolSkillAdapter(tool).execute(effectiveParams))
        }

        return StepExecution(
            success = false,
            output = "",
            error = "Навык не найден: $skillName"
        )
    }

    private fun mapSkillResult(result: SkillResult): StepExecution = when (result) {
        is SkillResult.Success -> StepExecution(
            success = true,
            output = result.message,
            data = result.data ?: emptyMap()
        )
        is SkillResult.Error -> StepExecution(
            success = false,
            output = "",
            error = buildString {
                append(result.message)
                result.details?.takeIf { it.isNotBlank() }?.let { append(": ").append(it) }
            }
        )
        is SkillResult.ConfirmationRequired -> StepExecution(
            success = false,
            output = "",
            error = "Навык требует подтверждения: ${result.question}",
            confirmationRequired = true,
            confirmationQuestion = result.question
        )
    }
}
