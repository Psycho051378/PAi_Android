package com.pai.android.agent.skills.home.yandex

import com.pai.android.data.local.SmartHomeDao
import com.pai.android.data.model.SmartHomeNetwork
import com.pai.android.data.repository.SmartHomeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Синхронизация Yandex Smart Home в отдельную сеть.
 *
 * Устройства, сценарии и группы живут в Room рядом с локальными, но под
 * синтетической сетью [NETWORK_SSID]. Это позволяет не смешивать облако
 * с Wi-Fi-сканом и при этом показывать всё в Home-экране.
 */
@Singleton
class YandexSyncManager @Inject constructor(
    private val client: YandexSmartHomeClient,
    private val auth: YandexAuthRepository,
    private val repository: SmartHomeRepository,
    private val dao: SmartHomeDao
) {

    companion object {
        const val NETWORK_SSID = "Yandex Smart Home"
    }

    suspend fun sync(): YandexSyncResult = withContext(Dispatchers.IO) {
        if (!auth.isConnected()) {
            throw IllegalStateException("Сначала сохрани OAuth-токен Yandex")
        }

        val info = client.userInfo()
        val snapshot = YandexDeviceMapper.parseUserInfo(info)
        val now = System.currentTimeMillis()

        repository.saveNetwork(
            SmartHomeNetwork(
                ssid = NETWORK_SSID,
                gatewayIp = null,
                subnet = null,
                lastScan = now
            )
        )
        val network = repository.getNetworkBySsid(NETWORK_SSID)
            ?: throw IllegalStateException("Не удалось создать сеть Yandex Smart Home")

        val existing = repository.getDevices(network.id).associateBy { it.mac }
        val mapped = buildList {
            snapshot.devices.forEach { device ->
                add(
                    YandexDeviceMapper.toDevice(
                        info = device,
                        networkId = network.id,
                        existing = existing[deviceKey(device.id)],
                        rooms = snapshot.rooms,
                        now = now
                    )
                )
            }
            snapshot.scenarios.forEach { scenario ->
                add(YandexDeviceMapper.toScenario(scenario, network.id, existing[scenarioKey(scenario.id)], now))
            }
            snapshot.groups.forEach { group ->
                add(YandexDeviceMapper.toGroup(group, network.id, existing[groupKey(group.id)], now))
            }
        }

        dao.markAllAbsent(network.id)
        dao.upsertDevices(mapped)
        auth.markSynced(now)

        YandexSyncResult(
            devices = snapshot.devices.size,
            scenarios = snapshot.scenarios.size,
            groups = snapshot.groups.size,
            rooms = snapshot.rooms.size
        )
    }

    suspend fun deleteSyncedData() {
        val network = repository.getNetworkBySsid(NETWORK_SSID) ?: return
        repository.deleteNetwork(network.id)
    }

    suspend fun syncedCounts(): Pair<Int, Int> {
        val network = repository.getNetworkBySsid(NETWORK_SSID) ?: return 0 to 0
        val devices = repository.getDevices(network.id)
        val scenarios = devices.count {
            YandexDeviceMapper.kindOf(it) == YandexDeviceMapper.KIND_SCENARIO
        }
        return (devices.size - scenarios) to scenarios
    }

    private fun deviceKey(id: String) = "${YandexDeviceMapper.KEY_PREFIX}${YandexDeviceMapper.KIND_DEVICE}:$id"
    private fun scenarioKey(id: String) = "${YandexDeviceMapper.KEY_PREFIX}${YandexDeviceMapper.KIND_SCENARIO}:$id"
    private fun groupKey(id: String) = "${YandexDeviceMapper.KEY_PREFIX}${YandexDeviceMapper.KIND_GROUP}:$id"
}
