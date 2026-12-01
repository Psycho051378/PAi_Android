package com.pai.android.data.model

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * Токен-индекс факта. Заменяет серию LIKE-запросов на один поиск по терминам.
 * Токены нормализуются в MemoryTokenizer (lowercase, ё→е, без стоп-слов).
 */
@Entity(
    tableName = "memory_terms",
    primaryKeys = ["factId", "term"],
    foreignKeys = [
        ForeignKey(
            entity = PermanentMemory::class,
            parentColumns = ["id"],
            childColumns = ["factId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["term"]), Index(value = ["factId"])]
)
data class MemoryTermEntity(
    val factId: String,
    val term: String
)

/**
 * Токен-индекс дневной записи.
 */
@Entity(
    tableName = "daily_memory_terms",
    primaryKeys = ["dailyId", "term"],
    foreignKeys = [
        ForeignKey(
            entity = DailyMemory::class,
            parentColumns = ["id"],
            childColumns = ["dailyId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["term"]), Index(value = ["dailyId"])]
)
data class DailyMemoryTermEntity(
    val dailyId: String,
    val term: String
)

/**
 * Очередь извлечения фактов: пара сообщений, которую нужно обработать
 * одним батчем. Переживает рестарт и сетевые сбои.
 */
@Entity(
    tableName = "fact_extraction_jobs",
    indices = [Index(value = ["status"]), Index(value = ["chatId"]), Index(value = ["createdAt"])]
)
data class FactExtractionJobEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val chatId: String,
    val userMessageId: String,
    val assistantMessageId: String,
    val userText: String,
    val assistantText: String,
    val status: String = STATUS_PENDING,
    val attempts: Int = 0,
    val error: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val STATUS_PENDING = "PENDING"
        const val STATUS_PROCESSING = "PROCESSING"
        const val STATUS_DONE = "DONE"
        const val STATUS_FAILED = "FAILED"
    }
}

data class FactTermHit(val factId: String, val hits: Int)
data class DailyTermHit(val dailyId: String, val hits: Int)
