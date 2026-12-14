package com.pai.android.agent

import android.content.Context
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class SchedulerRunRecord(
    val taskId: String,
    val taskName: String,
    val status: String,
    val result: String,
    val startedAt: Long,
    val finishedAt: Long
)

/**
 * Небольшая durable-история запусков планировщика. Хранится в SharedPreferences
 * и не раздувается: последние 100 записей.
 */
@Singleton
class SchedulerRunHistory @Inject constructor(
    @ApplicationContext context: Context
) {
    companion object {
        private const val PREFS = "scheduler_history"
        private const val KEY_RECORDS = "records"
        private const val MAX_RECORDS = 100
    }

    private data class Snapshot(val records: List<Dto>? = null)
    private data class Dto(
        val taskId: String? = null,
        val taskName: String? = null,
        val status: String? = null,
        val result: String? = null,
        val startedAt: Long = 0L,
        val finishedAt: Long = 0L
    )

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val gson = Gson()

    fun record(
        taskId: String,
        taskName: String,
        status: String,
        result: String,
        startedAt: Long,
        finishedAt: Long = System.currentTimeMillis()
    ) {
        val next = (load() + SchedulerRunRecord(
            taskId = taskId,
            taskName = taskName,
            status = status,
            result = result.take(4000),
            startedAt = startedAt,
            finishedAt = finishedAt
        )).takeLast(MAX_RECORDS)
        persist(next)
    }

    fun recent(limit: Int = 30, taskId: String? = null): List<SchedulerRunRecord> {
        val records = load()
        val filtered = if (taskId.isNullOrBlank()) records else records.filter { it.taskId == taskId }
        return filtered.takeLast(limit).reversed()
    }

    fun format(record: SchedulerRunRecord): String {
        val fmt = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
        return "${fmt.format(Date(record.finishedAt))} · ${record.taskName} · ${record.status}"
    }

    private fun load(): List<SchedulerRunRecord> {
        val raw = prefs.getString(KEY_RECORDS, null) ?: return emptyList()
        return runCatching {
            gson.fromJson(raw, Snapshot::class.java)?.records.orEmpty().mapNotNull { dto ->
                val taskId = dto.taskId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                SchedulerRunRecord(
                    taskId = taskId,
                    taskName = dto.taskName.orEmpty(),
                    status = dto.status.orEmpty(),
                    result = dto.result.orEmpty(),
                    startedAt = dto.startedAt.coerceAtLeast(0),
                    finishedAt = dto.finishedAt.coerceAtLeast(0)
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun persist(records: List<SchedulerRunRecord>) {
        val snapshot = Snapshot(records.map {
            Dto(it.taskId, it.taskName, it.status, it.result, it.startedAt, it.finishedAt)
        })
        prefs.edit().putString(KEY_RECORDS, gson.toJson(snapshot)).apply()
    }
}
