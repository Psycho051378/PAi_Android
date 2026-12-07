package com.pai.android.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.pai.android.agent.SchedulerNotifier
import com.pai.android.agent.TaskScheduler
import com.pai.android.agent.runtime.BackgroundApprovalStore
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Обрабатывает решение пользователя по фоновому подтверждению.
 */
@HiltWorker
class ApprovalActionWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val store: BackgroundApprovalStore,
    private val taskScheduler: TaskScheduler,
    private val notifier: SchedulerNotifier
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val KEY_REQUEST_ID = "approval_request_id"
        const val KEY_DECISION = "approval_decision"
    }

    override suspend fun doWork(): Result {
        val requestId = inputData.getString(KEY_REQUEST_ID) ?: return Result.success()
        val decision = inputData.getString(KEY_DECISION).orEmpty()
        val pending = store.get(requestId) ?: return Result.success()
        store.remove(requestId)
        notifier.cancelApproval(requestId)

        if (System.currentTimeMillis() > pending.expiresAt) {
            taskScheduler.expireApproval(pending)
            return Result.success()
        }

        return try {
            if (decision == "APPROVE") {
                taskScheduler.approveAndRun(pending)
            } else {
                taskScheduler.rejectApproval(pending)
            }
            Result.success()
        } catch (e: Exception) {
            println("ApprovalActionWorker: ${e.message}")
            Result.failure()
        }
    }
}
