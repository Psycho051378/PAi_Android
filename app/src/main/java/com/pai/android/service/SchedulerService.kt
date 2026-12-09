package com.pai.android.service

import android.app.Notification
import android.app.PendingIntent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.pai.android.MainActivity
import com.pai.android.agent.TaskScheduler
import com.pai.android.agent.automation.WifiTriggerMonitor
import com.pai.android.data.repository.ProviderSettingsRepository
import com.pai.android.data.repository.RoleRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class SchedulerService : Service() {

    @Inject
    lateinit var taskScheduler: TaskScheduler

    @Inject
    lateinit var settingsRepository: ProviderSettingsRepository

    @Inject
    lateinit var roleRepository: RoleRepository

    @Inject
    lateinit var wifiTriggerMonitor: WifiTriggerMonitor

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification()
        startForeground(NOTIFICATION_ID, notification)
        if (!isRunning) {
            isRunning = true
            // Планировщик живёт в scope сервиса, а не в lifecycleScope Activity.
            // Провайдеры и роли инициализируем до первого запуска задач.
            serviceScope.launch {
                runCatching { settingsRepository.initializeDefaultProviders() }
                runCatching { roleRepository.initializeDefaultRoles() }
                taskScheduler.start(serviceScope)
                wifiTriggerMonitor.refresh()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        wifiTriggerMonitor.stop()
        taskScheduler.stop()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "PAI Agent",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Keeping agent alive for scheduled tasks" }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("PAI Agent")
            .setContentText("Active")
            .setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "scheduler_foreground"
        private const val NOTIFICATION_ID = 1001

        /** Нужен WorkManager-фолбэку, чтобы не дублировать работу сервиса. */
        @Volatile
        var isRunning: Boolean = false
            private set
    }
}
