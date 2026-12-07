package com.pai.android.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pai.android.agent.skills.home.security.SecretCipher
import com.pai.android.agent.skills.home.yandex.YandexAuthRepository
import com.pai.android.agent.skills.home.yandex.YandexSyncManager
import com.pai.android.data.local.SmartHomeDao
import com.pai.android.data.model.DeviceProtocol
import com.pai.android.data.model.DeviceType
import com.pai.android.data.model.ManufacturerAuth
import com.pai.android.data.model.SmartHomeDevice
import com.pai.android.data.repository.ManufacturerRepository
import com.pai.android.data.repository.SmartHomeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import javax.inject.Inject

data class MiioDeviceEntry(
    val device: SmartHomeDevice,
    val token: String = "",
    val savedToken: String = ""
)

data class TpLinkCredentials(
    val username: String = "",
    val password: String = "",
    val enabled: Boolean = false
)

data class YandexCredentials(
    val token: String = "",
    val connected: Boolean = false,
    val syncing: Boolean = false,
    val deviceCount: Int = 0,
    val scenarioCount: Int = 0,
    val lastSync: Long? = null,
    val error: String? = null
)

data class ManufacturerUiState(
    val devices: List<MiioDeviceEntry> = emptyList(),
    val tpLink: TpLinkCredentials = TpLinkCredentials(),
    val yandex: YandexCredentials = YandexCredentials()
)

