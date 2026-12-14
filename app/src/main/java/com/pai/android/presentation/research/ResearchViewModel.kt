package com.pai.android.presentation.research

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pai.android.agent.research.ResearchBrief
import com.pai.android.agent.research.ReportRenderer
import com.pai.android.agent.research.ResearchRepository
import com.pai.android.agent.research.ResearchReportStyle
import com.pai.android.agent.research.ResearchSession
import com.pai.android.agent.research.ResearchStatus
import com.pai.android.agent.research.ResearchSummary
import com.pai.android.worker.ResearchWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ResearchUiState(
    val sessions: List<ResearchSummary> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class ResearchViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: ResearchRepository,
    private val reportRenderer: ReportRenderer
) : ViewModel() {

    private val _state = MutableStateFlow(ResearchUiState())
    val state: StateFlow<ResearchUiState> = _state.asStateFlow()

    private val _details = MutableStateFlow<ResearchSession?>(null)
    val details: StateFlow<ResearchSession?> = _details.asStateFlow()

    init {
        refresh()
        viewModelScope.launch {
            while (true) {
                delay(2_500)
                if (_state.value.sessions.any {
                        it.status == ResearchStatus.QUEUED || it.status == ResearchStatus.RUNNING
                    }
                ) {
                    loadSessions()
                    _details.value?.let { current ->
                        withContext(Dispatchers.IO) {
                            repository.load(current.id)
                        }?.let { _details.value = it }
                    }
                }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch { loadSessions() }
    }

    private suspend fun loadSessions() {
        _state.update { it.copy(loading = true) }
        val sessions = withContext(Dispatchers.IO) { repository.listSummaries() }
        _state.update { it.copy(sessions = sessions, loading = false, error = null) }
    }

    fun start(
        question: String,
        depth: String,
        formats: List<String>,
        includeLocalRag: Boolean = false,
        style: String = ResearchReportStyle.EDITORIAL
    ) {
        if (question.isBlank()) return
        viewModelScope.launch {
            val session = withContext(Dispatchers.IO) {
                repository.create(
                    ResearchBrief(
                        question = question.trim(),
                        depth = depth,
                        formats = formats.ifEmpty { listOf("md", "html", "docx") },
                        includeLocalRag = includeLocalRag,
                        reportStyle = ResearchReportStyle.normalize(style)
                    )
                )
            }
            ResearchWorker.enqueue(context, session.id)
            loadSessions()
        }
    }

    fun cancel(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                ResearchWorker.cancel(context, id)
                repository.load(id)?.let { session ->
                    repository.save(
                        session.copy(
                            status = ResearchStatus.CANCELLED,
                            message = "Исследование отменено",
                            finishedAt = System.currentTimeMillis()
                        )
                    )
                }
            }
            loadSessions()
        }
    }

    fun retry(id: String) {
        viewModelScope.launch {
            val session = withContext(Dispatchers.IO) { repository.load(id) } ?: return@launch
            val reset = session.copy(
                status = ResearchStatus.QUEUED,
                stage = com.pai.android.agent.research.ResearchStage.BRIEF,
                progress = 0f,
                message = "Повторный запуск",
                error = null,
                updatedAt = System.currentTimeMillis()
            )
            withContext(Dispatchers.IO) {
                repository.save(reset)
                ResearchWorker.enqueue(context, id)
            }
            loadSessions()
        }
    }

    fun revise(id: String, instructions: String) {
        if (instructions.isBlank()) return
        viewModelScope.launch {
            val session = withContext(Dispatchers.IO) { repository.load(id) } ?: return@launch
            val queued = session.copy(
                status = ResearchStatus.QUEUED,
                stage = com.pai.android.agent.research.ResearchStage.DRAFT,
                progress = 0f,
                message = "Доработка отчёта",
                error = null,
                updatedAt = System.currentTimeMillis()
            )
            withContext(Dispatchers.IO) {
                repository.save(queued)
                ResearchWorker.enqueueRevision(context, id, instructions.trim())
            }
            loadSessions()
        }
    }

    fun restyle(id: String, style: String) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                val session = repository.load(id) ?: return@withContext null
                if (session.report == null) return@withContext null
                val normalized = ResearchReportStyle.normalize(style)
                if (ResearchReportStyle.normalize(session.brief.reportStyle) == normalized &&
                    session.reports.isNotEmpty()
                ) {
                    return@withContext session
                }
                val version = session.revisions.orEmpty().maxOfOrNull { it.version } ?: 1
                val resaved = session.copy(
                    brief = session.brief.copy(reportStyle = normalized),
                    updatedAt = System.currentTimeMillis()
                )
                val rendered = reportRenderer.renderAll(resaved, version = version)
                if (rendered.reports.isEmpty()) return@withContext null
                val saved = resaved.copy(reports = session.reports + rendered.reports)
                repository.save(saved)
                saved
            }
            if (updated != null) {
                _details.value = updated
                loadSessions()
            } else {
                _state.update { it.copy(error = "Не удалось изменить оформление") }
            }
        }
    }

    fun exportZip(id: String, onReady: (String) -> Unit) {
        viewModelScope.launch {
            val path = withContext(Dispatchers.IO) {
                repository.exportZip(id)?.let { repository.relativeToWorkspace(it) }
            }
            if (path != null) {
                onReady(path)
            } else {
                _state.update { it.copy(error = "Не удалось собрать ZIP") }
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                ResearchWorker.cancel(context, id)
                repository.delete(id)
            }
            loadSessions()
        }
    }

    fun openDetails(id: String) {
        viewModelScope.launch {
            _details.value = withContext(Dispatchers.IO) { repository.load(id) }
        }
    }

    fun closeDetails() {
        _details.value = null
    }
}
