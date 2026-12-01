package com.pai.android.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.data.model.AgentStepEntity
import com.pai.android.data.model.AgentTaskEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Чистка журнала задач: завершённые удаляются вместе с шагами, активные
 * остаются доступными для resume.
 */
@RunWith(AndroidJUnit4::class)
class AgentTaskDaoInstrumentedTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: AgentTaskDao

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java
        ).allowMainThreadQueries().build()
        dao = db.agentTaskDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun task(id: String, status: String) = AgentTaskEntity(
        id = id,
        chatId = "chat",
        goal = "goal $id",
        query = "query $id",
        status = status
    )

    private fun step(taskId: String, index: Int) = AgentStepEntity(
        id = "$taskId-step-$index",
        taskId = taskId,
        stepIndex = index,
        title = "step",
        skill = "ai_chat",
        paramsJson = "{}",
        effect = "READ",
        risk = "LOW",
        status = "COMPLETED"
    )

    @Test
    fun deletesOnlyFinishedTasksAndTheirSteps() = runBlocking {
        dao.insertTask(task("done", "COMPLETED"))
        dao.insertTask(task("failed", "FAILED"))
        dao.insertTask(task("running", "RUNNING"))
        dao.insertStep(step("done", 0))
        dao.insertStep(step("failed", 0))
        dao.insertStep(step("running", 0))

        val deleted = dao.deleteFinishedTasks()
        val remaining = dao.observeRecent(10).first()

        assertEquals(2, deleted)
        assertEquals(listOf("running"), remaining.map { it.id })
        assertEquals(1, dao.getSteps("running").size)
        assertEquals(0, dao.getSteps("done").size)
        assertEquals(0, dao.getSteps("failed").size)
    }

    @Test
    fun deletesSingleTaskWithSteps() = runBlocking {
        dao.insertTask(task("one", "RUNNING"))
        dao.insertStep(step("one", 0))

        dao.deleteSteps("one")
        dao.deleteTask("one")

        assertEquals(null, dao.getTask("one"))
        assertEquals(0, dao.getSteps("one").size)
    }
}
