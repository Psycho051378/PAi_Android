package com.pai.android.agent.skills.home

import android.content.Context

/**
 * Настройки подтверждений Home Network.
 *
 * Голосовое управление не должно требовать нажатия «Подтвердить» на каждую
 * команду, поэтому пользователь может отключить подтверждение для обычных
 * команд. Удаление устройств и сетей остаётся подтверждаемым, если не
 * включено глобальное автоподтверждение необратимых действий.
 */
object HomeApprovalSettings {

    private const val PREFS_NAME = "home_skill"
    private const val KEY_CONFIRM = "confirm_commands"

    @Volatile
    var requireConfirmation: Boolean = true
        private set

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        requireConfirmation = prefs.getBoolean(KEY_CONFIRM, true)
    }

    fun set(context: Context, enabled: Boolean) {
        requireConfirmation = enabled
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_CONFIRM, enabled)
            .apply()
    }

    /** Только для тестов и восстановления значения без Context. */
    internal fun setForTest(enabled: Boolean) {
        requireConfirmation = enabled
    }
}
