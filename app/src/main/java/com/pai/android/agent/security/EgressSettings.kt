package com.pai.android.agent.security

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Грубый, но честный сетевой предохранитель для агента.
 *
 * Пользователь может запретить навыки, которые по своей природе ходят в
 * интернет. Локальные навыки (файлы, данные, OCR, память) продолжают
 * работать. Это не sandbox: код навыка всё равно может иметь свой HTTP-клиент,
 * поэтому Python дополнительно требует allow_network.
 */
@Singleton
class EgressSettings @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs = context.getSharedPreferences("egress_prefs", Context.MODE_PRIVATE)

    val networkSkillsEnabled: Boolean
        get() = prefs.getBoolean(KEY_NETWORK, true)

    fun setNetworkSkillsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_NETWORK, enabled).apply()
    }

    fun allows(skill: String): Boolean =
        NetworkEgressPolicy.allows(skill, networkSkillsEnabled)

    companion object {
        private const val KEY_NETWORK = "network_skills_enabled"
    }
}

object NetworkEgressPolicy {
    private val NETWORK_SKILLS = setOf(
        "web_search", "web_fetch", "browser", "email", "maps", "weather",
        "deep_research", "delegate", "skill_forge"
    )

    fun isNetworkSkill(skill: String): Boolean {
        val name = skill.trim().lowercase().removePrefix("tool_")
        return name in NETWORK_SKILLS || name.startsWith("mcp_") || name.startsWith("ext_")
    }

    fun allows(skill: String, networkEnabled: Boolean): Boolean =
        networkEnabled || !isNetworkSkill(skill)
}
