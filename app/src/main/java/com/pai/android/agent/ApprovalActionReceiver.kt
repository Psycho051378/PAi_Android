package com.pai.android.agent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.pai.android.worker.ApprovalActionWorker

/**
 * Кнопки «Разрешить/Отклонить» в уведомлении фоновой задачи.
 * Саму работу делает worker: задача может идти дольше, чем живёт receiver.
 */
class ApprovalActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != SchedulerNotifier.ACTION_APPROVE &&
            action != SchedulerNotifier.ACTION_APPROVE_ALWAYS &&
            action != SchedulerNotifier.ACTION_REJECT
        ) return
        val requestId = intent.getStringExtra(SchedulerNotifier.EXTRA_REQUEST_ID) ?: return
        val decision = when (action) {
            SchedulerNotifier.ACTION_APPROVE -> "APPROVE"
            SchedulerNotifier.ACTION_APPROVE_ALWAYS -> "APPROVE_ALWAYS"
            else -> "REJECT"
        }
        val request = OneTimeWorkRequestBuilder<ApprovalActionWorker>()
            .setInputData(
                Data.Builder()
                    .putString(ApprovalActionWorker.KEY_REQUEST_ID, requestId)
                    .putString(ApprovalActionWorker.KEY_DECISION, decision)
                    .build()
            )
            .build()
        WorkManager.getInstance(context).enqueue(request)
    }
}
