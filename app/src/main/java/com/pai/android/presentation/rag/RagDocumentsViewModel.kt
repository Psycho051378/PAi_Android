package com.pai.android.presentation.rag

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pai.android.R
import com.pai.android.agent.rag.RagIndexer
import com.pai.android.agent.rag.RagSettings
import com.pai.android.agent.tools.LocaleManager
import com.pai.android.data.model.RagDocumentEntity
import com.pai.android.data.model.RagHit
import com.pai.android.data.repository.RagRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class RagUiState(
    val busy: Boolean = false,
    val searching: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val results: List<RagHit> = emptyList(),
    val searched: Boolean = false
)

@HiltViewModel
class RagDocumentsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: RagRepository,
    private val indexer: RagIndexer,
    private val settings: RagSettings
) : ViewModel() {

    val documents: StateFlow<List<RagDocumentEntity>> =
        repository.observeDocuments().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    private val _state = MutableStateFlow(RagUiState())
    val state: StateFlow<RagUiState> = _state.asStateFlow()
    private val strings = LocaleManager(context).applyLocale(context)

    private val _autoEnabled = MutableStateFlow(settings.autoContextEnabled)
    val autoEnabled: StateFlow<Boolean> = _autoEnabled.asStateFlow()

    fun setAutoEnabled(enabled: Boolean) {
        settings.autoContextEnabled = enabled
        _autoEnabled.value = enabled
    }

    fun indexMemory() {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null, error = null) }
            val result = withContext(Dispatchers.IO) { indexer.indexMemory() }
            _state.update {
                it.copy(
                    busy = false,
                    message = if (result.success) {
                        strings.getString(R.string.rag_indexed_memory, result.chunks)
                    } else null,
                    error = if (result.success) null else result.error
                )
            }
        }
    }

    fun indexFolder(path: String) {
        if (_state.value.busy) return
        val target = path.trim().ifBlank { "documents" }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null, error = null) }
            val result = withContext(Dispatchers.IO) { indexer.indexFolder(target) }
            _state.update {
                it.copy(
                    busy = false,
                    message = if (result.indexed > 0) {
                        strings.getString(R.string.rag_indexed_folder, result.indexed, result.chunks)
                    } else null,
                    error = if (result.indexed > 0) {
                        result.errors.firstOrNull()
                    } else {
                        result.errors.firstOrNull()
                            ?: strings.getString(R.string.rag_nothing_indexed)
                    }
                )
            }
        }
    }

    fun indexUri(uri: Uri) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null, error = null) }
            val result = withContext(Dispatchers.IO) { indexer.indexUri(uri) }
            _state.update {
                it.copy(
                    busy = false,
                    message = if (result.success) {
                        strings.getString(
                            R.string.rag_indexed_file,
                            result.document?.title.orEmpty(),
                            result.chunks
                        )
                    } else null,
                    error = if (result.success) null else result.error
                )
            }
        }
    }

    fun search(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank() || _state.value.searching) return
        viewModelScope.launch {
            _state.update { it.copy(searching = true, error = null) }
            val hits = try {
                withContext(Dispatchers.IO) { repository.search(trimmed, limit = 5) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            _state.update {
                it.copy(searching = false, results = hits, searched = true)
            }
        }
    }

    fun deleteDocument(id: String) {
        viewModelScope.launch {
            repository.deleteDocument(id)
            _state.update { it.copy(message = strings.getString(R.string.rag_deleted)) }
        }
    }

    fun clear() {
        viewModelScope.launch {
            repository.clear()
            _state.update {
                it.copy(
                    message = strings.getString(R.string.rag_cleared),
                    results = emptyList(),
                    searched = false
                )
            }
        }
    }

    fun consumeNotice() {
        _state.update { it.copy(message = null, error = null) }
    }
}
