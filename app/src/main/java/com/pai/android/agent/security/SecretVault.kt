package com.pai.android.agent.security

import android.content.Context
import com.pai.android.agent.skills.home.security.SecretCipher
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Центральное хранилище секретов, которые не привязаны к одному навыку.
 *
 * Значения шифруются Android Keystore через [SecretCipher]; в файле
 * видны только имена ключей. Старые модульные SharedPreferences остаются
 * источником миграции: SecretVault читает legacy-значение один раз и
 * сохраняет его уже в общем vault.
 */
@Singleton
class SecretVault @Inject constructor(
    @ApplicationContext context: Context,
    private val cipher: SecretCipher
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun get(key: String): String {
        val stored = prefs.getString(key.normalize(), "").orEmpty()
        return cipher.decrypt(stored)
    }

    @Synchronized
    fun put(key: String, value: String) {
        val name = key.normalize()
        if (value.isBlank()) {
            prefs.edit().remove(name).apply()
            return
        }
        val encrypted = cipher.encrypt(value)
            ?: throw IllegalStateException("Не удалось зашифровать секрет")
        prefs.edit().putString(name, encrypted).apply()
    }

    @Synchronized
    fun remove(key: String) {
        prefs.edit().remove(key.normalize()).apply()
    }

    @Synchronized
    fun has(key: String): Boolean = prefs.contains(key.normalize())

    @Synchronized
    fun names(): Set<String> = prefs.all.keys.toSet()

    /**
     * Читает секрет из vault; если его там нет, берёт legacy-значение,
     * сохраняет в vault и возвращает. Пустое legacy-значение не мигрирует.
     */
    @Synchronized
    fun getOrMigrate(key: String, legacy: () -> String?): String {
        val existing = get(key)
        if (existing.isNotBlank()) return existing
        val value = legacy()?.trim().orEmpty()
        if (value.isNotBlank()) put(key, value)
        return value
    }

    private fun String.normalize(): String =
        trim().lowercase().replace(Regex("[^a-z0-9_.-]"), "_").take(120)

    companion object {
        private const val PREFS = "pai_secret_vault"

        const val TELEGRAM_BOT_TOKEN = "telegram.bot_token"
        const val MCP_SERVER_TOKEN = "mcp.server_token"
        const val EMAIL_ACCOUNTS = "email.accounts"
    }
}
