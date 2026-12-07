package com.pai.android.agent.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.PaiApplication
import com.pai.android.data.model.RagDocumentKind
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Проверяет реальную индексацию и лексический поиск через Room.
 */
@RunWith(AndroidJUnit4::class)
class RagRepositoryInstrumentedTest {

    @Test
    fun indexesAndFindsDocumentChunk() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<PaiApplication>()
        val repository = EntryPointAccessors
            .fromApplication(app, DebugAgentEntryPoint::class.java)
            .ragRepository()
        val marker = "ragtest${System.currentTimeMillis()}"
        val title = "Тестовый документ $marker"
        val sourceKey = "test:$marker"

        try {
            val result = repository.indexText(
                sourceKey = sourceKey,
                title = title,
                kind = RagDocumentKind.NOTE,
                mimeType = "text/plain",
                text = "Здесь описан уникальный увлажнитель $marker с автозаправкой."
            )
            assertTrue(result.error ?: "", result.success)
            assertTrue(result.chunks >= 1)

            val hits = repository.search("увлажнитель $marker", limit = 3)
            assertTrue(hits.isNotEmpty())
            assertEquals(title, hits.first().documentTitle)
            assertTrue(hits.first().text.contains(marker))
        } finally {
            val doc = repository.documentBySource(sourceKey)
            if (doc != null) repository.deleteDocument(doc.id)
        }
    }
}
