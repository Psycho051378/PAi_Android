package com.pai.android.agent.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RagRankerTest {

    private fun chunk(
        id: String,
        title: String,
        index: Int,
        text: String
    ) = RagSearchChunk(
        chunkId = id,
        documentId = "doc-$title",
        documentTitle = title,
        sourceKey = "file:$title",
        chunkIndex = index,
        text = text,
        tokens = RagTokenizer.terms(title) + RagTokenizer.terms(text)
    )

    private val chunks = listOf(
        chunk(
            "1",
            "Умный дом",
            0,
            "Увлажнитель Xiaomi включается командой, если устройство в той же Wi-Fi сети."
        ),
        chunk(
            "2",
            "Рецепты",
            0,
            "Для борща нужны свёкла, капуста, морковь и мясо."
        ),
        chunk(
            "3",
            "Документы",
            0,
            "Договор аренды квартиры хранится в папке documents."
        ),
        chunk(
            "4",
            "Умный дом",
            1,
            "Лампа Yeelight поддерживает яркость, цвет и цветовую температуру."
        )
    )

    @Test
    fun ranksRelevantChunkAboveUnrelated() {
        val ranked = RagRanker.rank("как включить увлажнитель", chunks, limit = 3)

        assertTrue(ranked.isNotEmpty())
        assertEquals("1", ranked.first().chunk.chunkId)
    }

    @Test
    fun supportsRussianMorphologyByPrefix() {
        // «документ» должен найти «Документы» по префиксу.
        val ranked = RagRanker.rank("документ", chunks, limit = 3)

        assertEquals("3", ranked.first().chunk.chunkId)
    }

    @Test
    fun noMatchesReturnsEmpty() {
        val ranked = RagRanker.rank("квантовая хромодинамика", chunks, limit = 3)

        assertTrue(ranked.isEmpty())
    }

    @Test
    fun stopWordsOnlyQueryReturnsEmpty() {
        val ranked = RagRanker.rank("и в на с", chunks, limit = 3)

        assertTrue(ranked.isEmpty())
    }
}
