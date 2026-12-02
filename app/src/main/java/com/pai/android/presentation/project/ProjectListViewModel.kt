package com.pai.android.presentation.project

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.pai.android.agent.FileManager
import com.pai.android.agent.project.ProjectPathPolicy
import com.pai.android.agent.project.ProjectSessionStore
import com.pai.android.agent.project.ProjectState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class ProjectSummary(
    val directory: String,
    val goal: String,
    val stack: String,
    val status: String,
    val accepted: Boolean,
    val files: List<String>,
    val issues: List<String> = emptyList(),
    val runtimeVerified: Boolean = false,
    val updatedAt: Long
)

enum class ProjectStatusFilter { ALL, ACCEPTED, REVIEW }

enum class ProjectSort { UPDATED, NAME, STACK }

enum class ProjectGroup { NONE, STACK, STATUS }

data class ProjectListState(
    val loading: Boolean = true,
    val projects: List<ProjectSummary> = emptyList(),
    val activePath: String? = null,
    val query: String = "",
    val statusFilter: ProjectStatusFilter = ProjectStatusFilter.ALL,
    val sort: ProjectSort = ProjectSort.UPDATED,
    val group: ProjectGroup = ProjectGroup.NONE,
    val error: String? = null
) {
    /** Отфильтрованный и отсортированный список для отображения. */
    val visibleProjects: List<ProjectSummary>
        get() = filterAndSort(projects, query, statusFilter, sort)

    /** Список групп: заголовок + проекты. При group=NONE одна безымянная группа. */
    val groupedProjects: List<Pair<String, List<ProjectSummary>>>
        get() {
            val visible = visibleProjects
            return when (group) {
                ProjectGroup.NONE -> listOf("" to visible)
                ProjectGroup.STACK -> visible
                    .groupBy { it.stack.ifBlank { "auto" } }
                    .toSortedMap(String.CASE_INSENSITIVE_ORDER)
                    .map { (stack, items) -> stack to items }
                ProjectGroup.STATUS -> listOf(
                    "accepted" to visible.filter { it.accepted },
                    "review" to visible.filterNot { it.accepted }
                ).filter { it.second.isNotEmpty() }
            }
        }

    companion object {
        fun filterAndSort(
            projects: List<ProjectSummary>,
            query: String,
            statusFilter: ProjectStatusFilter,
            sort: ProjectSort
        ): List<ProjectSummary> {
            val needle = query.trim().lowercase()
            val filtered = projects.asSequence()
                .filter {
                    when (statusFilter) {
                        ProjectStatusFilter.ALL -> true
                        ProjectStatusFilter.ACCEPTED -> it.accepted
                        ProjectStatusFilter.REVIEW -> !it.accepted
                    }
                }
                .filter { project ->
                    needle.isBlank() ||
                        project.goal.lowercase().contains(needle) ||
                        project.stack.lowercase().contains(needle) ||
                        project.files.any { it.lowercase().contains(needle) }
                }
            return when (sort) {
                ProjectSort.UPDATED -> filtered.sortedByDescending { it.updatedAt }
                ProjectSort.NAME -> filtered.sortedWith(
                    compareBy<ProjectSummary, String>(String.CASE_INSENSITIVE_ORDER) { it.goal }
                )
                ProjectSort.STACK -> filtered.sortedWith(
                    compareBy<ProjectSummary, String>(String.CASE_INSENSITIVE_ORDER) {
                        it.stack.ifBlank { "auto" }
                    }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.goal }
                )
            }.toList()
        }
    }
}

@HiltViewModel
class ProjectListViewModel @Inject constructor(
    private val fileManager: FileManager,
    private val projectSessionStore: ProjectSessionStore
) : ViewModel() {

    private val gson = Gson()
    private val _state = MutableStateFlow(ProjectListState())
    val state: StateFlow<ProjectListState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            val projects = withContext(Dispatchers.IO) { loadProjects() }
            _state.update {
                it.copy(
                    loading = false,
                    projects = projects,
                    activePath = projectSessionStore.current()?.path
                )
            }
        }
    }

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    fun setStatusFilter(filter: ProjectStatusFilter) =
        _state.update { it.copy(statusFilter = filter) }

    fun setSort(sort: ProjectSort) = _state.update { it.copy(sort = sort) }

    fun setGroup(group: ProjectGroup) = _state.update { it.copy(group = group) }

    /** Делает проект активным: следующая реплика «исправь…» относится к нему. */
    fun makeActive(project: ProjectSummary) {
        projectSessionStore.setActive(
            project.directory,
            project.goal,
            com.pai.android.agent.DecisionEngine.lastChatId
        )
        _state.update { it.copy(activePath = project.directory) }
    }

    /**
     * Удаляет проект целиком (каталог projects/<slug>) после подтверждения в UI.
     * Наружу workspace путь не выходит — проверка через ProjectPathPolicy.
     */
    fun deleteProject(project: ProjectSummary, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                val safe = ProjectPathPolicy.safeRelativePath(project.directory)
                val valid = safe != null &&
                    safe.startsWith("projects/") &&
                    safe.count { it == '/' } == 1 &&
                    _state.value.projects.any { it.directory == safe }
                if (valid && fileManager.delete(safe!!, recursive = true)) {
                    projectSessionStore.clearIf(safe)
                    true
                } else {
                    false
                }
            }
            if (deleted) {
                val projects = withContext(Dispatchers.IO) { loadProjects() }
                _state.update {
                    it.copy(
                        projects = projects,
                        activePath = projectSessionStore.current()?.path,
                        error = null
                    )
                }
            } else {
                _state.update { it.copy(error = "Не удалось удалить проект") }
            }
            onResult(deleted)
        }
    }

    private fun loadProjects(): List<ProjectSummary> {
        val root = File(fileManager.workspaceRoot, "projects")
        if (!root.isDirectory) return emptyList()
        return root.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { dir ->
                val json = File(dir, "project.json")
                if (!json.isFile) return@mapNotNull null
                runCatching {
                    val state = gson.fromJson(json.readText(), ProjectState::class.java)
                    ProjectSummary(
                        directory = "projects/${dir.name}",
                        goal = state.spec.displayName(),
                        stack = state.spec.stack,
                        status = state.status,
                        accepted = state.accepted,
                        files = state.spec.files.map { it.path },
                        issues = state.acceptanceIssues.take(3),
                        runtimeVerified = state.runtimeVerified,
                        updatedAt = state.updatedAt
                    )
                }.getOrNull()
            }
            ?.sortedByDescending { it.updatedAt }
            .orEmpty()
    }
}
