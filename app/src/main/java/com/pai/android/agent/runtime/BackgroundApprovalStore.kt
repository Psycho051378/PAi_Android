package com.pai.android.agent.runtime

import android.content.Context
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.google.gson.Gson
import com.pai.android.agent.permissions.PermissionSuggestion
import com.pai.android.worker.ApprovalActionWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class PendingBackgroundApproval(
    val requestId: String,
    val agentTaskId: String,
    val scheduledTaskId: String,
    val taskName: String,
    val title: String,
    val description: String,
    val risk: String,
    val effect: String,
    val createdAt: Long,
    val expiresAt: Long,
    /** Навык шага — для журнала действий; null в старых записях. */
    val skill: String? = null,
    /** Группа действия — для журнала действий; null в старых записях. */
    val group: String? = null,
    /** Область, которую можно сохранить кнопкой «Разрешить всегда». */
    val suggestionDomain: String? = null,
    val suggestionResource: String? = null,
    val suggestionActions: List<String>? = null,
    val suggestionLabel: String? = null,
    val suggestionExpiryMs: Long? = null
)

/**
 * Durable-очередь подтверждений для фоновых задач.
 *
 * Раньше фоновый запуск при необходимости подтверждения просто падал.
 * Теперь запрос сохраняется, показывается уведомление, а решение
 * пользователя обрабатывает worker.
 */
@Singleton
class BackgroundApprovalStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val PREFS = "background_approvals"
        private const val KEY = "pending"
        private const val TTL_MS = 30 * 60_000L
    }

    private data class Snapshot(val items: List<PendingBackgroundApproval>? = null)

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val gson = Gson()
    @Volatile
    private var cache: List<PendingBackgroundApproval>? = null

    /**
     * Запросы, которые уже обрабатывает worker. Не даёт двум нажатиям
     * на «Разрешить» запустить задачу дважды. При смерти процесса Set
     * очищается, а запись в prefs остаётся — WorkManager повторит работу.
     */
    private val processing = mutableSetOf<String>()

    @Synchronized
    fun enqueue(
        agentTaskId: String,
        scheduledTaskId: String,
        taskName: String,
        approval: ApprovalRequest,
        skill: String? = null,
        group: String? = null,
        suggestion: PermissionSuggestion? = null,
        now: Long = System.currentTimeMillis()
    ): PendingBackgroundApproval {
        val pending = PendingBackgroundApproval(
            requestId = approval.id,
            agentTaskId = agentTaskId,
            scheduledTaskId = scheduledTaskId,
            taskName = taskName,
            title = approval.title,
            description = approval.description,
            risk = approval.risk.name,
            effect = approval.effect.name,
            createdAt = now,
            expiresAt = now + TTL_MS,
            skill = skill,
            group = group,
            suggestionDomain = suggestion?.domain,
            suggestionResource = suggestion?.resourcePattern,
            suggestionActions = suggestion?.actions?.toList(),
            suggestionLabel = suggestion?.label,
            suggestionExpiryMs = suggestion?.defaultExpiryMs
        )
        val next = (load() + pending).takeLast(20)
        persist(next)
        scheduleExpiry(pending)
        return pending
    }

    private fun scheduleExpiry(pending: PendingBackgroundApproval) {
        runCatching {
            val request = OneTimeWorkRequestBuilder<ApprovalActionWorker>()
                .setInitialDelay(TTL_MS, TimeUnit.MILLISECONDS)
                .setInputData(
                    Data.Builder()
                        .putString(ApprovalActionWorker.KEY_REQUEST_ID, pending.requestId)
                        .putString(ApprovalActionWorker.KEY_DECISION, "EXPIRE")
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }

    @Synchronized
    fun get(requestId: String): PendingBackgroundApproval? =
        load().firstOrNull { it.requestId == requestId }

    /**
     * Атомарно забирает запрос в обработку. Повторный вызов для того же id
     * вернёт null, пока не вызван [complete] или [release].
     */
    @Synchronized
    fun claim(requestId: String): PendingBackgroundApproval? {
        val found = load().firstOrNull { it.requestId == requestId } ?: return null
        if (!processing.add(requestId)) return null
        return found
    }

    /** Решение обработано: убираем запрос из очереди. */
    @Synchronized
    fun complete(requestId: String) {
        processing.remove(requestId)
        removeFromStore(requestId)
    }

    /** Обработка сорвалась: возвращаем запрос в очередь для повтора. */
    @Synchronized
    fun release(requestId: String) {
        processing.remove(requestId)
    }

    @Synchronized
    fun remove(requestId: String): PendingBackgroundApproval? {
        processing.remove(requestId)
        val current = load()
        val found = current.firstOrNull { it.requestId == requestId } ?: return null
        removeFromStore(requestId)
        return found
    }

    private fun removeFromStore(requestId: String) {
        persist(load().filterNot { it.requestId == requestId })
    }

    fun all(): List<PendingBackgroundApproval> = load()

    private fun load(): List<PendingBackgroundApproval> {
        cache?.let { return it }
        val raw = prefs.getString(KEY, null)
        val parsed = if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching {
                gson.fromJson(raw, Snapshot::class.java)?.items.orEmpty()
            }.getOrDefault(emptyList())
        }
        cache = parsed
        return parsed
    }

    private fun persist(items: List<PendingBackgroundApproval>) {
        cache = items
        prefs.edit().putString(KEY, gson.toJson(Snapshot(items))).apply()
    }
}
