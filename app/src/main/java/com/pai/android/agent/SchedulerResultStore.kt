package com.pai.android.agent

import android.content.Context
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class SchedulerResult(
    val id: String,
    val taskId: String,
    val taskName: String,
    val text: String,
    val createdAt: Long
)

/**
 * Очередь результатов запланированных задач.
 *
 * Раньше результат жил в одном статическом поле и терялся, если приходило
 * два результата подряд. Очередь переживает перезапуск процесса и отдаётся
 * в чат при следующем открытии.
 */
@Singleton
class SchedulerResultStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val PREFS = "scheduler_results"
        private const val KEY_PENDING = "pending"
        private const val MAX_PENDING = 50
    }

    private data class Dto(
        val id: String? = null,
        val taskId: String? = null,
        val taskName: String? = null,
        val text: String? = null,
        val createdAt: Long = 0L
    )

    private data class Snapshot(val results: List<Dto>? = null)

    private val gson = Gson()
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _pending = MutableStateFlow(load())
    val pending: StateFlow<List<SchedulerResult>> = _pending.asStateFlow()

    fun enqueue(taskId: String, taskName: String, text: String) {
        val clean = AssistantOutputSanitizer.sanitize(text).trim()
        if (clean.isBlank()) return
        val result = SchedulerResult(
            id = UUID.randomUUID().toString(),
            taskId = taskId,
            taskName = taskName,
            text = clean.take(8000),
            createdAt = System.currentTimeMillis()
        )
        val next = (_pending.value + result).takeLast(MAX_PENDING)
        persist(next)
        _pending.value = next
    }

    /** Атомарно забирает всё накопленное (для доставки в открытый чат). */
    fun drain(): List<SchedulerResult> {
        val current = _pending.value
        if (current.isEmpty()) return emptyList()
        persist(emptyList())
        _pending.value = emptyList()
        return current
    }

    fun clear() {
        persist(emptyList())
        _pending.value = emptyList()
    }

    private fun load(): List<SchedulerResult> {
        val raw = prefs.getString(KEY_PENDING, null) ?: return emptyList()
        return runCatching {
            gson.fromJson(raw, Snapshot::class.java)?.results.orEmpty().mapNotNull { dto ->
                val id = dto.id?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val text = AssistantOutputSanitizer.sanitize(dto.text.orEmpty()).trim()
                if (text.isBlank()) return@mapNotNull null
                SchedulerResult(
                    id = id,
                    taskId = dto.taskId.orEmpty(),
                    taskName = dto.taskName.orEmpty(),
                    text = text,
                    createdAt = dto.createdAt
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun persist(results: List<SchedulerResult>) {
        val snapshot = Snapshot(results.map {
            Dto(it.id, it.taskId, it.taskName, it.text, it.createdAt)
        })
        prefs.edit().putString(KEY_PENDING, gson.toJson(snapshot)).apply()
    }
}
