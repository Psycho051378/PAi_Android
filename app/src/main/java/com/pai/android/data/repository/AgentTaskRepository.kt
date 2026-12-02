package com.pai.android.data.repository

import com.pai.android.data.local.AgentTaskDao
import com.pai.android.data.model.AgentStepEntity
import com.pai.android.data.model.AgentTaskEntity
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Репозиторий журнала агентных задач.
 * Все изменения проходят через него, чтобы UI и рантайм видели одинаковое состояние.
 */
@Singleton
class AgentTaskRepository @Inject constructor(
    private val dao: AgentTaskDao
) {

    suspend fun saveTask(task: AgentTaskEntity) {
        dao.updateTask(task)
    }

    suspend fun createTask(task: AgentTaskEntity) {
        dao.insertTask(task)
    }

    suspend fun getTask(taskId: String): AgentTaskEntity? = dao.getTask(taskId)

    fun observeRecent(limit: Int = 20): Flow<List<AgentTaskEntity>> = dao.observeRecent(limit)

    suspend fun getResumable(): List<AgentTaskEntity> = dao.getResumable()

    suspend fun getLatestForChat(chatId: String): AgentTaskEntity? =
        dao.getLatestForChat(chatId)

    suspend fun saveStep(step: AgentStepEntity) {
        dao.insertStep(step)
    }

    suspend fun updateStep(step: AgentStepEntity) {
        dao.updateStep(step)
    }

    suspend fun getSteps(taskId: String): List<AgentStepEntity> = dao.getSteps(taskId)

    fun observeSteps(taskId: String): Flow<List<AgentStepEntity>> = dao.observeSteps(taskId)

    suspend fun deleteTask(taskId: String) {
        dao.deleteSteps(taskId)
        dao.deleteTask(taskId)
    }

    /** Удаляет завершённые задачи вместе с шагами. Возвращает число задач. */
    suspend fun deleteFinishedTasks(): Int {
        dao.deleteFinishedSteps()
        return dao.deleteFinishedTasks()
    }
}
