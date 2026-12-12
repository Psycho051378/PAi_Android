package com.pai.android.agent.delegate

import android.content.Context
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Небольшой JSON-журнал фоновых делегирований. Переживает перезапуск
 * процесса. Незавершённые задачи возвращаются в PENDING: WorkManager
 * перезапустит job с того же места, а не превратит его в тупик.
 */
@Singleton
class DelegateJobStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val file = File(context.filesDir, "delegate_jobs.json")
    private val gson = Gson()
    private val lock = Any()

    fun load(): List<DelegateJobSnapshot> {
        synchronized(lock) {
            if (!file.isFile) return emptyList()
            val parsed = runCatching {
                gson.fromJson(
                    file.readText(Charsets.UTF_8),
                    Array<DelegateJobSnapshot>::class.java
                )?.toList().orEmpty()
            }.getOrDefault(emptyList())
            return parsed.map { job ->
                val tasks = job.tasks.map { task ->
                    if (task.status == DelegateTaskStatus.RUNNING ||
                        task.status == DelegateTaskStatus.PENDING
                    ) {
                        task.copy(
                            status = DelegateTaskStatus.PENDING,
                            error = "",
                            startedAt = 0L,
                            finishedAt = 0L
                        )
                    } else {
                        task
                    }
                }
                if (job.status == DelegateJobStatus.RUNNING) {
                    job.copy(
                        tasks = tasks,
                        updatedAt = System.currentTimeMillis()
                    )
                } else {
                    job.copy(tasks = tasks)
                }
            }
        }
    }

    fun save(jobs: Collection<DelegateJobSnapshot>) = synchronized(lock) {
        runCatching {
            file.parentFile?.mkdirs()
            val ordered = jobs.sortedByDescending { it.createdAt }.take(MAX_JOBS)
            file.writeText(gson.toJson(ordered), Charsets.UTF_8)
        }
        Unit
    }

    companion object {
        private const val MAX_JOBS = 30
    }
}
