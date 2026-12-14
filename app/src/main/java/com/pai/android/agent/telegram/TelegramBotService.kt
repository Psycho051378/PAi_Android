package com.pai.android.agent.telegram

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.pai.android.MainActivity
import com.pai.android.agent.audio.AudioSkill
import com.pai.android.agent.runtime.AgentRunRequest
import com.pai.android.agent.runtime.AgentTaskRunner
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Telegram-канал: long polling Bot API и запуск обычного агентского runtime.
 *
 * Доступен только chat_id из allowlist. Опасные действия не подтверждаются
 * из Telegram: runtime получает interactiveApproval=false и просит открыть
 * приложение, чтобы не выполнять покупки/удаления по чужому сообщению.
 */
@AndroidEntryPoint
class TelegramBotService : Service() {

    @Inject lateinit var settings: TelegramSettings
    @Inject lateinit var api: TelegramApi
    @Inject lateinit var agentTaskRunner: AgentTaskRunner
    @Inject lateinit var audioSkill: AudioSkill

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    private val sessions = ConcurrentHashMap<Long, ArrayDeque<String>>()
    private val pairingSent = ConcurrentHashMap.newKeySet<Long>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            settings.setEnabled(false)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (pollJob?.isActive != true) startPolling()
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        pollJob?.cancel()
        pollJob = null
        scope.cancel()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    private fun startPolling() {
        pollJob = scope.launch {
            try {
                while (isActive && settings.enabled()) {
                    val token = settings.token()
                    if (token.isBlank()) break
                    val updates = api.getUpdates(token, settings.pollOffset()).getOrElse {
                        Log.w(TAG, "getUpdates failed: ${it.message}")
                        delay(5_000)
                        continue
                    }
                    for (update in updates) {
                        settings.savePollOffset(update.updateId + 1)
                        handleUpdate(token, update)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Telegram polling stopped", e)
            } finally {
                stopSelf()
            }
        }
    }

    private suspend fun handleUpdate(token: String, update: TelegramApi.Update) {
        val allowed = settings.allowedChats()
        if (update.chatId !in allowed) {
            if (pairingSent.add(update.chatId)) {
                api.sendMessage(
                    token,
                    update.chatId,
                    "PAI: этот чат не авторизован.\n" +
                        "Ваш chat_id: ${update.chatId}\n" +
                        "Добавьте его в Настройки → Telegram-бот и включите бота."
                )
            }
            return
        }
        val query = if (update.voiceFileId != null) {
            transcribeVoice(token, update) ?: return
        } else {
            update.text
        }
        if (query.isBlank()) return

        val result = withTimeoutOrNull(AGENT_TIMEOUT_MS) {
            runCatching {
                agentTaskRunner.run(
                    AgentRunRequest(
                        query = query,
                        context = sessionContext(update.chatId),
                        chatId = "telegram:${update.chatId}",
                        interactiveApproval = false
                    )
                )
            }.getOrNull()
        }
        if (result == null) {
            send(token, update.chatId, "PAI: задача не завершилась за 5 минут.")
            return
        }
        when {
            result.awaitingApproval -> send(
                token,
                update.chatId,
                "PAI: действие требует подтверждения. Откройте приложение PAI и подтвердите шаг."
            )
            result.success -> {
                val answer = result.answer.ifBlank { "Готово." }
                send(token, update.chatId, answer)
                remember(update.chatId, query, answer)
            }
            else -> send(
                token,
                update.chatId,
                "PAI: ${result.error ?: "не удалось выполнить задачу"}"
            )
        }
    }

    private suspend fun transcribeVoice(token: String, update: TelegramApi.Update): String? {
        val fileId = update.voiceFileId ?: return null
        val target = File(cacheDir, "telegram/voice-${update.updateId}.ogg")
        val downloaded = api.downloadFile(token, fileId, target).getOrNull()
        if (downloaded == null) {
            send(token, update.chatId, "PAI: не удалось скачать голосовое сообщение.")
            return null
        }
        val result = withTimeoutOrNull(10 * 60_000L) {
            runCatching {
                audioSkill.execute(
                    mapOf(
                        "command" to "transcribe_file",
                        "path" to target.absolutePath,
                        "language" to "ru-RU"
                    )
                )
            }.getOrNull()
        }
        return when (result) {
            is com.pai.android.agent.SkillResult.Success -> {
                val text = result.data?.get("text")?.toString()?.trim()
                if (text.isNullOrBlank()) {
                    send(token, update.chatId, "PAI: голосовое распознано пустым.")
                    null
                } else {
                    text
                }
            }
            is com.pai.android.agent.SkillResult.Error -> {
                send(
                    token,
                    update.chatId,
                    "PAI: не удалось распознать голосовое: ${result.message}"
                )
                null
            }
            else -> {
                send(token, update.chatId, "PAI: распознавание голосового не завершилось.")
                null
            }
        }
    }

    private suspend fun send(token: String, chatId: Long, text: String) {
        val chunks = text.chunked(MAX_MESSAGE)
        for (chunk in chunks) {
            api.sendMessage(token, chatId, chunk).onFailure {
                Log.w(TAG, "sendMessage failed: ${it.message}")
                return
            }
        }
    }

    private fun sessionContext(chatId: Long): String {
        val history = sessions[chatId]?.toList().orEmpty()
        if (history.isEmpty()) return ""
        return "[TELEGRAM DIALOGUE]\n" + history.joinToString("\n").take(3_000)
    }

    private fun remember(chatId: Long, user: String, assistant: String) {
        val deque = sessions.getOrPut(chatId) { ArrayDeque() }
        synchronized(deque) {
            deque.addLast("Пользователь: ${user.take(500)}")
            deque.addLast("Ассистент: ${assistant.take(700)}")
            while (deque.size > 8) deque.removeFirst()
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Telegram-бот",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Показывает, что PAI слушает Telegram"
                setShowBadge(false)
                setSound(null, null)
            }
        )
    }

    private fun buildNotification(): android.app.Notification {
        val open = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getBroadcast(
            this,
            NOTIFICATION_ID + 1,
            Intent(this, TelegramStopReceiver::class.java).apply {
                action = TelegramStopReceiver.ACTION_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("PAI Telegram-бот")
            .setContentText("Слушает сообщения из allowlist")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_media_pause, "Остановить", stop)
            .build()
    }

    companion object {
        private const val TAG = "TelegramBotService"
        private const val CHANNEL_ID = "telegram_bot_v1"
        private const val NOTIFICATION_ID = 7301
        private const val MAX_MESSAGE = 4_000
        private const val AGENT_TIMEOUT_MS = 5 * 60_000L
        const val ACTION_STOP = "com.pai.android.action.TELEGRAM_STOP"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, TelegramBotService::class.java)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TelegramBotService::class.java))
        }
    }
}
