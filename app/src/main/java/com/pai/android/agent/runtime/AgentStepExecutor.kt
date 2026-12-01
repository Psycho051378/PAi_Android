package com.pai.android.agent.runtime

import com.pai.android.agent.AgentResponse
import com.pai.android.agent.DecisionEngine
import com.pai.android.agent.SkillRegistry
import com.pai.android.agent.SkillResult
import com.pai.android.agent.ToolRegistry
import com.pai.android.agent.ToolSkillAdapter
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
    private val hybridGateway: HybridModelGateway
) {

    suspend fun execute(
        step: TaskStepSpec,
        request: AgentRunRequest,
        results: Map<String, String>
    ): StepExecution {
        val params = AgentVariableResolver.resolve(step.params, results)
        return try {
            when (step.executor) {
                StepExecutor.LOCAL -> executeHybridLocal(step, params, request, results)
                StepExecutor.CLOUD -> executeHybridCloud(step, params, request, results)
                StepExecutor.SYNTHESIS -> executeHybridSynthesis(step, params, request, results)
                StepExecutor.AUTO, StepExecutor.TOOL -> when (step.skill) {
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
        val system = "Ты выполняешь подзадачу мобильного агента. Опирайся на исходный " +
            "запрос и результаты зависимых шагов. Не выдумывай факты."
        val cloud = hybridGateway.runCloud(prompt, system, maxTokens)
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
        val system = "Ты — управляющая модель. Собери один цельный ответ пользователю " +
            "из результатов шагов. Не перечисляй служебные шаги, не добавляй факты, " +
            "которых нет в результатах. Если часть данных отсутствует — скажи об этом."
        if (step.localOnly) {
            val localOnly = hybridGateway.runLocal(prompt, system, maxTokens)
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
        val cloud = hybridGateway.runCloud(prompt, system, maxTokens)
        if (cloud.isSuccess && cloud.getOrThrow().isNotBlank()) {
            AgentMetrics.cloudStep()
            AgentMetrics.synthesisStep()
            return StepExecution(success = true, output = cloud.getOrThrow())
        }
        AgentMetrics.cloudToLocalFallback()
        val local = hybridGateway.runLocal(prompt, system, maxTokens)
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
        val dependencies = step.dependsOn.mapNotNull { id ->
            results[id]?.takeIf { it.isNotBlank() }?.let { id to it }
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
        val messages = listOf(Message.createUserMessage("agent_step", query))
        val systemPrompt = "Ты выполняешь шаг задачи агента. Ответь по делу и не выдумывай результат."
        val result = if (request.attachments.isNotEmpty()) {
            aiRepository.sendMessageWithAttachments(
                messages = messages,
                attachments = request.attachments,
                systemPrompt = systemPrompt,
                memoryContext = request.context
            )
        } else {
            aiRepository.sendMessage(
                messages = messages,
                systemPrompt = systemPrompt,
                memoryContext = request.context
            )
        }
        return if (result.isSuccess) {
            StepExecution(success = true, output = result.getOrThrow().text)
        } else {
            StepExecution(
                success = false,
                output = "",
                error = result.exceptionOrNull()?.message ?: "AI не ответил"
            )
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
