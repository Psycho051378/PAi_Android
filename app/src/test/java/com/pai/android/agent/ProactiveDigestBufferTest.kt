package com.pai.android.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProactiveDigestBufferTest {

    private fun suggestion(key: String, text: String, priority: Int = 50) =
        ProactiveSuggestion(text = text, priority = priority, category = "test", key = key)

    @Test
    fun lowPriorityItemsAreCombined() {
        val buffer = ProactiveDigestBuffer()
        val start = System.currentTimeMillis()
        buffer.enqueue(suggestion("a", "Первое"), now = start)
        buffer.enqueue(suggestion("b", "Второе"), now = start)
        assertNull(buffer.flushIfDue(start + 1000, 20 * 60_000L))

        val digest = buffer.flushIfDue(start + 21 * 60_000L, 20 * 60_000L)
        assertNotNull(digest)
        assertEquals("digest", digest!!.category)
        assertTrue(digest.text.contains("Первое"))
        assertTrue(digest.text.contains("Второе"))
        // После отправки буфер пуст.
        assertNull(buffer.flushIfDue(start + 60 * 60_000L, 20 * 60_000L))
    }

    @Test
    fun immediatePriorityIsNotBuffered() {
        val buffer = ProactiveDigestBuffer()
        buffer.enqueue(suggestion("battery", "Критический заряд", priority = 90))
        assertNull(buffer.flushIfDue(System.currentTimeMillis() + 60 * 60_000L, 1_000L))
    }
}