@HiltViewModel
class ManufacturerSettingsViewModel @Inject constructor(
    private val smartHomeRepository: SmartHomeRepository,
    private val smartHomeDao: SmartHomeDao,
    private val manufacturerRepository: ManufacturerRepository,
    private val yandexAuthRepository: YandexAuthRepository,
    private val yandexSyncManager: YandexSyncManager,
    private val secretCipher: SecretCipher
) : ViewModel() {

    private val _state = MutableStateFlow(ManufacturerUiState())
    val state: StateFlow<ManufacturerUiState> = _state.asStateFlow()

    init {
        loadDevices()
        loadTpLink()
        loadYandex()
    }

    fun loadDevices() {
        viewModelScope.launch {
            try {
                val allNets = smartHomeRepository.getAllNetworks()
                if (allNets.isEmpty()) {
                    _state.value = _state.value.copy(devices = emptyList())
                    return@launch
                }

                val miioDevices = allNets.flatMap { net ->
                    smartHomeRepository.getDevices(net.id)
                        .filter { it.protocol != DeviceProtocol.YANDEX.name }
                        .filter(::mayNeedMiioToken)
                }
                    // Одна карточка на физическое устройство. Если токен уже
                    // лежит на «дубликате» с другим MAC, показываем именно его.
                    .groupBy { "${it.networkId}|${it.ip.ifBlank { it.mac }}" }
                    .map { (_, group) ->
                        group.firstOrNull { storedToken(it).isNotBlank() } ?: group.first()
                    }

                val entries = miioDevices.map { device ->
                    val token = storedToken(device)
                    MiioDeviceEntry(device = device, token = token, savedToken = token)
                }

                _state.value = _state.value.copy(devices = entries)
            } catch (e: Exception) {
                println("ManufacturerSettingsVM: loadDevices error: ${e.message}")
            }
        }
    }

    /** Загрузить настройки TP-Link из ManufacturerRepository. */
    fun loadTpLink() {
        viewModelScope.launch {
            try {
                val auth = manufacturerRepository.get("tplink")
                val current = _state.value
                if (auth != null) {
                    val creds = try {
                        JSONObject(auth.credentials)
                    } catch (e: Exception) { JSONObject() }
                    _state.value = current.copy(
                        tpLink = TpLinkCredentials(
                            username = creds.optString("username", ""),
                            password = creds.optString("password", ""),
                            enabled = auth.enabled
                        )
                    )
                } else {
                    _state.value = current.copy(tpLink = TpLinkCredentials())
                }
            } catch (e: Exception) {
                println("ManufacturerSettingsVM: loadTpLink error: ${e.message}")
            }
        }
    }

    /** Обновить логин TP-Link (в UI). */
    fun updateTpLinkUsername(username: String) {
        _state.value = _state.value.copy(
            tpLink = _state.value.tpLink.copy(username = username)
        )
    }

    /** Обновить пароль TP-Link (в UI). */
    fun updateTpLinkPassword(password: String) {
        _state.value = _state.value.copy(
            tpLink = _state.value.tpLink.copy(password = password)
        )
    }

    /** Сохранить настройки TP-Link. */
    fun saveTpLink() {
        viewModelScope.launch {
            val tp = _state.value.tpLink
            val creds = JSONObject().apply {
                put("username", tp.username)
                put("password", tp.password)
            }.toString()

            val auth = ManufacturerAuth(
                manufacturer = "tplink",
                displayName = "TP-Link Kasa/Tapo",
                authType = "login_password",
                credentials = creds,
                enabled = tp.username.isNotBlank(),
                lastSynced = System.currentTimeMillis()
            )
            manufacturerRepository.save(auth)
        }
    }

    /** Очистить настройки TP-Link. */
    fun clearTpLink() {
        viewModelScope.launch {
            manufacturerRepository.delete("tplink")
            _state.value = _state.value.copy(tpLink = TpLinkCredentials())
        }
    }

    // ==================== Yandex Smart Home ====================

    fun loadYandex() {
        viewModelScope.launch {
            try {
                val connected = yandexAuthRepository.isConnected()
                val counts = if (connected) yandexSyncManager.syncedCounts() else 0 to 0
                val lastSync = yandexAuthRepository.lastSync().takeIf { it > 0 }
                _state.value = _state.value.copy(
                    yandex = _state.value.yandex.copy(
                        connected = connected,
                        deviceCount = counts.first,
                        scenarioCount = counts.second,
                        lastSync = lastSync
                    )
                )
            } catch (e: Exception) {
                println("ManufacturerSettingsVM: loadYandex error: ${e.message}")
            }
        }
    }

    fun updateYandexToken(token: String) {
        _state.value = _state.value.copy(
            yandex = _state.value.yandex.copy(token = token, error = null)
        )
    }

    fun saveYandexToken() {
        val token = _state.value.yandex.token.trim()
        if (token.isBlank()) {
            _state.value = _state.value.copy(
                yandex = _state.value.yandex.copy(error = "Введи OAuth-токен Yandex")
            )
            return
        }
        viewModelScope.launch {
            try {
                yandexAuthRepository.saveToken(token)
                _state.value = _state.value.copy(
                    yandex = _state.value.yandex.copy(
                        token = "",
                        connected = true,
                        error = null
                    )
                )
                syncYandex()
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    yandex = _state.value.yandex.copy(
                        error = e.message ?: "Не удалось сохранить токен"
                    )
                )
            }
        }
    }

    fun syncYandex() {
        if (_state.value.yandex.syncing) return
        viewModelScope.launch {
            _state.value = _state.value.copy(
                yandex = _state.value.yandex.copy(syncing = true, error = null)
            )
            try {
                if (!yandexAuthRepository.isConnected()) {
                    _state.value = _state.value.copy(
                        yandex = _state.value.yandex.copy(
                            syncing = false,
                            connected = false,
                            error = "Сначала сохрани OAuth-токен Yandex"
                        )
                    )
                    return@launch
                }
                val result = yandexSyncManager.sync()
                _state.value = _state.value.copy(
                    yandex = _state.value.yandex.copy(
                        connected = true,
                        syncing = false,
                        deviceCount = result.devices,
                        scenarioCount = result.scenarios,
                        lastSync = System.currentTimeMillis(),
                        error = null
                    )
                )
                loadDevices()
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    yandex = _state.value.yandex.copy(
                        syncing = false,
                        error = e.message ?: "Синхронизация Yandex не удалась"
                    )
                )
            }
        }
    }

    fun disconnectYandex() {
        viewModelScope.launch {
            yandexAuthRepository.clear()
            yandexSyncManager.deleteSyncedData()
            _state.value = _state.value.copy(
                yandex = YandexCredentials()
            )
            loadDevices()
        }
    }

    fun updateToken(deviceId: String, token: String) {
        val updated = _state.value.devices.map {
            if (it.device.id == deviceId) it.copy(token = token) else it
        }
        _state.value = _state.value.copy(devices = updated)
    }

    fun saveToken(deviceId: String) {
        viewModelScope.launch {
            val entry = _state.value.devices.find { it.device.id == deviceId } ?: return@launch
            val device = entry.device
            val token = entry.token.trim()
            if (token.isBlank()) return@launch

            // Сканер мог сохранить одно устройство дважды: с реальным MAC и
            // со случайным. Токен и протокол должны попасть на ВСЕ записи,
            // иначе интерфейс выберет запись без токена.
            val targets = smartHomeRepository.getDevicesSharingIdentity(device)
                .ifEmpty { listOf(device) }

            val updated = targets.map { target ->
                val config = try {
                    JSONObject(target.deviceConfig)
                } catch (e: Exception) { JSONObject() }

                val encrypted = secretCipher.encrypt(token)
                if (encrypted == null) {
                    println("ManufacturerSettingsVM: не удалось зашифровать MiIO-токен")
                    return@map target
                }
                config.put("miio_token", encrypted)
                target.copy(
                    protocol = resolveMiioProtocol(target),
                    deviceConfig = config.toString()
                )
            }
            smartHomeDao.upsertDevices(updated)
            loadDevices()
        }
    }

    /**
     * Список для ввода токена: явные MiIO/Roborock-устройства плюс
     * пылесосы/увлажнители, которые часто оказываются Xiaomi, даже если
     * сканер не смог определить протокол без токена.
     */
    private fun mayNeedMiioToken(device: SmartHomeDevice): Boolean {
        if (device.protocol == DeviceProtocol.MIIO.name ||
            device.protocol == DeviceProtocol.ROBOROCK.name
        ) {
            return true
        }
        if (device.deviceType == DeviceType.VACUUM.name ||
            device.deviceType == DeviceType.HUMIDIFIER.name
        ) {
            return true
        }
        val haystack = listOf(
            device.vendor,
            device.displayName,
            device.hostname,
            device.metadata
        ).joinToString(" ").lowercase()
        return listOf("xiaomi", "miio", "zhimi", "dreame", "roborock")
            .any { haystack.contains(it) }
    }

    fun clearToken(deviceId: String) {
        viewModelScope.launch {
            val device = _state.value.devices.find { it.device.id == deviceId }?.device ?: return@launch
            val targets = smartHomeRepository.getDevicesSharingIdentity(device)
                .ifEmpty { listOf(device) }

            val updated = targets.map { target ->
                val config = try {
                    JSONObject(target.deviceConfig)
                } catch (e: Exception) { JSONObject() }

                config.remove("miio_token")
                target.copy(deviceConfig = config.toString())
            }
            smartHomeDao.upsertDevices(updated)
            loadDevices()
        }
    }

    private fun storedToken(device: SmartHomeDevice): String {
        return try {
            val raw = JSONObject(device.deviceConfig).optString("miio_token", "")
            secretCipher.decrypt(raw)
        } catch (e: Exception) { "" }
    }
}

