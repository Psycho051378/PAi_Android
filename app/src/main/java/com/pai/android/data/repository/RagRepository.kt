package com.pai.android.data.repository

import com.pai.android.agent.rag.RagChunker
import com.pai.android.agent.rag.RagRanker
import com.pai.android.agent.rag.RagSearchChunk
import com.pai.android.agent.rag.RagTokenizer
import com.pai.android.data.local.RagDao
import com.pai.android.data.model.RagChunkEntity
import com.pai.android.data.model.RagDocumentEntity
import com.pai.android.data.model.RagDocumentKind
import com.pai.android.data.model.RagHit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class RagIndexResult(
    val document: RagDocumentEntity?,
    val chunks: Int,
    val error: String? = null
) {
    val success: Boolean get() = document != null && error == null
}

/**
 * Локальный лексический RAG: документы режутся на фрагменты и ищутся
 * BM25-ранжированием без внешних эмбеддингов.
 */
@Singleton
class RagRepository @Inject constructor(
    private val dao: RagDao
) {
    companion object {
        const val MAX_CHUNKS_PER_DOCUMENT = 500
        const val MAX_SEARCH_CHUNKS = 6000
        const val MAX_DOCUMENTS = 200

        private val LOCATION = Regex("\\[(стр\\.\\s*\\d+|лист:\\s*[^]]+)]")
    }

    fun observeDocuments(): Flow<List<RagDocumentEntity>> = dao.observeDocuments()

    suspend fun documents(): List<RagDocumentEntity> = dao.documents()

    suspend fun documentBySource(sourceKey: String): RagDocumentEntity? =
        dao.documentBySource(sourceKey)

    suspend fun stats(): Pair<Int, Int> = dao.documentCount() to dao.chunkCount()

    suspend fun hasDocuments(): Boolean = dao.hasDocuments()

    suspend fun indexText(
        sourceKey: String,
        title: String,
        kind: RagDocumentKind,
        mimeType: String? = null,
        text: String
    ): RagIndexResult {
        val chunks = try {
            RagChunker.chunk(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return RagIndexResult(null, 0, "Не удалось разбить текст: ${e.message}")
        }
        if (chunks.isEmpty()) {
            return RagIndexResult(null, 0, "В документе нет текста для индексации")
        }
        val limited = chunks.take(MAX_CHUNKS_PER_DOCUMENT)
        return try {
            dao.documentBySource(sourceKey)?.let { old ->
                dao.deleteChunksByDocument(old.id)
                dao.deleteById(old.id)
            }
            val now = System.currentTimeMillis()
            val document = RagDocumentEntity(
                id = UUID.randomUUID().toString(),
                sourceKey = sourceKey,
                title = title.trim().ifBlank { "Без названия" }.take(300),
                kind = kind.name,
                mimeType = mimeType,
                charCount = text.length,
                chunkCount = limited.size,
                createdAt = now,
                updatedAt = now
            )
            dao.insertDocument(document)
            dao.insertChunks(
                limited.mapIndexed { index, chunk ->
                    RagChunkEntity(
                        id = UUID.randomUUID().toString(),
                        documentId = document.id,
                        chunkIndex = index,
                        text = chunk,
                        searchTerms = RagTokenizer.searchTerms(chunk),
                        charCount = chunk.length
                    )
                }
            )
            pruneDocuments()
            RagIndexResult(document, limited.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            println("RagRepository: index error: ${e.message}")
            RagIndexResult(null, 0, e.message ?: "Ошибка индексации")
        }
    }

    suspend fun search(query: String, limit: Int = 5): List<RagHit> {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return emptyList()
        val docs = dao.documents().associateBy { it.id }
        if (docs.isEmpty()) return emptyList()
        val rows = dao.chunks(MAX_SEARCH_CHUNKS)
        if (rows.isEmpty()) return emptyList()

        val searchChunks = rows.mapNotNull { row ->
            val doc = docs[row.documentId] ?: return@mapNotNull null
            RagSearchChunk(
                chunkId = row.id,
                documentId = row.documentId,
                documentTitle = doc.title,
                sourceKey = doc.sourceKey,
                chunkIndex = row.chunkIndex,
                text = row.text,
                tokens = RagTokenizer.terms(doc.title) +
                    row.searchTerms.split(' ').filter { it.isNotBlank() }
            )
        }
        return RagRanker.rank(trimmed, searchChunks, limit).map { ranked ->
            RagHit(
                documentId = ranked.chunk.documentId,
                documentTitle = ranked.chunk.documentTitle,
                sourceKey = ranked.chunk.sourceKey,
                chunkIndex = ranked.chunk.chunkIndex,
                text = ranked.chunk.text,
                score = ranked.score,
                location = LOCATION.find(ranked.chunk.text)
                    ?.groupValues?.get(1)?.trim()
            )
        }
    }

    suspend fun documentsByTitle(query: String, limit: Int = 10): List<RagDocumentEntity> =
        dao.documentsByTitle(query.trim(), limit)

    suspend fun deleteDocument(id: String) {
        dao.deleteById(id)
    }

    suspend fun clear() {
        dao.clearDocuments()
    }

    private suspend fun pruneDocuments() {
        val all = dao.documents()
        if (all.size <= MAX_DOCUMENTS) return
        all.sortedBy { it.updatedAt }
            .take(all.size - MAX_DOCUMENTS)
            .forEach { dao.deleteById(it.id) }
    }
}
