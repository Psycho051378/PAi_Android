package com.pai.android.presentation.agent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pai.android.data.model.AgentStepEntity
import com.pai.android.data.model.AgentTaskEntity
import com.pai.android.data.repository.AgentTaskRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AgentTaskHistoryState(
    val tasks: List<AgentTaskEntity> = emptyList(),
    val selected: AgentTaskEntity? = null,
    val steps: List<AgentStepEntity> = emptyList()
)

/**
 * История задач агента из durable-журнала: план, шаги, evidence, ошибки.
 */
@HiltViewModel
class AgentTaskHistoryViewModel @Inject constructor(
    private val repository: AgentTaskRepository
) : ViewModel() {

    private val _state = MutableStateFlow(AgentTaskHistoryState())
    val state: StateFlow<AgentTaskHistoryState> = _state.asStateFlow()

    private var stepsJob: Job? = null

    init {
        viewModelScope.launch {
            repository.observeRecent(50).collect { tasks ->
                _state.update { it.copy(tasks = tasks) }
            }
        }
    }

    fun select(task: AgentTaskEntity) {
        _state.update { it.copy(selected = task, steps = emptyList()) }
        stepsJob?.cancel()
        stepsJob = viewModelScope.launch {
            repository.observeSteps(task.id).collect { steps ->
                _state.update { it.copy(steps = steps) }
            }
        }
    }

    fun clearSelection() {
        stepsJob?.cancel()
        stepsJob = null
        _state.update { it.copy(selected = null, steps = emptyList()) }
    }

    fun delete(task: AgentTaskEntity) {
        viewModelScope.launch {
            repository.deleteTask(task.id)
            if (_state.value.selected?.id == task.id) clearSelection()
        }
    }

    /** Удаляет COMPLETED/FAILED/CANCELLED; активные задачи остаются. */
    fun deleteFinished() {
        viewModelScope.launch {
            repository.deleteFinishedTasks()
            clearSelection()
        }
    }
}
