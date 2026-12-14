package com.pai.android.worker

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pai.android.agent.ContextEngine
import com.pai.android.agent.ProactiveTrigger
import com.pai.android.agent.automation.GeofenceMonitor
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/**
 * Периодическая проактивная проверка через WorkManager.
 *
 * Дополняет foreground-планировщик: если процесс был убит, Android всё равно
 * разбудит приложение (с ограничением WorkManager — не чаще ~15 минут) и
 * соберёт полный контекст. Все правила идемпотентны.
 */
@HiltWorker
class ProactiveCheckWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val contextEngine: ContextEngine,
    private val proactiveTrigger: ProactiveTrigger,
    private val geofenceMonitor: GeofenceMonitor
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        // Геозоны — отдельный тип автоматизаций; они не зависят от
        // проактивных подсказок и тихих часов.
        runCatching { geofenceMonitor.checkOnce() }
            .onSuccess { Log.i(TAG, "Geofence check: $it") }
            .onFailure { Log.w(TAG, "Geofence check failed", it) }
        if (!proactiveTrigger.currentSettings().enabled) return Result.success()
        if (proactiveTrigger.isQuietNow()) return Result.success()
        return try {
            contextEngine.refreshContext()
            Log.i(TAG, "Proactive context refreshed")
            Result.success()
        } catch (e: Exception) {
            Log.w(TAG, "Proactive check failed", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "ProactiveCheck"
        private const val WORK_NAME = "proactive_check_15m"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ProactiveCheckWorker>(
                15, TimeUnit.MINUTES
            ).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
