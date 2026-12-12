package com.pai.android.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.pai.android.agent.audio.AudioSkill
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Достраивает протокол встречи после остановки из уведомления.
 * Receiver не может держать долгий AI-вызов, поэтому работа уходит
 * в WorkManager; исходная заметка уже сохранена и не теряется.
 */
@HiltWorker
class MeetingProtocolWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val audioSkill: AudioSkill
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val path = inputData.getString(KEY_PATH) ?: return Result.failure()
        val language = inputData.getString(KEY_LANGUAGE) ?: "ru-RU"
        return runCatching {
            audioSkill.enrichMeetingNote(path, language)
            Result.success()
        }.getOrElse { Result.success() }
    }

    companion object {
        private const val KEY_PATH = "meeting_note_path"
        private const val KEY_LANGUAGE = "meeting_language"

        fun enqueue(context: Context, path: String, language: String) {
            val request = OneTimeWorkRequestBuilder<MeetingProtocolWorker>()
                .setInputData(
                    workDataOf(
                        KEY_PATH to path,
                        KEY_LANGUAGE to language
                    )
                )
                .addTag("meeting-protocol")
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "meeting-protocol-${path.hashCode()}",
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
