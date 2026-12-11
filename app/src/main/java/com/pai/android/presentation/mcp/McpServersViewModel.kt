package com.pai.android.presentation.mcp

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pai.android.R
import com.pai.android.agent.mcp.McpClientManager
import com.pai.android.agent.mcp.McpConfigStore
import com.pai.android.agent.mcp.McpOAuthManager
import com.pai.android.agent.mcp.McpServerController
import com.pai.android.agent.mcp.McpServerView
import com.pai.android.agent.mcp.McpToolInfo
import com.pai.android.agent.tools.LocaleManager
import com.pai.android.agent.ToolResult
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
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

data class PhoneMcpServerUi(
    val running: Boolean = false,
    val port: Int = 0,
    val bindLan: Boolean = false,
    val requests: Long = 0,
    val tokenMasked: String = "",
    val startedAt: Long = 0,
    val endpoints: List<String> = emptyList()
)

data class McpServersUiState(
    val servers: List<McpServerView> = emptyList(),
    val phoneServer: PhoneMcpServerUi = PhoneMcpServerUi(),
    val busy: Boolean = false,
    val message: String? = null,
    val error: String? = null
)

data class McpToolTestUi(
    val tool: McpToolInfo,
    val running: Boolean = false,
    val result: String? = null,
    val error: String? = null
)

@HiltViewModel
class McpServersViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: McpConfigStore,
    private val manager: McpClientManager,
    private val oauth: McpOAuthManager,
    private val phoneServer: McpServerController
) : ViewModel() {

    private val _state = MutableStateFlow(
        McpServersUiState(
            servers = loadViews(),
            phoneServer = phoneServerUi()
        )
    )
    val state: StateFlow<McpServersUiState> = _state.asStateFlow()
    private val strings = LocaleManager(context).applyLocale(context)

    private val _toolTest = MutableStateFlow<McpToolTestUi?>(null)
    val toolTest: StateFlow<McpToolTestUi?> = _toolTest.asStateFlow()

    init {
        viewModelScope.launch {
            oauth.events.collect { event ->
                if (event == null) return@collect
                oauth.consumeEvent()
                if (event.success) {
                    val error = withContext(Dispatchers.IO) {
                        manager.invalidate(event.serverId)
                        manager.refreshServer(event.serverId)
                    }
                    _state.update {
                        it.copy(
                            busy = false,
                            servers = loadViews(),
                            message = strings.getString(R.string.mcp_oauth_connected),
                            error = error
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            busy = false,
                            error = event.error ?: strings.getString(R.string.mcp_oauth_failed)
                        )
                    }
                }
            }
        }
    }

    fun openToolTest(info: McpToolInfo) {
        _toolTest.value = McpToolTestUi(info)
    }

    fun closeToolTest() {
        _toolTest.value = null
    }

    fun runToolTest(info: McpToolInfo, argsJson: String) {
        if (_toolTest.value?.running == true) return
        val args = try {
            Gson().fromJson<Map<String, Any>>(
                argsJson.ifBlank { "{}" },
                object : TypeToken<Map<String, Any>>() {}.type
            ) ?: emptyMap()
        } catch (e: Exception) {
            _toolTest.value = McpToolTestUi(
                tool = info,
                error = strings.getString(R.string.mcp_test_invalid_json)
            )
            return
        }
        viewModelScope.launch {
            _toolTest.value = McpToolTestUi(tool = info, running = true)
            val result = withContext(Dispatchers.IO) {
                manager.callTool(info, args)
            }
            _toolTest.value = when (result) {
                is ToolResult.Success -> McpToolTestUi(
                    tool = info,
                    result = result.output.take(6000)
                )
                is ToolResult.Error -> McpToolTestUi(
                    tool = info,
                    error = result.error.take(2000)
                )
                is ToolResult.ConfirmationRequired -> McpToolTestUi(
                    tool = info,
                    error = result.question
                )
            }
        }
    }

    fun refreshPhoneServerStatus() {
        _state.update { it.copy(phoneServer = phoneServerUi()) }
    }

    fun startPhoneServer(bindLan: Boolean) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                phoneServer.start(McpServerController.DEFAULT_PORT, bindLan)
            }
            _state.update {
                it.copy(
                    phoneServer = phoneServerUi(),
                    message = if (result.isSuccess) {
                        strings.getString(
                            if (bindLan) R.string.mcp_phone_started_lan
                            else R.string.mcp_phone_started
                        )
                    } else {
                        null
                    },
                    error = result.exceptionOrNull()?.let { error ->
                        strings.getString(
                            R.string.mcp_phone_start_failed,
                            error.message ?: error.javaClass.simpleName
                        )
                    }
                )
            }
        }
    }

    fun stopPhoneServer() {
        viewModelScope.launch {
            val stopped = withContext(Dispatchers.IO) { phoneServer.stop() }
            _state.update {
                it.copy(
                    phoneServer = phoneServerUi(),
                    message = if (stopped) {
                        strings.getString(R.string.mcp_phone_stopped_message)
                    } else {
                        null
                    },
                    error = null
                )
            }
        }
    }

    fun currentPhoneServerToken(): String = phoneServer.currentToken()

    private fun phoneServerUi(): PhoneMcpServerUi {
        val status = phoneServer.status()
        return PhoneMcpServerUi(
            running = status.running,
            port = status.port,
            bindLan = status.bindLan,
            requests = status.requests,
            tokenMasked = status.tokenMasked,
            startedAt = status.startedAt,
            endpoints = status.endpoints
        )
    }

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
        oauthEnabled: Boolean,
        oauthScopes: String,
        onSuccess: () -> Unit
    ) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null, error = null) }
            try {
                val config = withContext(Dispatchers.IO) {
                    store.save(
                        name, url, authHeader, authValue, enabled, id,
                        oauthEnabled, oauthScopes
                    )
                }
                manager.invalidate(config.id)
                val refreshError = if (config.enabled && (!oauthEnabled || config.hasOAuthSession)) {
                    withContext(Dispatchers.IO) { manager.refreshServer(config.id) }
                } else {
                    null
                }
                _state.update {
                    it.copy(
                        busy = false,
                        servers = loadViews(),
                        message = if (oauthEnabled && !config.hasOAuthSession) {
                            strings.getString(R.string.mcp_oauth_connect_hint)
                        } else {
                            strings.getString(R.string.mcp_saved)
                        },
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

    fun startOAuth(serverId: String) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null, error = null) }
            try {
                val start = withContext(Dispatchers.IO) { oauth.begin(serverId) }
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(start.authorizationUrl))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                _state.update {
                    it.copy(
                        busy = false,
                        message = strings.getString(R.string.mcp_oauth_browser_hint)
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        busy = false,
                        error = e.message ?: strings.getString(R.string.mcp_oauth_failed)
                    )
                }
            }
        }
    }

    fun disconnectOAuth(serverId: String) {
        viewModelScope.launch {
            oauth.clear(serverId)
            manager.invalidate(serverId)
            manager.registerCachedTools()
            _state.update {
                it.copy(
                    servers = loadViews(),
                    message = strings.getString(R.string.mcp_oauth_disconnected)
                )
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

    fun setToolEnabled(info: McpToolInfo, enabled: Boolean) {
        manager.setToolEnabled(info, enabled)
        _state.update { it.copy(servers = loadViews()) }
    }

    fun consumeNotice() {
        _state.update { it.copy(message = null, error = null) }
    }
}
