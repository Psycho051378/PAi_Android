package com.pai.android.agent.telegram

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** Кнопка «Остановить» в уведомлении Telegram-бота. */
@AndroidEntryPoint
class TelegramStopReceiver : BroadcastReceiver() {

    @Inject
    lateinit var settings: TelegramSettings

    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action != ACTION_STOP || context == null) return
        settings.setEnabled(false)
        TelegramBotService.stop(context)
    }

    companion object {
        const val ACTION_STOP = "com.pai.android.action.TELEGRAM_STOP"
    }
}
