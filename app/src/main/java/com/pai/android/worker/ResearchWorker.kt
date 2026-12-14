package com.pai.android.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.pai.android.agent.research.ResearchCoordinator
import com.pai.android.agent.research.ResearchNotifier
import com.pai.android.agent.research.ResearchRepository
import com.pai.android.agent.research.ResearchStatus
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Фоновое исследование. Состояние пишется в ResearchRepository после
 * каждого источника, поэтому задача может быть продолжена после сбоя.
 */
@HiltWorker
class ResearchWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val coordinator: ResearchCoordinator,
    private val repository: ResearchRepository,
    private val notifier: ResearchNotifier
) : CoroutineWorker(appContext, params) {

    companion object {
        private const val KEY_SESSION_ID = "research_session_id"
        private const val KEY_INSTRUCTIONS = "research_instructions"

        fun enqueue(context: Context, sessionId: String) {
            val request = OneTimeWorkRequestBuilder<ResearchWorker>()
                .setInputData(workDataOf(KEY_SESSION_ID to sessionId))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .addTag("deep_research")
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                uniqueName(sessionId),
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        fun enqueueRevision(context: Context, sessionId: String, instructions: String) {
            val request = OneTimeWorkRequestBuilder<ResearchWorker>()
                .setInputData(
                    workDataOf(
                        KEY_SESSION_ID to sessionId,
                        KEY_INSTRUCTIONS to instructions
                    )
                )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .addTag("deep_research")
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                revisionName(sessionId),
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        fun cancel(context: Context, sessionId: String) {
            WorkManager.getInstance(context).cancelUniqueWork(uniqueName(sessionId))
            WorkManager.getInstance(context).cancelUniqueWork(revisionName(sessionId))
        }

        private fun uniqueName(sessionId: String) = "research-$sessionId"
        private fun revisionName(sessionId: String) = "research-revise-$sessionId"
    }

    override suspend fun doWork(): Result {
        val sessionId = inputData.getString(KEY_SESSION_ID)
            ?: return Result.failure()
        val instructions = inputData.getString(KEY_INSTRUCTIONS)
        val existing = repository.load(sessionId) ?: return Result.failure()
        if (instructions.isNullOrBlank() && ResearchStatus.isTerminal(existing.status)) {
            return Result.success()
        }
        return try {
            val session = if (instructions.isNullOrBlank()) {
                coordinator.run(sessionId)
            } else {
                coordinator.revise(sessionId, instructions)
            }
            notifier.post(session)
            if (session.status == ResearchStatus.COMPLETED) {
                Result.success(workDataOf("status" to session.status))
            } else {
                Result.failure(workDataOf("error" to (session.error ?: session.status)))
            }
        } catch (e: Exception) {
            runCatching { repository.load(sessionId)?.let(notifier::post) }
            Result.failure(workDataOf("error" to (e.message ?: "research failed")))
        }
    }
}
