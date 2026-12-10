package com.pai.android.agent.skills.email

/**
 * Решение «полная или инкрементальная синхронизация» без JavaMail.
 */
data class EmailSyncPlan(
    val fullSync: Boolean,
    val startUid: Long,
    val sequenceStart: Int,
    val sequenceEnd: Int,
    val limit: Int,
    val reason: String
)

object EmailSyncPlanner {

    fun plan(
        state: EmailSyncStateEntity?,
        uidValidity: Long,
        messageCount: Int,
        uidNext: Long,
        limit: Int
    ): EmailSyncPlan {
        val safeLimit = limit.coerceIn(20, 500)
        val full = state == null ||
            uidValidity <= 0L ||
            state.uidValidity != uidValidity ||
            state.lastUid <= 0L
        if (full) {
            val start = if (messageCount <= 0) 1 else maxOf(1, messageCount - safeLimit + 1)
            val reason = when {
                state == null -> "первая синхронизация"
                state.uidValidity != uidValidity -> "UIDVALIDITY изменился"
                else -> "нет сохранённого UID"
            }
            return EmailSyncPlan(
                fullSync = true,
                startUid = 0L,
                sequenceStart = start,
                sequenceEnd = messageCount,
                limit = safeLimit,
                reason = reason
            )
        }
        var startUid = state.lastUid + 1
        if (uidNext > startUid && uidNext - startUid > safeLimit) {
            startUid = uidNext - safeLimit
        }
        return EmailSyncPlan(
            fullSync = false,
            startUid = maxOf(1L, startUid),
            sequenceStart = 0,
            sequenceEnd = 0,
            limit = safeLimit,
            reason = "новые письма после UID=${state.lastUid}"
        )
    }
}
