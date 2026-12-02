package com.pai.android.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.pai.android.data.model.AgentStepEntity
import com.pai.android.data.model.AgentTaskEntity
import kotlinx.coroutines.flow.Flow

/**
 * DAO журнала агентных задач.
 */
@Dao
interface AgentTaskDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTask(task: AgentTaskEntity)

    @Update
    suspend fun updateTask(task: AgentTaskEntity)

    @Query("SELECT * FROM agent_tasks WHERE id = :id")
    suspend fun getTask(id: String): AgentTaskEntity?

    @Query("SELECT * FROM agent_tasks ORDER BY createdAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<AgentTaskEntity>>

    @Query("SELECT * FROM agent_tasks WHERE status IN ('PLANNING', 'RUNNING', 'AWAITING_APPROVAL', 'VERIFYING') ORDER BY createdAt")
    suspend fun getResumable(): List<AgentTaskEntity>

    @Query("SELECT * FROM agent_tasks WHERE chatId = :chatId ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLatestForChat(chatId: String): AgentTaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStep(step: AgentStepEntity)

    @Update
    suspend fun updateStep(step: AgentStepEntity)

    @Query("SELECT * FROM agent_steps WHERE taskId = :taskId ORDER BY stepIndex")
    suspend fun getSteps(taskId: String): List<AgentStepEntity>

    @Query("SELECT * FROM agent_steps WHERE taskId = :taskId ORDER BY stepIndex")
    fun observeSteps(taskId: String): Flow<List<AgentStepEntity>>

    @Query("DELETE FROM agent_tasks WHERE id = :taskId")
    suspend fun deleteTask(taskId: String)

    @Query("DELETE FROM agent_steps WHERE taskId = :taskId")
    suspend fun deleteSteps(taskId: String)

    /** Чистит только завершённые задачи; активные и ждущие подтверждения не трогаем. */
    @Query(
        "DELETE FROM agent_steps WHERE taskId IN (" +
            "SELECT id FROM agent_tasks WHERE status IN ('COMPLETED', 'FAILED', 'CANCELLED'))"
    )
    suspend fun deleteFinishedSteps()

    @Query("DELETE FROM agent_tasks WHERE status IN ('COMPLETED', 'FAILED', 'CANCELLED')")
    suspend fun deleteFinishedTasks(): Int
}
