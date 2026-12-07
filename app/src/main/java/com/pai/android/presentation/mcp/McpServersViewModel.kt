package com.pai.android.presentation.mcp

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pai.android.R
import com.pai.android.agent.mcp.McpClientManager
import com.pai.android.agent.mcp.McpConfigStore
import com.pai.android.agent.mcp.McpServerView
import com.pai.android.agent.tools.LocaleManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class McpServersUiState(
    val servers: List<McpServerView> = emptyList(),
    val busy: Boolean = false,
    val message: String? = null,
    val error: String? = null
)

@HiltViewModel
class McpServersViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: McpConfigStore,
    private val manager: McpClientManager
) : ViewModel() {

    private val _state = MutableStateFlow(McpServersUiState(servers = loadViews()))
    val state: StateFlow<McpServersUiState> = _state.asStateFlow()
    private val strings = LocaleManager(context).applyLocale(context)

    private fun loadViews(): List<McpServerView> =
        store.servers().map { config ->
            McpServerView(config, store.toolsFor(config.id))
        }

    fun save(
        id: String?,
        name: String,
        url: String,
        authHeader: String,
        authValue: String?,
        enabled: Boolean,
        onSuccess: () -> Unit
    ) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null, error = null) }
            try {
                val config = withContext(Dispatchers.IO) {
                    store.save(name, url, authHeader, authValue, enabled, id)
                }
                manager.invalidate(config.id)
                val refreshError = if (config.enabled) {
                    withContext(Dispatchers.IO) { manager.refreshServer(config.id) }
                } else {
                    null
                }
                _state.update {
                    it.copy(
                        busy = false,
                        servers = loadViews(),
                        message = strings.getString(R.string.mcp_saved),
                        error = refreshError
                    )
                }
                onSuccess()
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        busy = false,
                        error = e.message ?: e.javaClass.simpleName
                    )
                }
            }
        }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null, error = null) }
            withContext(Dispatchers.IO) { store.setEnabled(id, enabled) }
            manager.invalidate(id)
            val error = if (enabled) {
                withContext(Dispatchers.IO) { manager.refreshServer(id) }
            } else {
                manager.registerCachedTools()
                null
            }
            _state.update {
                it.copy(busy = false, servers = loadViews(), error = error)
            }
        }
    }

    fun delete(id: String) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null, error = null) }
            withContext(Dispatchers.IO) { store.delete(id) }
            manager.invalidate(id)
            manager.registerCachedTools()
            _state.update {
                it.copy(
                    busy = false,
                    servers = loadViews(),
                    message = strings.getString(R.string.mcp_deleted)
                )
            }
        }
    }

    fun refresh(id: String) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null, error = null) }
            val error = withContext(Dispatchers.IO) { manager.refreshServer(id) }
            val tools = store.toolsFor(id).size
            _state.update {
                it.copy(
                    busy = false,
                    servers = loadViews(),
                    message = if (error == null) {
                        strings.getString(R.string.mcp_synced, tools)
                    } else null,
                    error = error
                )
            }
        }
    }

    fun refreshAll() {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null, error = null) }
            val results = withContext(Dispatchers.IO) { manager.refreshAll() }
            val firstError = results.values.firstOrNull { !it.isNullOrBlank() }
            val totalTools = store.allTools().size
            _state.update {
                it.copy(
                    busy = false,
                    servers = loadViews(),
                    message = if (firstError == null) {
                        strings.getString(R.string.mcp_synced, totalTools)
                    } else null,
                    error = firstError
                )
            }
        }
    }

    fun test(id: String) {
        if (_state.value.busy) return
        val config = store.server(id) ?: return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null, error = null) }
            val result = withContext(Dispatchers.IO) {
                manager.testServer(
                    name = config.name,
                    url = config.url,
                    authHeader = config.authHeader,
                    authValue = null,
                    serverId = config.id
                )
            }
            _state.update {
                it.copy(
                    busy = false,
                    message = result.getOrNull()?.let { tools ->
                        strings.getString(R.string.mcp_synced, tools.size)
                    },
                    error = result.exceptionOrNull()?.message
                )
            }
        }
    }

    fun consumeNotice() {
        _state.update { it.copy(message = null, error = null) }
    }
}
