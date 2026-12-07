package com.pai.android.data.model

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Источник проиндексированного материала. */
enum class RagDocumentKind {
    FILE,
    MEMORY_FACTS,
    DAILY_MEMORY,
    NOTE
}

@Entity(
    tableName = "rag_documents",
    indices = [
        Index(value = ["sourceKey"], unique = true),
        Index(value = ["createdAt"]),
        Index(value = ["kind"])
    ]
)
data class RagDocumentEntity(
    @PrimaryKey
    val id: String,
    val sourceKey: String,
    val title: String,
    val kind: String = RagDocumentKind.FILE.name,
    val mimeType: String? = null,
    val charCount: Int = 0,
    val chunkCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "rag_chunks",
    foreignKeys = [
        ForeignKey(
            entity = RagDocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["documentId"]),
        Index(value = ["searchTerms"])
    ]
)
data class RagChunkEntity(
    @PrimaryKey
    val id: String,
    val documentId: String,
    val chunkIndex: Int,
    val text: String,
    /** Нормализованные термины для быстрого лексического поиска. */
    val searchTerms: String,
    val charCount: Int = text.length
)

/** Результат поиска: фрагмент и его документ. */
data class RagHit(
    val documentId: String,
    val documentTitle: String,
    val sourceKey: String,
    val chunkIndex: Int,
    val text: String,
    val score: Double,
    /** «стр. 12» или «лист: Продажи» — если удалось определить. */
    val location: String? = null
)
