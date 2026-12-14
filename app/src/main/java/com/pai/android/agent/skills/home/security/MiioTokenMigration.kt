package com.pai.android.agent.skills.home.security

import com.pai.android.data.local.SmartHomeDao
import com.pai.android.data.repository.SmartHomeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Одноразовая миграция старых MiIO-токенов из открытого JSON в Keystore.
 * Новые токены шифруются сразу при сохранении; эта миграция закрывает
 * устройства, добавленные до обновления.
 */
@Singleton
class MiioTokenMigration @Inject constructor(
    private val repository: SmartHomeRepository,
    private val dao: SmartHomeDao,
    private val secretCipher: SecretCipher
) {

    suspend fun migrate(): Int = withContext(Dispatchers.IO) {
        var migrated = 0
        for (network in repository.getAllNetworks()) {
            val updated = repository.getDevices(network.id).mapNotNull { device ->
                val config = runCatching { JSONObject(device.deviceConfig) }.getOrNull()
                    ?: return@mapNotNull null
                val raw = config.optString("miio_token", "")
                if (raw.isBlank() || raw.startsWith("v1:")) return@mapNotNull null
                val encrypted = secretCipher.encrypt(raw) ?: return@mapNotNull null
                config.put("miio_token", encrypted)
                migrated++
                device.copy(deviceConfig = config.toString())
            }
            if (updated.isNotEmpty()) dao.upsertDevices(updated)
        }
        migrated
    }
}
