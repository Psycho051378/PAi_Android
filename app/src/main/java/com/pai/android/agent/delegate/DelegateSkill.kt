package com.pai.android.agent.delegate

import com.pai.android.agent.AgentResponse
import com.pai.android.agent.Intent
import com.pai.android.agent.ReActAgent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillRegistry
import com.pai.android.agent.SkillResult
import com.pai.android.agent.ToolRegistry
import com.pai.android.agent.capability.Capability
import com.pai.android.agent.capability.SkillCapability
import com.pai.android.agent.capability.ToolCapability
import com.pai.android.agent.runtime.AgentActionPolicy
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout

/**
 * Суб-агенты: несколько изолированных ReAct-исполнителей с ограниченным
 * набором инструментов. Основной агент получает их наблюдения и сам
 * синтезирует итог — поэтому контекст не раздувается чужими шагами.
 */
@Singleton
class DelegateSkill @Inject constructor(
    private val reactAgent: ReActAgent,
    private val toolRegistry: ToolRegistry,
    private val skillRegistry: SkillRegistry,
    private val actionPolicy: AgentActionPolicy
) : Skill {

    override val name: String = "delegate"
    override val description: String =
        "Run up to 4 isolated sub-agents in parallel or sequentially. Each gets a goal, " +
            "optional shared context and an allowlist of tools, then returns a compact result. " +
            "Use for independent research branches, source verification or splitting a large " +
            "read-only investigation. The main agent synthesizes the returned observations."

    override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean {
        val command = (params["command"] ?: params["action"])?.toString()?.lowercase()
        return command == name || command == "delegate"
    }

    override fun getToolSchema(): String = """
        {
          "type": "object",
          "properties": {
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
          "required": ["tasks"]
        }
    """.trimIndent()

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val tasks = parseTasks(params)
        if (tasks.isEmpty()) {
            return SkillResult.Error("Укажите tasks — до 4 независимых подзадач")
        }
        if (tasks.size > 4) {
            return SkillResult.Error("Максимум 4 суб-агента за один вызов, получено ${tasks.size}")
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
            return SkillResult.Error(
                "Ни один из запрошенных инструментов/навыков не доступен",
                details = "tools: ${requestedTools.joinToString()}; skills: ${requestedSkills.joinToString()}. " +
                    "Доступные навыки для суб-агентов: ${SUBAGENT_SAFE_SKILLS.sorted().joinToString()}"
            )
        }
        val allowedNames = capabilities.map { it.name }.toSet()
        val goal = params["goal"]?.toString()?.trim().orEmpty()
        val sharedContext = params["context"]?.toString()?.trim().orEmpty().take(4_000)
        val maxSteps = intParam(params, "max_steps")?.coerceIn(5, 30) ?: 12
        val timeoutMs = (intParam(params, "timeout_minutes")?.coerceIn(1, 15) ?: 5) * 60_000L
        val parallel = boolParam(params["parallel"], default = true)
        val context = buildString {
            if (goal.isNotBlank()) appendLine("Overall goal: $goal")
            if (sharedContext.isNotBlank()) {
                appendLine("Shared context:")
                appendLine(sharedContext)
            }
            appendLine("You are one sub-agent. Work only on your subtask, use only the allowed tools, and return a compact factual result with source URLs when available.")
        }.trim()

        val results = if (parallel) {
            supervisorScope {
                tasks.mapIndexed { index, task ->
                    async(Dispatchers.IO) {
                        runOne(index, task, context, capabilities, maxSteps, timeoutMs)
                    }
                }.awaitAll()
            }
        } else {
            tasks.mapIndexed { index, task ->
                runOne(index, task, context, capabilities, maxSteps, timeoutMs)
            }
        }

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
            }
        }.trim()
        return SkillResult.Success(
            message,
            mapOf(
                "count" to results.size,
                "succeeded" to succeeded,
                "allowed_tools" to allowedNames.sorted(),
                "results" to results.map {
                    mapOf(
                        "task" to it.task,
                        "answer" to it.answer.take(6_000),
                        "error" to (it.error ?: "")
                    )
                }
            ),
            ResponseType.TEXT
        )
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
        val error: String? = null
    )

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
