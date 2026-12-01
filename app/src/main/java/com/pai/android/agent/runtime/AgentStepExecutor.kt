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
    private val decisionEngine: DecisionEngine
) {

    suspend fun execute(
        step: TaskStepSpec,
        request: AgentRunRequest,
        results: Map<String, String>
    ): StepExecution {
        val params = AgentVariableResolver.resolve(step.params, results)
        return try {
            when (step.skill) {
                "ai_chat" -> executeChat(params, request)
                "agent_query" -> executeLegacy(params, request)
                else -> executeSkill(step.skill, params)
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
