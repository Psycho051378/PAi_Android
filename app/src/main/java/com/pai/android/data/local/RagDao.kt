package com.pai.android.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.pai.android.data.model.RagChunkEntity
import com.pai.android.data.model.RagDocumentEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RagDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDocument(document: RagDocumentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChunks(chunks: List<RagChunkEntity>)

    @Query("SELECT * FROM rag_documents ORDER BY updatedAt DESC")
    fun observeDocuments(): Flow<List<RagDocumentEntity>>

    @Query("SELECT * FROM rag_documents ORDER BY updatedAt DESC")
    suspend fun documents(): List<RagDocumentEntity>

    @Query("SELECT * FROM rag_documents WHERE sourceKey = :sourceKey LIMIT 1")
    suspend fun documentBySource(sourceKey: String): RagDocumentEntity?

    @Query("SELECT * FROM rag_documents WHERE id = :id LIMIT 1")
    suspend fun documentById(id: String): RagDocumentEntity?

    @Query("SELECT * FROM rag_documents WHERE title LIKE '%' || :query || '%' ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun documentsByTitle(query: String, limit: Int): List<RagDocumentEntity>

    @Query("DELETE FROM rag_documents WHERE sourceKey = :sourceKey")
    suspend fun deleteBySource(sourceKey: String)

    @Query("DELETE FROM rag_chunks WHERE documentId = :documentId")
    suspend fun deleteChunksByDocument(documentId: String)

    @Query("DELETE FROM rag_documents WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM rag_documents")
    suspend fun clearDocuments()

    @Query("SELECT * FROM rag_chunks LIMIT :limit")
    suspend fun chunks(limit: Int): List<RagChunkEntity>

    @Query("SELECT COUNT(*) FROM rag_chunks")
    suspend fun chunkCount(): Int

    @Query("SELECT COUNT(*) FROM rag_documents")
    suspend fun documentCount(): Int

    @Query("SELECT EXISTS(SELECT 1 FROM rag_documents)")
    suspend fun hasDocuments(): Boolean
}
