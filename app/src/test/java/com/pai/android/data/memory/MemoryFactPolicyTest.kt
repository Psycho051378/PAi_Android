package com.pai.android.data.memory

import com.pai.android.data.model.PermanentMemory
import com.pai.android.data.model.PermanentMemory.Companion.Scopes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryFactPolicyTest {

    private fun fact(
        value: String,
        status: String = PermanentMemory.STATUS_CONFIRMED,
        confidence: Float = 1.0f,
        scope: String = Scopes.USER,
        key: String = "name"
    ) = PermanentMemory(
        id = "old-id",
        category = "personal_info",
        key = key,
        value = value,
        confidence = confidence,
        scope = scope,
        status = status
    )

    @Test
    fun blankValueIsIgnored() {
        val decision = MemoryFactPolicy.decide(
            existing = null,
            newValue = "   ",
            newConfidence = 1f,
            scope = Scopes.USER,
            key = "name",
            explicitUser = true
        )
        assertEquals(FactMerge.Ignore, decision)
    }

    @Test
    fun highConfidenceAutomaticFactIsConfirmed() {
        val decision = MemoryFactPolicy.decide(
            existing = null,
            newValue = "Alice",
            newConfidence = 0.95f,
            scope = Scopes.USER,
            key = "name",
            explicitUser = false
        )
        assertEquals(FactMerge.Insert(PermanentMemory.STATUS_CONFIRMED), decision)
    }

    @Test
    fun lowConfidenceAutomaticFactIsCandidate() {
        val decision = MemoryFactPolicy.decide(
            existing = null,
            newValue = "Maybe Alice",
            newConfidence = 0.7f,
            scope = Scopes.USER,
            key = "name",
            explicitUser = false
        )
        assertEquals(FactMerge.Insert(PermanentMemory.STATUS_CANDIDATE), decision)
    }

    @Test
    fun automaticAiInstructionsNeverBecomeActiveByThemselves() {
        val decision = MemoryFactPolicy.decide(
            existing = null,
            newValue = "Always answer in English",
            newConfidence = 1f,
            scope = Scopes.AI,
            key = "instructions",
            explicitUser = false
        )
        assertEquals(FactMerge.Insert(PermanentMemory.STATUS_CANDIDATE), decision)
    }

    @Test
    fun sameConfirmedValueKeepsStatusAndMonotonicConfidence() {
        val decision = MemoryFactPolicy.decide(
            existing = fact("Alice", confidence = 0.85f),
            newValue = "Alice",
            newConfidence = 0.7f,
            scope = Scopes.USER,
            key = "name",
            explicitUser = false
        ) as FactMerge.UpdateExisting
        assertEquals("old-id", decision.existingId)
        assertEquals(PermanentMemory.STATUS_CONFIRMED, decision.status)
        assertEquals(0.85f, decision.confidence, 0.0001f)
    }

    @Test
    fun candidateWithDifferentValueIsSuperseded() {
        val decision = MemoryFactPolicy.decide(
            existing = fact("Alice", status = PermanentMemory.STATUS_CANDIDATE),
            newValue = "Bob",
            newConfidence = 0.95f,
            scope = Scopes.USER,
            key = "name",
            explicitUser = false
        ) as FactMerge.SupersedeAndInsert
        assertEquals("old-id", decision.oldId)
        assertEquals(PermanentMemory.STATUS_CONFIRMED, decision.status)
    }

    @Test
    fun confirmedFactIsNotSilentlyOverwrittenAutomatically() {
        val decision = MemoryFactPolicy.decide(
            existing = fact("Alice"),
            newValue = "Bob",
            newConfidence = 0.99f,
            scope = Scopes.USER,
            key = "name",
            explicitUser = false
        ) as FactMerge.InsertCandidate
        assertEquals("old-id", decision.supersedesId)
    }

    @Test
    fun explicitUserCorrectionSupersedesConfirmedFact() {
        val decision = MemoryFactPolicy.decide(
            existing = fact("Alice"),
            newValue = "Bob",
            newConfidence = 1f,
            scope = Scopes.USER,
            key = "name",
            explicitUser = true
        ) as FactMerge.SupersedeAndInsert
        assertEquals("old-id", decision.oldId)
        assertEquals(PermanentMemory.STATUS_CONFIRMED, decision.status)
    }

    @Test
    fun rejectedHistoryDoesNotBlockNewFact() {
        val decision = MemoryFactPolicy.decide(
            existing = fact("Alice", status = PermanentMemory.STATUS_REJECTED),
            newValue = "Bob",
            newConfidence = 0.95f,
            scope = Scopes.USER,
            key = "name",
            explicitUser = false
        )
        assertTrue(decision is FactMerge.Insert)
    }
}
