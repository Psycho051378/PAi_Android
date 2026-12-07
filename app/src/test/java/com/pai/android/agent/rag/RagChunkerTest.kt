package com.pai.android.agent.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RagChunkerTest {

    @Test
    fun blankTextProducesNoChunks() {
        assertTrue(RagChunker.chunk("   \n\n  ").isEmpty())
    }

    @Test
    fun shortTextStaysOneChunk() {
        val chunks = RagChunker.chunk("Короткая заметка о лампе Yeelight.")

        assertEquals(1, chunks.size)
        assertEquals("Короткая заметка о лампе Yeelight.", chunks.first())
    }

    @Test
    fun longTextIsSplitAndKeepsOverlap() {
        val sentence = "Это предложение про умный дом и устройства. "
        val text = sentence.repeat(200)

        val chunks = RagChunker.chunk(text, maxChars = 600, overlapChars = 120)

        assertTrue(chunks.size > 2)
        assertTrue(chunks.all { it.length <= 600 })
        val tail = chunks.first().takeLast(40)
        assertTrue(
            "Следующий фрагмент должен содержать хвост предыдущего",
            chunks[1].contains(tail.substringAfter(' ').take(20))
        )
    }

    @Test
    fun longWordIsHardSplit() {
        val huge = "a".repeat(1500)

        val chunks = RagChunker.chunk(huge, maxChars = 500, overlapChars = 50)

        assertTrue(chunks.size >= 3)
        assertTrue(chunks.all { it.length <= 500 })
    }
}
