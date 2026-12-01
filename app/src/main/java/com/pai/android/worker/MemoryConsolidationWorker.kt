package com.pai.android.worker

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pai.android.data.graph.MemoryGraphRepository
import com.pai.android.data.local.MemorySupportDao
import com.pai.android.data.memory.FactExtractionService
import com.pai.android.data.model.Summary
import com.pai.android.data.model.SummaryType
import com.pai.android.data.repository.MemoryRepository
import com.pai.android.data.service.DailyMemoryService
import com.pai.android.data.summarizer.SmartSummarizer
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Ночная консолидация памяти:
 *  - добирает очередь извлечения фактов;
 *  - извлекает факты из дневной записи вчерашнего дня;
 *  - истекает TTL и отклоняет старые низкоуверенные кандидаты;
 *  - чистит старые дневные записи и завершённые задания.
 *
 * Запускается WorkManager раз в сутки. Все шаги идемпотентны.
 */
@HiltWorker
class MemoryConsolidationWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val factExtractionService: FactExtractionService,
    private val memoryRepository: MemoryRepository,
    private val dailyMemoryService: DailyMemoryService,
    private val smartSummarizer: SmartSummarizer,
    private val memorySupportDao: MemorySupportDao,
    private val memoryGraphRepository: MemoryGraphRepository
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val now = System.currentTimeMillis()
        return try {
            val processed = factExtractionService.processPending(batchLimit = 20)
            memoryRepository.ensureSearchIndex()

            val yesterday = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
                .format(Date(now - 24 * 60 * 60 * 1000L))
            val daily = memoryRepository.getDailyMemory(yesterday)
            var dailyFacts = 0
            if (daily != null &&
                daily.content.length >= 200 &&
                !daily.getTagsList().contains("consolidated")
            ) {
                val summary = Summary(
                    chatId = "daily-consolidation",
                    type = SummaryType.DAILY,
                    content = daily.content,
                    tags = listOf("daily", yesterday)
                )
                val facts = smartSummarizer.extractFactsFromSummary(summary)
                facts.forEach { fact ->
                    memoryRepository.upsertExtractedFact(
                        category = fact.category,
                        key = fact.key,
                        value = fact.value,
                        confidence = fact.confidence,
                        scope = when (fact.category.lowercase()) {
                            "ai_info" -> "ai"
                            "global" -> "global"
                            else -> "user"
                        },
                        extractorVersion = "daily-consolidation-v1"
                    )
                }
                dailyFacts = facts.size
                memoryRepository.markDailyConsolidated(yesterday)
            }

            val (expired, rejected) = memoryRepository.consolidateStaleFacts(now)
            val (graphExpired, graphRejected) = memoryGraphRepository.consolidate(now)
            dailyMemoryService.cleanupOldEntries()
            val deletedJobs = memorySupportDao.deleteFinishedJobsBefore(
                now - 7L * 24 * 60 * 60 * 1000
            )

            Log.i(
                TAG,
                "Consolidated: pending=$processed dailyFacts=$dailyFacts " +
                    "expired=$expired rejected=$rejected " +
                    "graphExpired=$graphExpired graphRejected=$graphRejected " +
                    "jobsDeleted=$deletedJobs"
            )
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Memory consolidation failed", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "MemoryConsolidation"
        private const val WORK_NAME = "memory_consolidation_daily"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()

            val request = PeriodicWorkRequestBuilder<MemoryConsolidationWorker>(
                1, TimeUnit.DAYS
            )
                .setConstraints(constraints)
                .setInitialDelay(1, TimeUnit.HOURS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
