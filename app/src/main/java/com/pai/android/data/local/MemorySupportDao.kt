package com.pai.android.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.pai.android.data.model.DailyMemoryTermEntity
import com.pai.android.data.model.DailyTermHit
import com.pai.android.data.model.FactExtractionJobEntity
import com.pai.android.data.model.FactTermHit
import com.pai.android.data.model.MemoryTermEntity

@Dao
interface MemorySupportDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTerms(terms: List<MemoryTermEntity>)

    @Query("DELETE FROM memory_terms WHERE factId = :factId")
    suspend fun deleteTermsForFact(factId: String)

    @Query("""
        SELECT factId, COUNT(*) AS hits
        FROM memory_terms
        WHERE term IN (:terms)
        GROUP BY factId
        ORDER BY hits DESC
        LIMIT :limit
    """)
    suspend fun findFactIds(terms: List<String>, limit: Int): List<FactTermHit>

    @Query("SELECT COUNT(*) FROM memory_terms WHERE factId = :factId")
    suspend fun countTermsForFact(factId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDailyTerms(terms: List<DailyMemoryTermEntity>)

    @Query("DELETE FROM daily_memory_terms WHERE dailyId = :dailyId")
    suspend fun deleteTermsForDaily(dailyId: String)

    @Query("SELECT COUNT(*) FROM daily_memory_terms WHERE dailyId = :dailyId")
    suspend fun countTermsForDaily(dailyId: String): Int

    @Query("""
        SELECT dailyId, COUNT(*) AS hits
        FROM daily_memory_terms
        WHERE term IN (:terms)
        GROUP BY dailyId
        ORDER BY hits DESC
        LIMIT :limit
    """)
    suspend fun findDailyIds(terms: List<String>, limit: Int): List<DailyTermHit>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertJob(job: FactExtractionJobEntity)

    @Query("SELECT * FROM fact_extraction_jobs WHERE status = 'PENDING' ORDER BY createdAt LIMIT :limit")
    suspend fun getPendingJobs(limit: Int): List<FactExtractionJobEntity>

    @Query("UPDATE fact_extraction_jobs SET status = 'PENDING' WHERE status = 'PROCESSING'")
    suspend fun resetProcessingJobs()

    @Query("SELECT COUNT(*) FROM fact_extraction_jobs WHERE status = 'PENDING'")
    suspend fun countPendingJobs(): Int

    @Query("UPDATE fact_extraction_jobs SET status = :status, attempts = :attempts, error = :error, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setJobState(
        id: String,
        status: String,
        attempts: Int,
        error: String?,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("DELETE FROM fact_extraction_jobs WHERE status = 'DONE' AND updatedAt < :before")
    suspend fun deleteDoneJobsBefore(before: Long)

    @Query("DELETE FROM fact_extraction_jobs WHERE status IN ('DONE', 'FAILED') AND updatedAt < :before")
    suspend fun deleteFinishedJobsBefore(before: Long): Int
}
