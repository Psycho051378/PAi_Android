package com.pai.android.agent.runtime

import com.pai.android.agent.AgentPlanQuality
import com.pai.android.agent.AgentResponse
import com.pai.android.agent.DecisionEngine
import com.pai.android.agent.SkillRegistry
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
    private val projectCoordinator: ProjectCoordinator,
    private val projectTestCoordinator: ProjectTestCoordinator
) {

    suspend fun execute(
        step: TaskStepSpec,
        request: AgentRunRequest,
        results: Map<String, String>
    ): StepExecution {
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
                    "ai_chat" -> executeChat(params, request)
                    "agent_query" -> executeLegacy(params, request)
                    else -> executeSkill(step.skill, params)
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

    private suspend fun executeHybridLocal(
        step: TaskStepSpec,
        params: Map<String, Any>,
        request: AgentRunRequest,
        results: Map<String, String>
    ): StepExecution {
        val prompt = buildHybridPrompt(step, params, request, results, compact = true)
        val maxTokens = params["max_tokens"]?.toString()?.toIntOrNull()?.coerceIn(128, 4096) ?: 512
        val system = "Ты выполняешь подзадачу мобильного агента. Ответь кратко, " +
            "только по делу и на основе переданных данных."
        val local = hybridGateway.runLocal(prompt, system, maxTokens)
        if (local.isSuccess) {
            val text = local.getOrThrow().trim()
            if (text.isNotBlank()) {
                AgentMetrics.localStep()
                return StepExecution(success = true, output = text)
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
            StepExecution(success = true, output = cloud.getOrThrow())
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
        val system = "Ты выполняешь подзадачу мобильного агента. Опирайся на исходный " +
            "запрос и результаты зависимых шагов. Не выдумывай факты."
        val cloud = hybridGateway.runCloud(prompt, system, effectiveMaxTokens)
        if (cloud.isSuccess && cloud.getOrThrow().isNotBlank()) {
            AgentMetrics.cloudStep()
            return StepExecution(success = true, output = cloud.getOrThrow())
        }
        // Если облако упало, сложный шаг всё равно пытаемся спасти локально,
        // кроме случаев, когда шаг приватный.
        if (!step.localOnly) {
            AgentMetrics.cloudToLocalFallback()
            val local = hybridGateway.runLocal(prompt, system, 512)
            if (local.isSuccess && local.getOrThrow().isNotBlank()) {
                AgentMetrics.localStep()
                return StepExecution(success = true, output = local.getOrThrow())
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
        val system = "Ты — управляющая модель. Собери один цельный ответ пользователю " +
            "из результатов шагов. Не перечисляй служебные шаги, не добавляй факты, " +
            "которых нет в результатах. Если часть данных отсутствует — скажи об этом."
        if (step.localOnly) {
            val localOnly = hybridGateway.runLocal(prompt, system, effectiveMaxTokens)
            return if (localOnly.isSuccess && localOnly.getOrThrow().isNotBlank()) {
                AgentMetrics.localStep()
                AgentMetrics.synthesisStep()
                StepExecution(success = true, output = localOnly.getOrThrow())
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
            return StepExecution(success = true, output = cloud.getOrThrow())
        }
        AgentMetrics.cloudToLocalFallback()
        val local = hybridGateway.runLocal(prompt, system, effectiveMaxTokens)
        if (local.isSuccess && local.getOrThrow().isNotBlank()) {
            AgentMetrics.localStep()
            AgentMetrics.synthesisStep()
            return StepExecution(success = true, output = local.getOrThrow())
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
        params: Map<String, Any>,
        request: AgentRunRequest
    ): StepExecution {
        val query = params["query"]?.toString()?.takeIf { it.isNotBlank() } ?: request.query
        // Код пишем только тогда, когда его просит сам пользователь, а не
        // когда планировщик случайно назвал шаг «напиши скрипт».
        val isCodeTask = AgentPlanQuality.isCodeTask(request.query) && isCodeRequest(query)
        val maxTokens = if (isCodeTask) 4096 else null
        val messages = listOf(Message.createUserMessage("agent_step", query))
        val originalIntent = request.query.take(800)
        val baseSystem = if (isCodeTask) {
            "Ты выполняешь шаг задачи агента. Исходный запрос пользователя: $originalIntent. " +
                "Верни полный рабочий код без пояснений и без markdown-обёрток. Не оставляй заглушек."
        } else {
            "Ты выполняешь шаг задачи агента. Исходный запрос пользователя: $originalIntent. " +
                "Ответь по делу и не выдумывай результат. Не создавай программы и скрипты, " +
                "если пользователь не просил код: верни готовый текст."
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

        fun clean(value: String): String =
            if (isCodeTask) stripCodeFences(value.trim()) else value.trim()

        // Кодовые артефакты сначала пробуем явным облачным маршрутом:
        // локальная модель часто обрезает или вовсе не отдаёт большой HTML.
        if (isCodeTask && hybridGateway.cloudAvailable()) {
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
                AgentMetrics.cloudStep()
                return StepExecution(success = true, output = cloudText)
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
            if (text.isNotBlank()) {
                return StepExecution(success = true, output = text)
            }
        }
        // Не принимаем код как ответ на не-кодовую задачу. Иначе модель
        // «сохраняет вывод в файл» генерацией скрипта, а пользователь
        // получает исходник вместо результата.
        if (!isCodeTask && looksLikeCodeAnswer(text)) {
            println("⚠️ AgentStepExecutor: получен код вместо текста, повторяю с явным запретом")
            result = request(
                "$baseSystem\nПредыдущий ответ содержал исходный код. Пользователь не просил код. " +
                    "Верни готовый текстовый результат без кода, скриптов и markdown-обёрток."
            )
            val retryText = clean(result.getOrNull()?.text.orEmpty())
            if (retryText.isNotBlank() && !looksLikeCodeAnswer(retryText)) {
                text = retryText
            } else {
                return StepExecution(
                    success = false,
                    output = text.take(4000),
                    error = "Модель вернула исходный код вместо готового текста"
                )
            }
        }
        return if (text.isNotBlank()) {
            StepExecution(success = true, output = text)
        } else {
            StepExecution(
                success = false,
                output = "",
                error = result.exceptionOrNull()?.message
                    ?: "AI вернул пустой ответ (модель/провайдер или лимит токенов)"
            )
        }
    }

    private fun isCodeRequest(text: String): Boolean = Regex(
        "html|css|javascript|\\bjs\\b|код|игр|тетрис|tetris|сайт|страниц|script|python|kotlin|java|программ"
    ).containsMatchIn(text.lowercase())

    /** Ответ содержит исходник, а не готовый текст. */
    private fun looksLikeCodeAnswer(text: String): Boolean {
        val trimmed = text.trimStart()
        if (trimmed.isBlank()) return false
        val codeLanguages = setOf(
            "python", "py", "javascript", "js", "html", "css", "java", "kotlin",
            "kt", "typescript", "ts", "bash", "sh", "sql", "xml", "json"
        )
        if (trimmed.startsWith("```")) {
            val language = trimmed.removePrefix("```")
                .lineSequence().firstOrNull()?.trim()?.lowercase().orEmpty()
            if (language !in setOf("markdown", "md", "text", "txt")) return true
        }
        if (trimmed.startsWith("#!") ||
            trimmed.startsWith("<!DOCTYPE", ignoreCase = true) ||
            trimmed.startsWith("<html", ignoreCase = true)
        ) {
            return true
        }
        val fenced = Regex(
            """```([A-Za-z0-9_+-]*)[ \t]*\r?\n(.*?)```""",
            RegexOption.DOT_MATCHES_ALL
        ).find(trimmed)
        if (fenced != null) {
            val language = fenced.groupValues[1].lowercase()
            val looksLikeCode = language in codeLanguages ||
                (language.isBlank() && fenced.value.length * 2 >= trimmed.length)
            if (looksLikeCode) return true
        }
        val firstLine = trimmed.lineSequence()
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            .orEmpty()
        return Regex(
            """^(def |class |import |from |function |package |public\s+(class|interface)|fun\s+\w+\s*\()"""
        ).containsMatchIn(firstLine)
    }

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
        params: Map<String, Any>,
        request: AgentRunRequest
    ): StepExecution {
        val query = params["query"]?.toString()?.takeIf { it.isNotBlank() } ?: request.query
        return when (val response = decisionEngine.processQuery(
            query = query,
            context = request.context,
            fileAttachments = request.attachments
        )) {
            is AgentResponse.Success -> StepExecution(
                success = true,
                output = response.answer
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
        params: Map<String, Any>
    ): StepExecution {
        val directSkill = skillRegistry.getSkill(skillName)
        if (directSkill != null) {
            return mapSkillResult(directSkill.execute(params))
        }

        val tool = toolRegistry.getTool(skillName)
        if (tool != null) {
            return mapSkillResult(ToolSkillAdapter(tool).execute(params))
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
