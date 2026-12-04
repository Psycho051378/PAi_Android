package com.pai.android.presentation.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pai.android.agent.SkillResult
import com.pai.android.agent.skills.HomeSkill
import com.pai.android.agent.skills.home.device.DeviceCommand
import com.pai.android.agent.skills.home.device.SmartHomeDispatcher
import com.pai.android.agent.skills.home.router.RouterScanner
import com.pai.android.agent.skills.home.yandex.YandexSyncManager
import com.pai.android.data.model.DeviceProtocol
import com.pai.android.data.model.DeviceType
import com.pai.android.data.model.SmartHomeDevice
import com.pai.android.data.repository.SmartHomeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class HomeSource { LOCAL, YANDEX }

/** Устройство в представлении домашнего радара. */
data class HomeDeviceUi(
    val device: SmartHomeDevice,
    val group: String?,
    val fixture: String?,
    val type: DeviceType,
    val protocol: DeviceProtocol,
    val source: HomeSource = HomeSource.LOCAL
) {
    val name: String
        get() = device.displayName.ifBlank {
            device.hostname.ifBlank { device.ip }
        }
}

data class HomeDashboardUiState(
    val ssid: String? = null,
    val gatewayIp: String? = null,
    val networkId: String? = null,
    val devices: List<HomeDeviceUi> = emptyList(),
    val rooms: List<String> = emptyList(),
    val selectedRoom: String? = null,
    val selectedSource: HomeSource? = null,
    val yandexNetworkId: String? = null,
    val loading: Boolean = true,
    val scanning: Boolean = false,
    val lastScan: Long? = null,
    val lastScanCount: Int? = null,
    val actionMessage: String? = null,
    val error: String? = null
) {
    val sources: List<HomeSource>
        get() = devices.map { it.source }.distinct()

    /** Устройства выбранного источника (Wi-Fi / Yandex) и комнаты. */
    val sourceDevices: List<HomeDeviceUi>
        get() = selectedSource?.let { source -> devices.filter { it.source == source } } ?: devices

    val visibleRooms: List<String>
        get() = sourceDevices.mapNotNull { it.group }.distinct()
            .sortedWith(String.CASE_INSENSITIVE_ORDER)

    val visibleDevices: List<HomeDeviceUi>
        get() = selectedRoom?.let { room ->
            sourceDevices.filter { it.group == room }
        } ?: sourceDevices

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
    private val routerScanner: RouterScanner,
    private val dispatcher: SmartHomeDispatcher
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
                            networkId = snapshot.networkId,
                            devices = snapshot.devices,
                            rooms = snapshot.rooms,
                            selectedRoom = current.selectedRoom?.takeIf { room ->
                                snapshot.devices.any { it.group == room }
                            },
                            selectedSource = current.selectedSource?.takeIf { source ->
                                snapshot.devices.any { it.source == source }
                            },
                            yandexNetworkId = snapshot.yandexNetworkId,
                            lastScan = snapshot.lastScan,
                            loading = false,
                            error = null
                        )
                    }
                    observe(snapshot.networkId, snapshot.yandexNetworkId)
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
                        networkId = snapshot.networkId,
                        devices = snapshot.devices,
                        rooms = snapshot.rooms,
                        selectedRoom = current.selectedRoom?.takeIf { room ->
                            snapshot.devices.any { it.group == room }
                        },
                        selectedSource = current.selectedSource?.takeIf { source ->
                            snapshot.devices.any { it.source == source }
                        },
                        yandexNetworkId = snapshot.yandexNetworkId,
                        lastScan = snapshot.lastScan,
                        scanning = false,
                        lastScanCount = snapshot.devices.count { it.device.present },
                        error = null
                    )
                }
                observe(snapshot.networkId, snapshot.yandexNetworkId)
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

    fun selectSource(source: HomeSource?) {
        _state.update { current ->
            current.copy(
                selectedSource = source,
                selectedRoom = current.selectedRoom?.takeIf { room ->
                    current.devices.any { it.source == (source ?: it.source) && it.group == room }
                }
            )
        }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    fun clearActionMessage() {
        _state.update { it.copy(actionMessage = null) }
    }

    /** Прямое управление устройством через уже существующий диспетчер. */
    fun control(device: HomeDeviceUi, action: String, params: Map<String, Any> = emptyMap()) {
        viewModelScope.launch {
            val result = try {
                dispatcher.dispatchCommands(
                    listOf(
                        DeviceCommand(
                            deviceId = device.device.mac,
                            action = action,
                            params = params
                        )
                    )
                )
            } catch (error: Exception) {
                "Ошибка управления: ${error.message ?: "неизвестная ошибка"}"
            }
            _state.update { it.copy(actionMessage = result) }
        }
    }

    fun rename(device: HomeDeviceUi, newName: String) {
        val name = newName.trim()
        if (name.isBlank()) return
        viewModelScope.launch {
            relatedDevices(device).forEach { repository.renameDevice(it.id, name) }
            _state.update { it.copy(actionMessage = "Имя устройства сохранено") }
        }
    }

    fun assignRoom(device: HomeDeviceUi, room: String) {
        viewModelScope.launch {
            relatedDevices(device).forEach {
                repository.setDeviceGroup(it.id, room.trim())
            }
            _state.update {
                it.copy(
                    actionMessage = if (room.isBlank()) {
                        "Устройство убрано из комнаты"
                    } else {
                        "Комната сохранена"
                    }
                )
            }
        }
    }

    fun assignFixture(device: HomeDeviceUi, fixture: String) {
        viewModelScope.launch {
            relatedDevices(device).forEach {
                repository.setDeviceFixture(it.id, fixture.trim())
            }
            _state.update {
                it.copy(
                    actionMessage = if (fixture.isBlank()) {
                        "Лампа убрана из группы"
                    } else {
                        "Группа ламп сохранена"
                    }
                )
            }
        }
    }

    /** Управление всеми лампами одной люстры/светильника одной командой. */
    fun controlFixture(fixture: String, action: String, params: Map<String, Any> = emptyMap()) {
        val lamps = _state.value.devices.filter {
            it.type == DeviceType.LIGHT &&
                it.fixture?.equals(fixture, ignoreCase = true) == true
        }
        if (lamps.isEmpty()) {
            _state.update { it.copy(actionMessage = "В группе «$fixture» нет ламп") }
            return
        }
        viewModelScope.launch {
            val result = try {
                dispatcher.dispatchCommands(
                    lamps.map {
                        DeviceCommand(
                            deviceId = it.device.mac,
                            action = action,
                            params = params
                        )
                    }
                )
            } catch (error: Exception) {
                "Ошибка управления группой: ${error.message ?: "неизвестная ошибка"}"
            }
            _state.update { it.copy(actionMessage = result) }
        }
    }

    fun delete(device: HomeDeviceUi) {
        viewModelScope.launch {
            relatedDevices(device).forEach { repository.deleteDevice(it.id) }
            _state.update { it.copy(actionMessage = "Устройство удалено из памяти") }
        }
    }

    /** Все записи, относящиеся к тому же физическому хосту (IP или MAC). */
    private suspend fun relatedDevices(device: HomeDeviceUi): List<SmartHomeDevice> {
        val networkId = device.device.networkId
        return repository.getDevices(networkId).filter {
            it.id == device.device.id ||
                it.mac == device.device.mac ||
                (device.device.ip.isNotBlank() && it.ip == device.device.ip)
        }
    }

    private fun observe(localNetworkId: String?, yandexNetworkId: String?) {
        observeJob?.cancel()
        val localFlow = localNetworkId?.let { repository.observeDevices(it) } ?: flowOf(emptyList())
        val yandexFlow = yandexNetworkId?.let { repository.observeDevices(it) } ?: flowOf(emptyList())
        observeJob = viewModelScope.launch {
            combine(localFlow, yandexFlow) { local, yandex -> local to yandex }
                .collect { (local, yandex) ->
                    val devices = mergeMapped(
                        mapDevices(local, HomeSource.LOCAL),
                        mapDevices(yandex, HomeSource.YANDEX)
                    )
                    val rooms = roomsOf(devices)
                    _state.update { current ->
                        current.copy(
                            devices = devices,
                            rooms = rooms,
                            selectedRoom = current.selectedRoom?.takeIf { it in rooms },
                            selectedSource = current.selectedSource?.takeIf { source ->
                                devices.any { it.source == source }
                            }
                        )
                    }
                }
        }
    }

    private suspend fun loadSnapshot(): Snapshot {
        val ssid = routerScanner.getCurrentSsid()
        val gatewayIp = routerScanner.getGatewayIp()
        val network = ssid?.let { repository.getNetworkBySsid(it) }
        val yandexNetwork = repository.getNetworkBySsid(YandexSyncManager.NETWORK_SSID)
        val localRaw = network?.let { repository.getDevices(it.id) }.orEmpty()
        val yandexRaw = yandexNetwork?.let { repository.getDevices(it.id) }.orEmpty()
        val devices = mergeMapped(
            mapDevices(localRaw, HomeSource.LOCAL),
            mapDevices(yandexRaw, HomeSource.YANDEX)
        )
        return Snapshot(
            ssid = ssid,
            gatewayIp = gatewayIp,
            networkId = network?.id,
            yandexNetworkId = yandexNetwork?.id,
            devices = devices,
            rooms = roomsOf(devices),
            lastScan = network?.lastScan
        )
    }

    private fun mergeMapped(
        local: List<HomeDeviceUi>,
        yandex: List<HomeDeviceUi>
    ): List<HomeDeviceUi> {
        return (local + yandex).sortedWith(
            compareByDescending<HomeDeviceUi> { it.device.present }
                .thenBy { it.name.lowercase() }
        )
    }

    private fun mapDevices(
        rawDevices: List<SmartHomeDevice>,
        source: HomeSource = HomeSource.LOCAL
    ): List<HomeDeviceUi> {
        val mapped = rawDevices.map { device ->
            HomeDeviceUi(
                device = device,
                group = repository.deviceGroup(device),
                fixture = repository.deviceFixture(device),
                type = DeviceType.fromString(device.deviceType),
                protocol = DeviceProtocol.fromString(device.protocol),
                source = source
            )
        }

        // Один и тот же хост мог сохраниться дважды после смены MAC/имени.
        // На текущем IP одновременно живёт только одно устройство, поэтому
        // оставляем лучшую запись: online → известный протокол → свежую.
        val (withIp, withoutIp) = mapped.partition { it.device.ip.isNotBlank() }
        val deduped = withIp.groupBy { it.device.ip }.values.map { candidates ->
            val best = candidates.maxWithOrNull(
                compareBy<HomeDeviceUi> { it.device.present }
                    .thenBy { it.protocol != DeviceProtocol.UNKNOWN }
                    .thenBy { it.device.lastSeen }
            ) ?: candidates.first()
            val group = best.group ?: candidates.firstNotNullOfOrNull { it.group }
            val fixture = best.fixture ?: candidates.firstNotNullOfOrNull { it.fixture }
            best.copy(group = group, fixture = fixture)
        }

        return (deduped + withoutIp)
            .sortedWith(
                compareByDescending<HomeDeviceUi> { it.device.present }
                    .thenBy { it.name.lowercase() }
            )
    }

    private fun roomsOf(devices: List<HomeDeviceUi>): List<String> =
        devices.mapNotNull { it.group }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)

    private data class Snapshot(
        val ssid: String?,
        val gatewayIp: String?,
        val networkId: String?,
        val yandexNetworkId: String?,
        val devices: List<HomeDeviceUi>,
        val rooms: List<String>,
        val lastScan: Long?
    )
}
