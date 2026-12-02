package com.pai.android.agent.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryIntentTest {

    @Test
    fun detectsDifferentRetryPhrases() {
        assertTrue(RetryIntent.matches("попробуй ещё раз"))
        assertTrue(RetryIntent.matches("Попробуй еще раз!"))
        assertTrue(RetryIntent.matches("повтори"))
        assertTrue(RetryIntent.matches("сделай ещё попытку"))
        assertTrue(RetryIntent.matches("давай по новой"))
        assertTrue(RetryIntent.matches("try again"))
    }

    @Test
    fun keepsClarificationFromRetryMessage() {
        val result = RetryIntent.analyze("попробуй ещё раз получить данные по евро")
        assertTrue(result.isRetry)
        assertTrue(result.residualInstruction.contains("получить данные по евро"))

        val repeat = RetryIntent.analyze("повтори курс доллара")
        assertTrue(repeat.isRetry)
        assertTrue(repeat.residualInstruction.contains("курс доллара"))
    }

    @Test
    fun shortMarkerWithoutResidualHasNoInstruction() {
        val result = RetryIntent.analyze("ещё раз")
        assertTrue(result.isRetry)
        assertEquals("", result.residualInstruction)
    }

    @Test
    fun doesNotStealRealRequests() {
        assertFalse(RetryIntent.matches("исправь проект тетрис"))
        assertFalse(RetryIntent.matches("найди курс доллара и евро"))
        assertFalse(RetryIntent.matches("как работает цикл while"))
    }
}
