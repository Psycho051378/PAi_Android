package com.pai.android.agent.audio

import android.content.Context
import android.content.Intent
import android.util.Log
import com.pai.android.service.WakeWordService
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Единственный владелец микрофона на время сессии.
 *
 * Wake word, запись, встреча и диктовка не должны слушать микрофон
 * одновременно. Координатор считает активные hold'ы и ставит Vosk на паузу
 * при первом hold'е, а после последнего — возобновляет.
 */
@Singleton
class VoiceSessionCoordinator @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val lock = Any()
    private val holders = ConcurrentHashMap<String, Int>()

    fun acquire(owner: String) {
        val first = synchronized(lock) {
            val count = (holders[owner] ?: 0) + 1
            holders[owner] = count
            holders.values.sum() == 1
        }
        if (first) send(WakeWordService.ACTION_PAUSE)
    }

    fun release(owner: String) {
        val last = synchronized(lock) {
            val count = (holders[owner] ?: 0) - 1
            if (count <= 0) holders.remove(owner) else holders[owner] = count
            holders.isEmpty()
        }
        if (last) send(WakeWordService.ACTION_RESUME)
    }

    fun isHeld(): Boolean = synchronized(lock) { holders.isNotEmpty() }

    private fun send(action: String) {
        if (!WakeWordService.isRunning) return
        runCatching {
            context.startService(
                Intent(context, WakeWordService::class.java).apply { this.action = action }
            )
        }.onFailure {
            Log.w(TAG, "Cannot send $action to WakeWordService: ${it.message}")
        }
    }

    companion object {
        private const val TAG = "VoiceSessionCoordinator"
    }
}
