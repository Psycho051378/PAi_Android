package com.pai.android.agent.runtime

import com.google.gson.Gson
import com.pai.android.agent.SkillRegistry
import com.pai.android.agent.ToolRegistry
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Точечное исправление параметров упавшего шага: manager получает ошибку,
 * текущие параметры и результаты предыдущих шагов и возвращает исправленные
 * параметры. Навык не меняется, опасные/внешние действия не ремонтируются.
 */
@Singleton
class StepRepairPlanner @Inject constructor(
    private val gateway: HybridModelGateway,
    private val skillRegistry: SkillRegistry,
    private val toolRegistry: ToolRegistry,
    private val policy: AgentActionPolicy
) {

    private val gson = Gson()

    fun shouldAttempt(step: TaskStepSpec, execution: StepExecution): Boolean {
        if (step.skill in NON_REPAIRABLE) return false
        if (step.skill.startsWith("project_")) return false
        if (execution.confirmationRequired) return false
        val error = execution.error.orEmpty()
        if (error.isBlank()) return false
        if (CORRECTABLE_MARKERS.none { error.contains(it, ignoreCase = true) }) return false
        val decision = policy.classify(step.skill, step.params)
        return !decision.requiresApproval &&
            decision.effect != StepEffect.EXTERNAL &&
            decision.effect != StepEffect.IRREVERSIBLE
    }

    suspend fun repair(
        step: TaskStepSpec,
        execution: StepExecution,
        results: Map<String, String>,
        request: AgentRunRequest
    ): TaskStepSpec? {
        if (!shouldAttempt(step, execution)) return null
        val available = buildList {
            skillRegistry.getAllSkills().forEach {
                add("- ${it.name}: ${it.description.take(160)}")
            }
            toolRegistry.getAllTools().forEach {
                add("- ${it.name}: ${it.description.take(160)}")
            }
        }.joinToString("\n")
        val previous = buildString {
            var used = 0
            for ((key, value) in results.entries.toList().takeLast(10)) {
                if (used >= 5000) break
                val part = value.take(700)
                appendLine("$key: $part")
                used += part.length
            }
        }
        val prompt = buildString {
            appendLine("Ты исправляешь параметры неудачного шага мобильного агента.")
            appendLine("Запрос пользователя: ${request.query.take(1500)}")
            appendLine("Шаг: ${step.title}")
            appendLine("Навык (менять нельзя): ${step.skill}")
            appendLine("Параметры (JSON): ${gson.toJson(step.params).take(2000)}")
            appendLine("Ошибка: ${execution.error.orEmpty().take(1200)}")
            if (execution.output.isNotBlank()) {
                appendLine("Наблюдение: ${execution.output.take(1500)}")
            }
            appendLine()
            appendLine("Результаты предыдущих шагов:")
            appendLine(previous.ifBlank { "(нет)" })
            appendLine()
            appendLine("Доступные навыки:")
            appendLine(available.take(4000))
            appendLine()
            appendLine("Правила:")
            appendLine("- не меняй skill; исправь только params;")
            appendLine("- file_system: только list_files, read_file, write_file, append_file, create_folder,")
            appendLine("  delete, move, rename, copy, get_file_info, edit_file;")
            appendLine("- memory: только save_fact, search_facts, get_fact, update_fact, delete_fact;")
            appendLine("- для read_file бери точный путь из предыдущего результата ({s1.path}),")
            appendLine("  не передавай весь текст списка файлов;")
            appendLine("- не выдумывай пути и данные;")
            appendLine("- если исправить нельзя, верни retry=false.")
            appendLine()
            appendLine("""Формат: {"retry":true,"params":{...},"reason":"что исправлено"}""")
        }
        val result = gateway.runCloud(
            prompt = prompt,
            systemPrompt = "Return only valid JSON for a corrected tool step.",
            maxTokens = 1024,
            thinkingEnabledOverride = false
        )
        val repair = result.getOrNull()?.let { StepRepairParser.parse(it) } ?: return null
        val params = ToolCommandAliases.normalize(step.skill, repair.params)
        if (params == step.params) return null
        val decision = policy.classify(step.skill, params)
        if (decision.requiresApproval ||
            decision.effect == StepEffect.EXTERNAL ||
            decision.effect == StepEffect.IRREVERSIBLE
        ) {
            return null
        }
        println("[agent] step repair for ${step.skill}: ${repair.reason}")
        return step.copy(
            params = params,
            effect = decision.effect,
            risk = decision.risk
        )
    }

    private companion object {
        val NON_REPAIRABLE = setOf(
            "ai_chat", "agent_query", "project_build", "project_fix", "project_test",
            "python", "skill_forge", "email", "sms", "call", "home"
        )
        val CORRECTABLE_MARKERS = listOf(
            "неизвестн", "unknown", "не указан", "missing", "не найден", "not found",
            "invalid", "некоррект", "параметр", "parameter", "path", "путь",
            "аргумент", "argument", "ожидалось", "expected"
        )
    }
}
