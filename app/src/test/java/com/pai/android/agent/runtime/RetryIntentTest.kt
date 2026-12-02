package com.pai.android.agent.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryIntentTest {

    @Test
    fun detectsShortRetryPhrases() {
        assertTrue(RetryIntent.matches("попробуй ещё раз"))
        assertTrue(RetryIntent.matches("Попробуй еще раз!"))
        assertTrue(RetryIntent.matches("повтори"))
        assertTrue(RetryIntent.matches("try again"))
    }

    @Test
    fun doesNotStealRealRequests() {
        assertFalse(RetryIntent.matches("попробуй ещё раз получить данные по евро"))
        assertFalse(RetryIntent.matches("исправь проект тетрис"))
        assertFalse(RetryIntent.matches("повтори курс доллара"))
    }
}
