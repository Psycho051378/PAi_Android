package com.pai.android.presentation.files

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pai.android.agent.FileManager
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Навигация по рабочей папке агента (workspace). */
@HiltViewModel
class FileBrowserViewModel @Inject constructor(
    private val fileManager: FileManager
) : ViewModel() {

    data class Entry(
        val path: String,
        val name: String,
        val size: Long,
        val isDirectory: Boolean,
        val lastModified: Long
    )

    data class UiState(
        val path: String = "",
        val entries: List<Entry> = emptyList(),
        val loading: Boolean = true
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        open("")
    }

    fun open(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val normalized = path.trim().trim('/')
            _state.value = _state.value.copy(path = normalized, loading = true)
            val entries = fileManager.listFiles(normalized, recursive = false)
                .asSequence()
                .filter { !it.name.startsWith(".") }
                .map {
                    Entry(
                        path = it.path,
                        name = it.name,
                        size = it.size,
                        isDirectory = it.isDirectory,
                        lastModified = it.lastModified
                    )
                }
                .sortedWith(
                    compareByDescending<Entry> { it.isDirectory }
                        .thenBy { it.name.lowercase() }
                )
                .toList()
            _state.value = UiState(
                path = normalized,
                entries = entries,
                loading = false
            )
        }
    }

    fun up() {
        val current = _state.value.path
        if (current.isBlank()) return
        open(current.substringBeforeLast('/', ""))
    }
}
