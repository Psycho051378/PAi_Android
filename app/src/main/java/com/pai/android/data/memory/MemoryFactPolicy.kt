package com.pai.android.data.memory

import com.pai.android.data.model.PermanentMemory
import com.pai.android.data.model.PermanentMemory.Companion.STATUS_CANDIDATE
import com.pai.android.data.model.PermanentMemory.Companion.STATUS_CONFIRMED
import com.pai.android.data.model.PermanentMemory.Companion.STATUS_REJECTED
import com.pai.android.data.model.PermanentMemory.Companion.STATUS_SUPERSEDED

/**
 * Решение о записи факта. Чистая логика, тестируется без Room.
 */
sealed class FactMerge {
    data class Insert(
        val status: String,
        val supersedesId: String? = null
    ) : FactMerge()

    data class UpdateExisting(
        val existingId: String,
        val value: String,
        val confidence: Float,
        val status: String
    ) : FactMerge()

    data class SupersedeAndInsert(
        val oldId: String,
        val status: String
    ) : FactMerge()

    data class InsertCandidate(
        val supersedesId: String
    ) : FactMerge()

    object Ignore : FactMerge()
}

object MemoryFactPolicy {

    fun decide(
        existing: PermanentMemory?,
        newValue: String,
        newConfidence: Float,
        scope: String,
        key: String,
        explicitUser: Boolean
    ): FactMerge {
        val value = newValue.trim()
        if (value.isBlank()) return FactMerge.Ignore
        val confidence = newConfidence.coerceIn(0f, 1f)

        val newStatus = when {
            explicitUser -> STATUS_CONFIRMED
            // Инструкции для ассистента из автоматического извлечения не
            // должны становиться активными без человека.
            scope == PermanentMemory.Companion.Scopes.AI &&
                key in setOf("instructions", "behavior", "personality") -> STATUS_CANDIDATE
            confidence >= 0.9f -> STATUS_CONFIRMED
            else -> STATUS_CANDIDATE
        }

        if (existing == null ||
            existing.status == STATUS_REJECTED ||
            existing.status == STATUS_SUPERSEDED
        ) {
            return FactMerge.Insert(newStatus)
        }

        if (existing.value.trim() == value) {
            return FactMerge.UpdateExisting(
                existingId = existing.id,
                value = value,
                confidence = maxOf(existing.confidence, confidence),
                status = if (explicitUser) STATUS_CONFIRMED else existing.status
            )
        }

        // Кандидат не считается истиной: новое значение заменяет его.
        if (existing.status == STATUS_CANDIDATE) {
            return FactMerge.SupersedeAndInsert(existing.id, newStatus)
        }

        // Подтверждённый факт нельзя менять автоматически.
        if (existing.status == STATUS_CONFIRMED && !explicitUser) {
            return FactMerge.InsertCandidate(existing.id)
        }

        return FactMerge.SupersedeAndInsert(existing.id, newStatus)
    }
}
