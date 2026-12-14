package com.pai.android.data.repository

import com.pai.android.data.local.ActionAuditDao
import com.pai.android.data.model.ActionAuditEntity
import com.pai.android.data.model.AuditDecision
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Локальный журнал решений по действиям агента.
 *
 * Пишется best-effort: сбой журнала не должен ломать саму задачу.
 * Значения параметров редактируются — секреты и содержимое сообщений
 * в журнал не попадают.
 */
@Singleton
class ActionAuditRepository @Inject constructor(
    private val dao: ActionAuditDao
) {
    companion object {
        const val RETENTION = 500

        private val SECRET_MARKERS = listOf(
            "password", "token", "secret", "key", "credential", "cookie", "auth"
        )
        private val CONTENT_KEYS = setOf(
            "body", "text", "content", "message", "prompt", "value", "query"
        )

        fun paramsPreview(params: Map<String, Any>): String =
            params.entries.take(12).joinToString(", ") { (key, value) ->
                val raw = value.toString()
                when {
                    SECRET_MARKERS.any { key.contains(it, ignoreCase = true) } ->
                        "$key=***"
                    key.lowercase(java.util.Locale.ROOT) in CONTENT_KEYS ->
                        "$key=(скрыто, ${raw.length} симв.)"
                    raw.length > 80 ->
                        "$key=${raw.take(77)}..."
                    else ->
                        "$key=$raw"
                }
            }.take(700)
    }

    suspend fun record(
        taskId: String,
        taskName: String,
        stepId: String?,
        stepTitle: String,
        skill: String,
        effect: String,
        risk: String,
        group: String,
        decision: AuditDecision,
        reason: String = "",
        params: Map<String, Any> = emptyMap()
    ) {
        try {
            dao.insert(
                ActionAuditEntity(
                    taskId = taskId,
                    taskName = taskName.take(160),
                    stepId = stepId,
                    stepTitle = stepTitle.take(300),
                    skill = skill.take(80),
                    effect = effect,
                    risk = risk,
                    group = group,
                    decision = decision.name,
                    reason = reason.take(600),
                    paramsPreview = paramsPreview(params)
                )
            )
            dao.prune(RETENTION)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            println("ActionAudit: ${e.message}")
        }
    }

    fun observeRecent(limit: Int = 300): Flow<List<ActionAuditEntity>> =
        dao.observeRecent(limit)

    suspend fun clear() {
        try {
            dao.clear()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            println("ActionAudit clear: ${e.message}")
        }
    }
}
