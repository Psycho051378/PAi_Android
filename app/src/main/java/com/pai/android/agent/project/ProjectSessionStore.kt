package com.pai.android.agent.project

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class ActiveProject(
    val path: String,
    val goal: String,
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * Последний созданный/открытый проект. Нужен, чтобы следующая реплика
 * «исправь игру / добавь управление» относилась к тому же проекту, а не
 * теряла контекст между задачами.
 */
@Singleton
class ProjectSessionStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs = context.getSharedPreferences("project_session", Context.MODE_PRIVATE)
    private val _active = MutableStateFlow(load())
    val active: StateFlow<ActiveProject?> = _active.asStateFlow()

    fun current(): ActiveProject? = _active.value

    fun setActive(path: String, goal: String) {
        val active = ActiveProject(path, goal)
        prefs.edit().putString(KEY_PATH, active.path).putString(KEY_GOAL, active.goal).apply()
        _active.value = active
    }

    fun clearIf(path: String) {
        if (_active.value?.path == path) {
            prefs.edit().remove(KEY_PATH).remove(KEY_GOAL).apply()
            _active.value = null
        }
    }

    private fun load(): ActiveProject? {
        val path = prefs.getString(KEY_PATH, null) ?: return null
        val goal = prefs.getString(KEY_GOAL, null).orEmpty()
        return ActiveProject(path, goal)
    }

    private companion object {
        const val KEY_PATH = "active_path"
        const val KEY_GOAL = "active_goal"
    }
}
