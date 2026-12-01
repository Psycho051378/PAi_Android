package com.pai.android.agent.skills

import com.pai.android.agent.Intent
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Навык агента для самосоздания новых навыков.
 * Вызывается планировщиком как skill_forge; политика рантайма требует
 * подтверждения пользователя до исполнения.
 */
@Singleton
class SkillForgeSkill @Inject constructor(
    private val skillForge: SkillForge
) : Skill {

    override val name: String = "skill_forge"

    override val description: String =
        "Create a new reusable Python skill from a natural-language goal. " +
            "Generates, validates, smoke-tests, signs and registers the skill."

    override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean {
        if (params["command"]?.toString() == name) return true
        val lower = query.lowercase()
        return lower.contains("создай навык") || lower.contains("сделай навык") ||
            lower.contains("new skill") || lower.contains("create skill")
    }

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val goal = params["goal"]?.toString()
            ?: params["query"]?.toString()
            ?: params["description"]?.toString()
            ?: return SkillResult.Error("Не указана цель навыка")
        val nameHint = params["name"]?.toString()
        val outcome = skillForge.forge(goal, nameHint)
        return if (outcome.success) {
            SkillResult.Success(message = outcome.message)
        } else {
            SkillResult.Error(message = outcome.message)
        }
    }
}
