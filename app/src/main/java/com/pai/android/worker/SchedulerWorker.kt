package com.pai.android.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pai.android.agent.TaskScheduler
import com.pai.android.service.SchedulerService
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/**
 * Резервный запуск задач, когда foreground-сервис не работает.
 *
 * WorkManager не умеет точные минуты: он просыпается примерно раз в 15 минут.
 * Поэтому worker не сравнивает HH:MM, а просит TaskScheduler выполнить всё,
 * что уже созрело по lastRunAt. Если сервис жив, worker не вмешивается.
 */
@HiltWorker
class SchedulerWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val taskScheduler: TaskScheduler
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        if (SchedulerService.isRunning) return Result.success()
        return try {
            taskScheduler.runDueTasks(maxTasks = 1)
            Result.success()
        } catch (e: Exception) {
            println("SchedulerWorker error: ${e.message}")
            Result.retry()
        }
    }

    companion object {
        private const val WORK_NAME = "scheduler_background_check"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                .build()

            val request = PeriodicWorkRequestBuilder<SchedulerWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
