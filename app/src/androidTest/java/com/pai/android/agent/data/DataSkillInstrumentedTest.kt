package com.pai.android.agent.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.SkillResult
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DataSkillInstrumentedTest {

    private lateinit var context: Context
    private lateinit var skill: DataSkill
    private lateinit var files: MutableList<File>

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        skill = DataSkill(context)
        files = mutableListOf()
    }

    @After
    fun tearDown() {
        files.forEach { runCatching { it.delete() } }
    }

    @Test
    fun csvQueryRunsSqlOverTheDataTable() = runBlocking {
        val csv = File(context.filesDir, "data-test-${System.currentTimeMillis()}.csv")
        files.add(csv)
        csv.writeText(
            """
            city,amount
            Moscow,10
            Kazan,5
            Moscow,7
            """.trimIndent()
        )
        val result = skill.execute(
            mapOf(
                "command" to "csv_query",
                "path" to csv.absolutePath,
                "sql" to "SELECT city, SUM(amount) AS total FROM data GROUP BY city ORDER BY total DESC"
            )
        )
        assertTrue("result=$result", result is SkillResult.Success)
        val message = (result as SkillResult.Success).message
        assertTrue(message, message.contains("Moscow"))
        assertTrue(message, message.contains("17"))
        assertTrue(message, message.contains("Kazan"))
    }

    @Test
    fun jsonWriteAndReadByKey() = runBlocking {
        val workspace = File(context.filesDir, "workspace").apply { mkdirs() }
        val json = File(workspace, "data-test-${System.currentTimeMillis()}.json")
        files.add(json)
        val write = skill.execute(
            mapOf(
                "command" to "json_write",
                "path" to json.absolutePath,
                "data" to """{"user":{"name":"Анна","roles":["admin"]}}"""
            )
        )
        assertTrue("result=$write", write is SkillResult.Success)

        val read = skill.execute(
            mapOf(
                "command" to "json_read",
                "path" to json.absolutePath,
                "key" to "user.name"
            )
        )
        assertTrue("result=$read", read is SkillResult.Success)
        assertTrue((read as SkillResult.Success).message.contains("Анна"))
    }

    @Test
    fun sqliteQueryIsReadOnlyAndReadsSchema() = runBlocking {
        val dbFile = File(context.filesDir, "data-test-${System.currentTimeMillis()}.db")
        files.add(dbFile)
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL("CREATE TABLE tasks (id INTEGER PRIMARY KEY, title TEXT)")
            db.execSQL("INSERT INTO tasks (title) VALUES ('one'), ('two')")
        }

        val schema = skill.execute(
            mapOf("command" to "sqlite_schema", "path" to dbFile.absolutePath)
        )
        assertTrue("result=$schema", schema is SkillResult.Success)
        assertTrue((schema as SkillResult.Success).message.contains("tasks"))

        val select = skill.execute(
            mapOf(
                "command" to "sqlite_query",
                "path" to dbFile.absolutePath,
                "sql" to "SELECT title FROM tasks ORDER BY id"
            )
        )
        assertTrue("result=$select", select is SkillResult.Success)
        assertTrue((select as SkillResult.Success).message.contains("two"))

        val writeAttempt = skill.execute(
            mapOf(
                "command" to "sqlite_query",
                "path" to dbFile.absolutePath,
                "sql" to "DELETE FROM tasks"
            )
        )
        assertTrue("result=$writeAttempt", writeAttempt is SkillResult.Error)
        assertTrue(
            (writeAttempt as SkillResult.Error).message.contains("Разрешены только")
        )
    }

    @Test
    fun rejectsFilesOutsideAppDirectories() = runBlocking {
        val result = skill.execute(
            mapOf("command" to "csv_read", "path" to "/etc/hosts")
        )
        assertTrue("result=$result", result is SkillResult.Error)
    }
}
