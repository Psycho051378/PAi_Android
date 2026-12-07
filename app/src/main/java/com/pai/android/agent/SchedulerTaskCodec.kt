package com.pai.android.agent

import com.google.gson.Gson

/**
 * Сериализация задач планировщика в permanent memory.
 *
 * Gson выбран намеренно: кодек можно проверить обычным JVM-тестом и он не
 * зависит от android.org.json. Старые записи без новых полей читаются с
 * безопасными значениями по умолчанию.
 */
object SchedulerTaskCodec {

    private data class SnapshotDto(val tasks: List<TaskDto>? = null)

    private data class TaskDto(
        val id: String? = null,
        val name: String? = null,
        val prompt: String? = null,
        val cron: String? = null,
        val enabled: Boolean = true,
        val interval: Int = 0,
        val lastRunAt: Long = 0L,
        val createdAt: Long = 0L,
        val lastStatus: String? = null,
        val lastResult: String? = null,
        val lastNotifiedAt: Long = 0L,
        val approvalMode: String? = null,
        val attempts: Int = 0,
        val maxAttempts: Int = 3,
        val nextRetryAt: Long = 0L
    )

    private val gson = Gson()

    fun encode(tasks: List<ScheduledTask>): String {
        val snapshot = SnapshotDto(tasks.map {
            TaskDto(
                id = it.id,
                name = it.name,
                prompt = it.prompt,
                cron = it.cronExpression,
                enabled = it.enabled,
                interval = it.intervalMinutes,
                lastRunAt = it.lastRunAt,
                createdAt = it.createdAt,
                lastStatus = it.lastStatus,
                lastResult = it.lastResult,
                lastNotifiedAt = it.lastNotifiedAt,
                approvalMode = it.approvalMode,
                attempts = it.attempts,
                maxAttempts = it.maxAttempts,
                nextRetryAt = it.nextRetryAt
            )
        })
        return gson.toJson(snapshot)
    }

    fun decode(raw: String, now: Long = System.currentTimeMillis()): List<ScheduledTask> {
        val snapshot = runCatching {
            gson.fromJson(raw, SnapshotDto::class.java)
        }.getOrNull() ?: return emptyList()

        return snapshot.tasks.orEmpty().mapNotNull { dto ->
            val id = dto.id?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = dto.name.orEmpty().ifBlank { id }
            val prompt = dto.prompt.orEmpty()
            val created = dto.createdAt.takeIf { it > 0 }
                ?: dto.lastRunAt.takeIf { it > 0 }
                ?: now
            val status = when (dto.lastStatus?.uppercase()) {
                "SUCCESS", "FAILED", "RUNNING", "IDLE", "RETRY",
                "AWAITING_APPROVAL", "REJECTED", "EXPIRED" -> dto.lastStatus!!.uppercase()
                else -> "IDLE"
            }
            ScheduledTask(
                id = id,
                name = name,
                prompt = prompt,
                cronExpression = dto.cron.orEmpty(),
                enabled = dto.enabled,
                intervalMinutes = dto.interval.coerceAtLeast(0),
                lastRunAt = dto.lastRunAt.coerceAtLeast(0),
                createdAt = created,
                lastStatus = if (status == "RUNNING") "FAILED" else status,
                lastResult = dto.lastResult.orEmpty(),
                lastNotifiedAt = dto.lastNotifiedAt.coerceAtLeast(0),
                approvalMode = dto.approvalMode
                    ?.uppercase()
                    ?.takeIf { it in setOf("ASK_EVERY", "BALANCED", "FULL_AUTO") }
                    ?: "BALANCED",
                attempts = dto.attempts.coerceAtLeast(0),
                maxAttempts = dto.maxAttempts.coerceIn(1, 10),
                nextRetryAt = dto.nextRetryAt.coerceAtLeast(0)
            )
        }
    }
}
