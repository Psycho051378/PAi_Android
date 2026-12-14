package com.pai.android.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.pai.android.agent.SchedulerNotifier
import com.pai.android.agent.TaskScheduler
import com.pai.android.agent.permissions.PermissionEffect
import com.pai.android.agent.permissions.ScopedPermissionStore
import com.pai.android.agent.runtime.BackgroundApprovalStore
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

/**
 * Обрабатывает решение пользователя по фоновому подтверждению.
 */
@HiltWorker
class ApprovalActionWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val store: BackgroundApprovalStore,
    private val taskScheduler: TaskScheduler,
    private val notifier: SchedulerNotifier,
    private val permissions: ScopedPermissionStore
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val KEY_REQUEST_ID = "approval_request_id"
        const val KEY_DECISION = "approval_decision"
    }

    override suspend fun doWork(): Result {
        val requestId = inputData.getString(KEY_REQUEST_ID) ?: return Result.success()
        val decision = inputData.getString(KEY_DECISION).orEmpty()
        // Запрос остаётся в durable-очереди до успешной обработки: если процесс
        // умрёт посреди resume, WorkManager повторит работу с того же шага.
        val pending = store.claim(requestId) ?: return Result.success()
        notifier.cancelApproval(requestId)

        return try {
            when {
                System.currentTimeMillis() > pending.expiresAt -> {
                    taskScheduler.expireApproval(pending)
                }
                // Работа истечения сработала раньше срока — повторим позже,
                // а не будем трактовать это как отказ пользователя.
                decision == "EXPIRE" -> {
                    store.release(requestId)
                    return Result.retry()
                }
                decision == "APPROVE" || decision == "APPROVE_ALWAYS" -> {
                    if (decision == "APPROVE_ALWAYS") {
                        saveSuggestionRule(pending)
                    }
                    taskScheduler.approveAndRun(pending)
                }
                else -> {
                    taskScheduler.rejectApproval(pending)
                }
            }
            store.complete(requestId)
            Result.success()
        } catch (e: CancellationException) {
            // Работа остановлена системой — вернём запрос в очередь.
            store.release(requestId)
            throw e
        } catch (e: Exception) {
            println("ApprovalActionWorker: ${e.message}")
            store.release(requestId)
            Result.retry()
        }
    }

    private fun saveSuggestionRule(pending: com.pai.android.agent.runtime.PendingBackgroundApproval) {
        val domain = pending.suggestionDomain ?: return
        val resource = pending.suggestionResource ?: return
        val expiry = pending.suggestionExpiryMs?.let { System.currentTimeMillis() + it }
        permissions.add(
            domain = domain,
            resourcePattern = resource,
            actions = pending.suggestionActions.orEmpty().toSet(),
            effect = PermissionEffect.ALLOW,
            label = pending.suggestionLabel ?: "Разрешено из уведомления",
            taskId = pending.scheduledTaskId.takeIf { it.isNotBlank() },
            expiresAt = expiry,
            priority = 20
        )
    }
}
