package com.pai.android.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermanentMemoryStatusTest {

    private fun fact(
        status: String = PermanentMemory.STATUS_CONFIRMED,
        validUntil: Long? = null
    ) = PermanentMemory(
        category = "personal_info",
        key = "name",
        value = "Alice",
        confidence = 0.8f,
        status = status,
        validUntil = validUntil
    )

    @Test
    fun confirmedUnexpiredFactIsActive() {
        assertTrue(fact(validUntil = System.currentTimeMillis() + 60_000).isActive())
        assertTrue(fact(validUntil = null).isActive())
    }

    @Test
    fun expiredOrNonConfirmedFactIsNotActive() {
        assertFalse(fact(validUntil = System.currentTimeMillis() - 1_000).isActive())
        assertFalse(fact(status = PermanentMemory.STATUS_CANDIDATE).isActive())
        assertFalse(fact(status = PermanentMemory.STATUS_SUPERSEDED).isActive())
        assertFalse(fact(status = PermanentMemory.STATUS_EXPIRED).isActive())
    }

    @Test
    fun updateValueDoesNotLowerConfidence() {
        val updated = fact().updateValue("Bob", 0.4f)
        assertEquals("Bob", updated.value)
        assertEquals(0.8f, updated.confidence, 0.0001f)
    }
}