/**
 * Протокол, который получит запись после ввода MiIO-токена.
 *
 * Явный ROBOROCK сохраняем, всё остальное для пылесосов/увлажнителей и
 * неопознанных устройств переводим на MIIO: токен — достаточный признак.
 * Известные чужие протоколы (Yeelight, WiZ и т.п.) не ломаем.
 */
internal fun resolveMiioProtocol(device: SmartHomeDevice): String {
    val model = try {
        JSONObject(device.metadata).optString("model", "")
    } catch (e: Exception) { "" }
    return resolveMiioProtocol(device.deviceType, device.protocol, model)
}

/** Чистая часть выбора протокола — без Android JSON в юнит-тестах. */
internal fun resolveMiioProtocol(
    deviceType: String,
    protocol: String,
    model: String
): String {
    if (protocol == DeviceProtocol.ROBOROCK.name) {
        return DeviceProtocol.ROBOROCK.name
    }

    val looksLikeMiio = listOf("humidifier", "vacuum", "roborock", "dreame", "zhimi")
        .any { model.contains(it, ignoreCase = true) }

    if (deviceType == DeviceType.VACUUM.name ||
        deviceType == DeviceType.HUMIDIFIER.name ||
        protocol == DeviceProtocol.UNKNOWN.name ||
        looksLikeMiio
    ) {
        return DeviceProtocol.MIIO.name
    }
    return protocol
}

/** 32 hex-символа — формат токена MiIO. */
internal fun isValidMiioToken(token: String): Boolean {
    val value = token.trim()
    return value.length == 32 && value.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
}
