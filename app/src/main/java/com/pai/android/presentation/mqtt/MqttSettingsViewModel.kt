package com.pai.android.presentation.mqtt

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pai.android.R
import com.pai.android.agent.skills.home.mqtt.MqttBrokerConfig
import com.pai.android.agent.skills.home.mqtt.MqttClientManager
import com.pai.android.agent.skills.home.mqtt.MqttCommandCodec
import com.pai.android.agent.skills.home.mqtt.MqttConfigStore
import com.pai.android.agent.skills.home.mqtt.MqttDeviceBinding
import com.pai.android.agent.skills.home.mqtt.MqttStatus
import com.pai.android.agent.tools.LocaleManager
import com.pai.android.data.model.SmartHomeDevice
import com.pai.android.data.repository.SmartHomeRepository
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

data class MqttSettingsUiState(
    val broker: MqttBrokerConfig = MqttBrokerConfig(),
    val bindings: List<MqttDeviceBinding> = emptyList(),
    val devices: List<SmartHomeDevice> = emptyList(),
    val status: MqttStatus = MqttStatus(),
    val busy: Boolean = false,
    val message: String? = null,
    val error: String? = null
)

@HiltViewModel
class MqttSettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: MqttConfigStore,
    private val client: MqttClientManager,
    private val repository: SmartHomeRepository
) : ViewModel() {

    private val strings = LocaleManager(context).applyLocale(context)

    private val _state = MutableStateFlow(
        MqttSettingsUiState(
            broker = store.broker(),
            bindings = store.bindings(),
            status = client.status.value
        )
    )
    val state: StateFlow<MqttSettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            client.status.collect { status ->
                _state.update { it.copy(status = status) }
            }
        }
        viewModelScope.launch {
            _state.update { it.copy(devices = loadDevices()) }
        }
        val broker = store.broker()
        if (broker.enabled && broker.host.isNotBlank()) {
            viewModelScope.launch(Dispatchers.IO) {
                client.connect(broker)
            }
        }
    }

    fun saveBroker(
        enabled: Boolean,
        host: String,
        portText: String,
        tls: Boolean,
        username: String,
        password: String,
        clientId: String
    ) {
        val cleanHost = normalizeHost(host)
        if (cleanHost.isBlank()) {
            _state.update { it.copy(error = strings.getString(R.string.mqtt_error_host)) }
            return
        }
        // Пользователь мог вставить ssl://… — уважаем это, даже если переключатель не нажат.
        val effectiveTls = tls || host.trim().startsWith("ssl://")
        val port = portText.toIntOrNull()
        if (port == null || port !in 1..65535) {
            _state.update { it.copy(error = strings.getString(R.string.mqtt_error_port)) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null, message = null) }
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val config = store.saveBroker(
                        enabled = enabled,
                        host = cleanHost,
                        port = port,
                        tls = effectiveTls,
                        username = username,
                        password = password.takeIf { it.isNotEmpty() },
                        clientId = clientId
                    )
                    val status = if (config.enabled) client.connect(config) else {
                        client.disconnect()
                        MqttStatus(false, "", null)
                    }
                    config to status
                }
            }
            result.fold(
                onSuccess = { (config, status) ->
                    _state.update {
                        it.copy(
                            busy = false,
                            broker = config,
                            status = status,
                            message = strings.getString(R.string.mqtt_saved),
                            error = status.lastError
                        )
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            busy = false,
                            message = null,
                            error = error.message
                                ?: strings.getString(R.string.mqtt_error_save)
                        )
                    }
                }
            )
        }
    }

    fun connect() {
        val broker = store.broker()
        if (!broker.enabled || broker.host.isBlank()) {
            _state.update { it.copy(error = strings.getString(R.string.mqtt_error_not_configured)) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null, message = null) }
            val status = withContext(Dispatchers.IO) { client.connect(broker) }
            _state.update {
                it.copy(
                    busy = false,
                    status = status,
                    error = status.lastError,
                    message = if (status.connected) {
                        strings.getString(R.string.mqtt_connected)
                    } else null
                )
            }
        }
    }

    fun disconnect() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { client.disconnect() }
            _state.update {
                it.copy(status = MqttStatus(false, "", null), error = null)
            }
        }
    }

    fun saveBinding(binding: MqttDeviceBinding, onSuccess: () -> Unit) {
        if (binding.deviceIp.isBlank() || binding.commandTopic.isBlank()) {
            _state.update { it.copy(error = strings.getString(R.string.mqtt_error_binding)) }
            return
        }
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                store.saveBinding(binding).also { client.reloadSubscriptions() }
            }
            _state.update {
                it.copy(
                    bindings = store.bindings(),
                    message = strings.getString(R.string.mqtt_binding_saved),
                    error = null
                )
            }
            onSuccess()
        }
    }

    fun deleteBinding(binding: MqttDeviceBinding) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                store.deleteBinding(binding.id)
                client.reloadSubscriptions()
            }
            _state.update {
                it.copy(
                    bindings = store.bindings(),
                    message = strings.getString(R.string.mqtt_binding_deleted),
                    error = null
                )
            }
        }
    }

    fun consumeNotice() {
        _state.update { it.copy(message = null, error = null) }
    }

    private suspend fun loadDevices(): List<SmartHomeDevice> = withContext(Dispatchers.IO) {
        runCatching {
            repository.getAllNetworks()
                .flatMap { network -> repository.getDevices(network.id) }
                .filter { it.ip.isNotBlank() }
                .distinctBy { it.ip }
                .sortedWith(
                    compareByDescending<SmartHomeDevice> { it.protocol == "MQTT" }
                        .thenBy { it.displayName.lowercase() }
                )
        }.getOrDefault(emptyList())
    }

    private fun normalizeHost(raw: String): String = MqttCommandCodec.normalizeHost(raw)
}
