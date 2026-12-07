package com.pai.android.agent.rag

import com.pai.android.data.model.RagHit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RagContextBuilderTest {

    private fun hit(index: Int, score: Double, text: String = "Фрагмент $index") = RagHit(
        documentId = "doc-$index",
        documentTitle = "Документ $index",
        sourceKey = "file:$index",
        chunkIndex = index,
        text = text,
        score = score
    )

    @Test
    fun injectsRelevantHitsForImplicitQuery() {
        val hits = listOf(hit(0, 0.9), hit(1, 0.7))

        assertTrue(RagContextBuilder.shouldInject("как работает увлажнитель", hits))
    }

    @Test
    fun skipsLowConfidenceAndEmptyHits() {
        assertFalse(RagContextBuilder.shouldInject("увлажнитель", emptyList()))
        assertFalse(RagContextBuilder.shouldInject("увлажнитель", listOf(hit(0, 0.2))))
    }

    @Test
    fun explicitDocumentQueryOverridesThreshold() {
        val hits = listOf(hit(0, 0.1))

        assertTrue(RagContextBuilder.shouldInject("найди в документах про увлажнитель", hits))
    }

    @Test
    fun liveWebQueryDoesNotPullDocuments() {
        val hits = listOf(hit(0, 5.0))

        assertFalse(RagContextBuilder.shouldInject("какая погода завтра", hits))
    }

    @Test
    fun formatKeepsOnlyTopThreeHits() {
        val hits = listOf(
            hit(0, 3.0, "Первый уникальный фрагмент"),
            hit(1, 2.0, "Второй уникальный фрагмент"),
            hit(2, 1.0, "Третий уникальный фрагмент"),
            hit(3, 0.5, "Четвёртый уникальный фрагмент")
        )

        val block = RagContextBuilder.format("найди в документах", hits)

        assertTrue(block.contains("Первый уникальный фрагмент"))
        assertTrue(block.contains("Третий уникальный фрагмент"))
        assertFalse(block.contains("Четвёртый уникальный фрагмент"))
        assertTrue(block.contains("Документ 1"))
        assertTrue(block.contains("ЛОКАЛЬНЫЙ ИНДЕКС"))
    }
}
