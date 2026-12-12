package com.pai.android.agent.telegram

import android.content.Context
import com.pai.android.agent.security.SecretVault
import com.pai.android.agent.skills.home.security.SecretCipher
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Настройки Telegram-канала. Токен бота хранится только в зашифрованном виде;
 * allowlist содержит числовые chat_id, которым разрешено писать агенту.
 */
@Singleton
class TelegramSettings @Inject constructor(
    @ApplicationContext context: Context,
    private val cipher: SecretCipher,
    private val vault: SecretVault
) {
    private val prefs = context.getSharedPreferences("telegram_bot", Context.MODE_PRIVATE)

    fun token(): String = vault.getOrMigrate(SecretVault.TELEGRAM_BOT_TOKEN) {
        cipher.decrypt(prefs.getString(KEY_TOKEN, "").orEmpty())
    }

    fun saveToken(raw: String) {
        vault.put(SecretVault.TELEGRAM_BOT_TOKEN, raw.trim())
        prefs.edit().remove(KEY_TOKEN).apply()
    }

    fun botUsername(): String = prefs.getString(KEY_BOT_USERNAME, "").orEmpty()

    fun saveBotUsername(value: String) {
        prefs.edit().putString(KEY_BOT_USERNAME, value).apply()
    }

    fun enabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false)

    fun setEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, value).apply()
    }

    fun allowedChats(): Set<Long> =
        prefs.getStringSet(KEY_ALLOWED, emptySet())
            .orEmpty()
            .mapNotNull { it.toLongOrNull() }
            .toSet()

    fun saveAllowedChats(ids: Set<Long>) {
        prefs.edit()
            .putStringSet(KEY_ALLOWED, ids.map { it.toString() }.toSet())
            .apply()
    }

    fun pollOffset(): Long = prefs.getLong(KEY_OFFSET, 0L)

    fun savePollOffset(value: Long) {
        prefs.edit().putLong(KEY_OFFSET, value).apply()
    }

    companion object {
        private const val KEY_TOKEN = "token"
        private const val KEY_BOT_USERNAME = "bot_username"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_ALLOWED = "allowed_chats"
        private const val KEY_OFFSET = "poll_offset"
    }
}
