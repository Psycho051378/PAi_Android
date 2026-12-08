package com.pai.android.agent.permissions

import android.content.Context
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Хранит правила областей в SharedPreferences.
 *
 * JSON-формат выбран намеренно: правила — небольшая конфигурация, а не
 * поток данных, поэтому отдельная таблица и миграция Room здесь не нужны.
 */
@Singleton
class ScopedPermissionStore @Inject constructor(
    @ApplicationContext context: Context
) {
    companion object {
        private const val PREFS = "agent_permission_scopes"
        private const val KEY_RULES = "rules"
        private const val KEY_PRESET = "preset"
    }

    private data class Snapshot(val rules: List<PermissionRule>? = null)

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val gson = Gson()

    @Synchronized
    fun rules(): List<PermissionRule> {
        val raw = prefs.getString(KEY_RULES, null) ?: return emptyList()
        return runCatching {
            gson.fromJson(raw, Snapshot::class.java)?.rules.orEmpty()
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun activeRules(now: Long = System.currentTimeMillis()): List<PermissionRule> =
        rules().filter { it.isActive(now) }

    @Synchronized
    fun preset(): PermissionPreset {
        val raw = prefs.getString(KEY_PRESET, null)
        return PermissionPreset.entries.firstOrNull { it.id == raw } ?: PermissionPreset.CUSTOM
    }

    @Synchronized
    fun save(rule: PermissionRule) {
        val existing = rules().firstOrNull { it.id == rule.id }
        val merged = if (existing != null && rule.priority == 0) {
            rule.copy(priority = existing.priority)
        } else {
            rule
        }
        val next = rules().filterNot { it.id == rule.id } + merged
        persist(next)
    }

    @Synchronized
    fun add(
        domain: String,
        resourcePattern: String,
        actions: Set<String>,
        effect: PermissionEffect,
        label: String,
        taskId: String? = null,
        expiresAt: Long? = null,
        priority: Int = 10
    ): PermissionRule {
        val rule = PermissionRule(
            domain = domain,
            resourcePattern = resourcePattern.ifBlank { "*" },
            actions = actions.map { it.lowercase() }.toSet(),
            effect = effect,
            label = label,
            taskId = taskId,
            expiresAt = expiresAt,
            source = "user",
            priority = priority
        )
        save(rule)
        return rule
    }

    @Synchronized
    fun delete(ruleId: String) {
        persist(rules().filterNot { it.id == ruleId })
    }

    @Synchronized
    fun applyPreset(preset: PermissionPreset) {
        val userRules = rules().filter { it.source != "preset" }
        persist(userRules + PermissionPresets.rules(preset))
        prefs.edit().putString(KEY_PRESET, preset.id).apply()
    }

    @Synchronized
    fun clearExpired(now: Long = System.currentTimeMillis()) {
        persist(rules().filter { it.isActive(now) })
    }

    @Synchronized
    fun deleteTaskRules(taskId: String) {
        persist(rules().filterNot { it.taskId == taskId })
    }

    private fun persist(rules: List<PermissionRule>) {
        prefs.edit()
            .putString(KEY_RULES, gson.toJson(Snapshot(rules)))
            .apply()
    }
}
