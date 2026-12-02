package com.pai.android.agent.runtime

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName

/**
 * Чистый разбор плана гибридного оркестратора.
 *
 * План приходит JSON-ом, а не свободным текстом. Парсер проверяет id,
 * зависимости, циклы, известные навыки, наличие финальной synthesis-стадии
 * и порядок выполнения (топологическая сортировка).
 */
object HybridPlanParser {

    private const val MAX_STEPS = 8

    data class StepDraft(
        val id: String,
        val kind: String,
        val skill: String?,
        val goal: String,
        val params: Map<String, Any>,
        val dependsOn: List<String>,
        val localOnly: Boolean,
        val maxTokens: Int,
        val output: String? = null
    )

    data class Result(
        val goal: String,
        val steps: List<StepDraft>,
        val reasoning: String
    )

    private data class RawPlan(
        val goal: String? = null,
        val reasoning: String? = null,
        val steps: List<RawStep>? = null
    )

    private data class RawStep(
        val id: String? = null,
        val kind: String? = null,
        val skill: String? = null,
        val goal: String? = null,
        val description: String? = null,
        val params: Map<String, Any>? = null,
        @SerializedName("depends_on") val dependsOn: List<String>? = null,
        @SerializedName("local_only") val localOnly: Boolean? = null,
        @SerializedName("max_tokens") val maxTokens: Int? = null,
        val output: String? = null
    )

    fun parse(
        jsonText: String,
        fallbackGoal: String,
        knownSkills: Set<String>,
        localAvailable: Boolean
    ): Result? {
        val json = extractJson(jsonText) ?: return null
        val raw = runCatching { Gson().fromJson(json, RawPlan::class.java) }.getOrNull() ?: return null
        val rawSteps = raw.steps.orEmpty()
        if (rawSteps.isEmpty() || rawSteps.size > MAX_STEPS) return null

        val drafts = mutableListOf<StepDraft>()
        val ids = mutableSetOf<String>()
        for ((position, step) in rawSteps.withIndex()) {
            val id = step.id?.trim()?.takeIf { it.isNotBlank() } ?: "s${position + 1}"
            if (!ids.add(id)) return null
            val kind = step.kind?.trim()?.lowercase().orEmpty()
            val goal = (step.goal ?: step.description)?.trim().orEmpty()
            if (goal.isBlank()) return null

            val normalizedKind = when (kind) {
                "tool", "skill" -> "tool"
                "local", "local_model" -> "local"
                "cloud", "network", "network_model" -> "cloud"
                "synthesis", "synthesize", "final" -> "synthesis"
                else -> {
                    // Планировщик мог не указать kind: шаг с навыком — tool,
                    // иначе это обычный облачный шаг.
                    if (!step.skill.isNullOrBlank()) "tool" else "cloud"
                }
            }
            if (normalizedKind == "tool") {
                val skill = step.skill?.trim().orEmpty()
                if (skill.isBlank() || skill !in knownSkills) return null
            }
            if (normalizedKind == "local" && !localAvailable) {
                if (step.localOnly == true) return null
                // Приватность не нарушаем: local-only шаг без модели не
                // деградирует в облако.
            }

            val dependsOn = step.dependsOn.orEmpty()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
            drafts += StepDraft(
                id = id,
                kind = if (normalizedKind == "local" && !localAvailable) "cloud" else normalizedKind,
                skill = step.skill?.trim()?.takeIf { it.isNotBlank() },
                goal = goal,
                params = step.params.orEmpty(),
                dependsOn = dependsOn,
                localOnly = step.localOnly == true,
                maxTokens = (step.maxTokens ?: 768).coerceIn(128, 4096),
                output = step.output
            )
        }

        // Все зависимости должны существовать.
        val allIds = drafts.map { it.id }.toSet()
        if (drafts.any { draft -> draft.dependsOn.any { it !in allIds } }) return null
        if (drafts.count { it.kind == "synthesis" } > 1) return null

        // synthesis обязателен: если менеджер его не добавил — добавляем сами.
        var steps = drafts.toMutableList()
        if (steps.none { it.kind == "synthesis" }) {
            val nonSynthesis = steps.map { it.id }
            steps += StepDraft(
                id = uniqueId("synthesis", allIds),
                kind = "synthesis",
                skill = null,
                goal = "Собери один цельный ответ для пользователя из результатов шагов.",
                params = emptyMap(),
                dependsOn = nonSynthesis,
                localOnly = false,
                maxTokens = 1024
            )
        }
        val synthesis = steps.lastOrNull { it.kind == "synthesis" } ?: return null
        if (steps.size > MAX_STEPS) return null
        val nonSynthesisIds = steps.filter { it.kind != "synthesis" }.map { it.id }
        steps = steps.map { draft ->
            if (draft.id == synthesis.id) {
                draft.copy(dependsOn = (draft.dependsOn + nonSynthesisIds).distinct())
            } else {
                draft
            }
        }.toMutableList()

        if (hasCycle(steps)) return null
        val ordered = topologicalOrder(steps) ?: return null
        return Result(
            goal = raw.goal?.trim()?.takeIf { it.isNotBlank() } ?: fallbackGoal,
            steps = ordered,
            reasoning = raw.reasoning.orEmpty()
        )
    }

    private fun uniqueId(base: String, used: Set<String>): String {
        if (base !in used) return base
        var i = 2
        while ("$base$i" in used) i++
        return "$base$i"
    }

    private fun hasCycle(steps: List<StepDraft>): Boolean =
        topologicalOrder(steps) == null

    private fun topologicalOrder(steps: List<StepDraft>): List<StepDraft>? {
        val byId = steps.associateBy { it.id }
        val state = mutableMapOf<String, Int>() // 0 unvisited, 1 visiting, 2 done
        val order = mutableListOf<StepDraft>()

        fun visit(id: String): Boolean {
            when (state[id]) {
                1 -> return false
                2 -> return true
            }
            val step = byId[id] ?: return false
            state[id] = 1
            for (dependency in step.dependsOn) {
                if (!visit(dependency)) return false
            }
            state[id] = 2
            order += step
            return true
        }

        for (step in steps) {
            if (!visit(step.id)) return null
        }
        // synthesis всегда последним
        val synthesis = order.filter { it.kind == "synthesis" }
        val rest = order.filter { it.kind != "synthesis" }
        return rest + synthesis
    }

    private fun extractJson(text: String): String? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return text.substring(start, end + 1)
    }
}
