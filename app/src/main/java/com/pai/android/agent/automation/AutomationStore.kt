package com.pai.android.agent.automation

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Простое JSON-хранилище правил автоматизации. */
@Singleton
class AutomationStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs = context.getSharedPreferences("automation_rules", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val lock = Any()

    fun rules(): List<AutomationRule> = synchronized(lock) { decode() }

    fun rule(id: String): AutomationRule? = rules().firstOrNull { it.id == id }

    fun save(rules: List<AutomationRule>) {
        synchronized(lock) {
            prefs.edit()
                .putString(KEY_RULES, gson.toJson(rules))
                .apply()
        }
    }

    fun upsert(rule: AutomationRule): AutomationRule {
        val current = rules().toMutableList()
        val index = current.indexOfFirst { it.id == rule.id }
        if (index >= 0) current[index] = rule else current.add(rule)
        save(current)
        return rule
    }

    fun remove(id: String): Boolean {
        val current = rules().toMutableList()
        val removed = current.removeAll { it.id == id }
        if (removed) save(current)
        return removed
    }

    private fun decode(): List<AutomationRule> {
        val raw = prefs.getString(KEY_RULES, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<AutomationRule>>() {}.type
            gson.fromJson<List<AutomationRule>>(raw, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        private const val KEY_RULES = "rules"
    }
}
