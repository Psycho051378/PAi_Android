package com.pai.android.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pai.android.agent.ProactiveFeedbackStore

/**
 * Кнопки обратной связи в проактивном уведомлении.
 * Экспортирован наружу не нужен: PendingIntent явный.
 */
class ProactiveActionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_USEFUL = "com.pai.android.proactive.USEFUL"
        const val ACTION_SNOOZE = "com.pai.android.proactive.SNOOZE"
        const val ACTION_MUTE = "com.pai.android.proactive.MUTE"
        const val EXTRA_CATEGORY = "category"
        const val EXTRA_NOTIFICATION_ID = "notification_id"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val category = intent.getStringExtra(EXTRA_CATEGORY).orEmpty().ifBlank { "system" }
        val store = ProactiveFeedbackStore(context)
        when (intent.action) {
            ACTION_USEFUL -> store.markUseful(category)
            ACTION_SNOOZE -> store.snooze(60)
            ACTION_MUTE -> store.mute(category)
            else -> return
        }
        val id = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)
        if (id != 0) {
            runCatching {
                (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                    .cancel(id)
            }
        }
    }
}
