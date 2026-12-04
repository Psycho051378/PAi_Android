package com.pai.android.agent.skills.home.yandex

import com.pai.android.agent.skills.home.security.SecretCipher
import com.pai.android.data.model.ManufacturerAuth
import com.pai.android.data.repository.ManufacturerRepository
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Хранилище OAuth-токена Yandex Smart Home.
 *
 * Токен лежит в manufacturer_auth и шифруется Android Keystore через
 * [SecretCipher]. В логи и UI он не попадает.
 */
@Singleton
class YandexAuthRepository @Inject constructor(
    private val manufacturerRepository: ManufacturerRepository,
    private val secretCipher: SecretCipher
) {

    companion object {
        const val MANUFACTURER = "yandex"
        private const val TOKEN = "token"
    }

    suspend fun saveToken(rawToken: String) {
        val token = rawToken.trim()
        require(token.isNotBlank()) { "Токен Yandex не может быть пустым" }

        val encrypted = secretCipher.encrypt(token)
            ?: throw IllegalStateException("Не удалось зашифровать токен Yandex")
        val credentials = JSONObject().put(TOKEN, encrypted).toString()
        val existing = manufacturerRepository.get(MANUFACTURER)
        manufacturerRepository.save(
            ManufacturerAuth(
                manufacturer = MANUFACTURER,
                displayName = "Yandex Smart Home",
                authType = "oauth_token",
                credentials = credentials,
                enabled = true,
                lastSynced = existing?.lastSynced ?: 0
            )
        )
    }

    suspend fun getToken(): String? {
        val auth = manufacturerRepository.get(MANUFACTURER) ?: return null
        if (!auth.enabled) return null
        val stored = runCatching {
            JSONObject(auth.credentials).optString(TOKEN, "")
        }.getOrDefault("")
        if (stored.isBlank()) return null
        val token = if (stored.startsWith("v1:")) secretCipher.decrypt(stored) else stored
        return token.takeIf { it.isNotBlank() }
    }

    suspend fun isConnected(): Boolean = getToken() != null

    suspend fun lastSync(): Long = manufacturerRepository.get(MANUFACTURER)?.lastSynced ?: 0

    suspend fun markSynced(timestamp: Long = System.currentTimeMillis()) {
        val auth = manufacturerRepository.get(MANUFACTURER) ?: return
        manufacturerRepository.save(auth.copy(lastSynced = timestamp))
    }

    suspend fun clear() {
        manufacturerRepository.delete(MANUFACTURER)
    }
}
