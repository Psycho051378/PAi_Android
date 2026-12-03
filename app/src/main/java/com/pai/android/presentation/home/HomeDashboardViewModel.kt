package com.pai.android.presentation.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pai.android.agent.SkillResult
import com.pai.android.agent.skills.HomeSkill
import com.pai.android.agent.skills.home.router.RouterScanner
import com.pai.android.data.model.DeviceProtocol
import com.pai.android.data.model.DeviceType
import com.pai.android.data.model.SmartHomeDevice
import com.pai.android.data.repository.SmartHomeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Устройство в представлении домашнего радара. */
data class HomeDeviceUi(
    val device: SmartHomeDevice,
    val group: String?,
    val type: DeviceType,
    val protocol: DeviceProtocol
) {
    val name: String
        get() = device.displayName.ifBlank {
            device.hostname.ifBlank { device.ip }
        }
}

data class HomeDashboardUiState(
    val ssid: String? = null,
    val gatewayIp: String? = null,
    val devices: List<HomeDeviceUi> = emptyList(),
    val rooms: List<String> = emptyList(),
    val selectedRoom: String? = null,
    val loading: Boolean = true,
    val scanning: Boolean = false,
    val lastScan: Long? = null,
    val lastScanCount: Int? = null,
    val error: String? = null
) {
    val visibleDevices: List<HomeDeviceUi>
        get() = selectedRoom?.let { room ->
            devices.filter { it.group == room }
        } ?: devices

    val presentCount: Int
        get() = devices.count { it.device.present }

    val roomCount: Int
        get() = rooms.size
}

/**
 * Данные для экрана «Дом»: текущая Wi-Fi сеть, сохранённые устройства и
 * результат последнего сканирования. Сканирование запускается вручную,
 * чтобы экран не тратил батарею при каждом открытии.
 */
@HiltViewModel
class HomeDashboardViewModel @Inject constructor(
    private val homeSkill: HomeSkill,
    private val repository: SmartHomeRepository,
    private val routerScanner: RouterScanner
) : ViewModel() {

    private val _state = MutableStateFlow(HomeDashboardUiState())
    val state: StateFlow<HomeDashboardUiState> = _state.asStateFlow()

    private var observeJob: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, lastScanCount = null) }
            runCatching { loadSnapshot() }
                .onSuccess { snapshot ->
                    _state.update { current ->
                        current.copy(
                            ssid = snapshot.ssid,
                            gatewayIp = snapshot.gatewayIp,
                            devices = snapshot.devices,
                            rooms = snapshot.rooms,
                            selectedRoom = current.selectedRoom?.takeIf { it in snapshot.rooms },
                            lastScan = snapshot.lastScan,
                            loading = false,
                            error = null
                        )
                    }
                    snapshot.networkId?.let(::observe)
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            loading = false,
                            error = error.message ?: "Не удалось загрузить домашнюю сеть"
                        )
                    }
                }
        }
    }

    fun scan() {
        if (_state.value.scanning) return

        viewModelScope.launch {
            _state.update {
                it.copy(scanning = true, error = null, lastScanCount = null)
            }
            try {
                if (!HomeSkill.enabled) {
                    _state.update {
                        it.copy(
                            scanning = false,
                            error = "Навык «Дом» выключен. Включите его в магазине навыков."
                        )
                    }
                    return@launch
                }

                val result = homeSkill.execute(
                    mapOf(
                        "command" to "home_scan",
                        "deep" to false
                    )
                )
                if (result is SkillResult.Error) {
                    _state.update {
                        it.copy(scanning = false, error = result.message)
                    }
                    return@launch
                }

                val snapshot = loadSnapshot()
                _state.update { current ->
                    current.copy(
                        ssid = snapshot.ssid,
                        gatewayIp = snapshot.gatewayIp,
                        devices = snapshot.devices,
                        rooms = snapshot.rooms,
                        selectedRoom = current.selectedRoom?.takeIf { it in snapshot.rooms },
                        lastScan = snapshot.lastScan,
                        scanning = false,
                        lastScanCount = snapshot.devices.count { it.device.present },
                        error = null
                    )
                }
                snapshot.networkId?.let(::observe)
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        scanning = false,
                        error = error.message ?: "Сканирование не удалось"
                    )
                }
            }
        }
    }

    fun selectRoom(room: String?) {
        _state.update { it.copy(selectedRoom = room) }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    private fun observe(networkId: String) {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            repository.observeDevices(networkId).collect { rawDevices ->
                val devices = mapDevices(rawDevices)
                val rooms = roomsOf(devices)
                _state.update { current ->
                    current.copy(
                        devices = devices,
                        rooms = rooms,
                        selectedRoom = current.selectedRoom?.takeIf { it in rooms }
                    )
                }
            }
        }
    }

    private suspend fun loadSnapshot(): Snapshot {
        val ssid = routerScanner.getCurrentSsid()
        val gatewayIp = routerScanner.getGatewayIp()
        val network = ssid?.let { repository.getNetworkBySsid(it) }
        val rawDevices = network?.let { repository.getDevices(it.id) }.orEmpty()
        val devices = mapDevices(rawDevices)
        return Snapshot(
            ssid = ssid,
            gatewayIp = gatewayIp,
            networkId = network?.id,
            devices = devices,
            rooms = roomsOf(devices),
            lastScan = network?.lastScan
        )
    }

    private fun mapDevices(rawDevices: List<SmartHomeDevice>): List<HomeDeviceUi> =
        rawDevices
            .sortedWith(
                compareByDescending<SmartHomeDevice> { it.present }
                    .thenBy { it.displayName.ifBlank { it.hostname.ifBlank { it.ip } }.lowercase() }
            )
            .map { device ->
                HomeDeviceUi(
                    device = device,
                    group = repository.deviceGroup(device),
                    type = DeviceType.fromString(device.deviceType),
                    protocol = DeviceProtocol.fromString(device.protocol)
                )
            }

    private fun roomsOf(devices: List<HomeDeviceUi>): List<String> =
        devices.mapNotNull { it.group }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)

    private data class Snapshot(
        val ssid: String?,
        val gatewayIp: String?,
        val networkId: String?,
        val devices: List<HomeDeviceUi>,
        val rooms: List<String>,
        val lastScan: Long?
    )
}
