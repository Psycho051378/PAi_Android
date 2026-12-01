package com.pai.android.presentation.project

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.pai.android.agent.FileManager
import com.pai.android.agent.project.ProjectState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    val updatedAt: Long
)

data class ProjectListState(
    val loading: Boolean = true,
    val projects: List<ProjectSummary> = emptyList(),
    val error: String? = null
)

@HiltViewModel
class ProjectListViewModel @Inject constructor(
    private val fileManager: FileManager
) : ViewModel() {

    private val gson = Gson()
    private val _state = MutableStateFlow(ProjectListState())
    val state: StateFlow<ProjectListState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            val projects = withContext(Dispatchers.IO) { loadProjects() }
            _state.value = ProjectListState(loading = false, projects = projects)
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
                        goal = state.spec.goal,
                        stack = state.spec.stack,
                        status = state.status,
                        accepted = state.accepted,
                        files = state.spec.files.map { it.path },
                        updatedAt = state.updatedAt
                    )
                }.getOrNull()
            }
            ?.sortedByDescending { it.updatedAt }
            .orEmpty()
    }
}
