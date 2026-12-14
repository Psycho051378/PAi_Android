package com.pai.android.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.pai.android.agent.delegate.DelegateSkill
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * Выполняет фоновое делегирование в WorkManager.
 *
 * В отличие от корутины в процессе приложения, WorkManager переживает
 * перезапуск процесса: незавершённые задачи остаются PENDING в журнале,
 * а worker продолжает job с того же места. При системном лимите времени
 * worker возвращает retry и будет запущен снова.
 */
@HiltWorker
class DelegateJobWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val delegateSkill: DelegateSkill
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val jobId = inputData.getString(KEY_JOB_ID) ?: return Result.failure()
        return try {
            if (delegateSkill.executeBackgroundJob(jobId)) {
                Result.success()
            } else if (runAttemptCount >= MAX_ATTEMPTS) {
                delegateSkill.failBackgroundJob(
                    jobId,
                    "Фоновое задание не завершилось за $MAX_ATTEMPTS попыток"
                )
                Result.failure()
            } else {
                Result.retry()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (runAttemptCount >= MAX_ATTEMPTS) {
                delegateSkill.failBackgroundJob(
                    jobId,
                    "Фоновое задание упало: ${e.message ?: e.javaClass.simpleName}"
                )
                Result.failure()
            } else {
                Result.retry()
            }
        }
    }

    companion object {
        private const val KEY_JOB_ID = "delegate_job_id"
        private const val MAX_ATTEMPTS = 6

        private fun workName(jobId: String) = "delegate-job-$jobId"

        fun enqueue(context: Context, jobId: String) {
            val request = OneTimeWorkRequestBuilder<DelegateJobWorker>()
                .setInputData(workDataOf(KEY_JOB_ID to jobId))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS)
                .addTag(workName(jobId))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                workName(jobId),
                ExistingWorkPolicy.KEEP,
                request
            )
        }

        fun cancel(context: Context, jobId: String) {
            WorkManager.getInstance(context).cancelUniqueWork(workName(jobId))
        }
    }
}
