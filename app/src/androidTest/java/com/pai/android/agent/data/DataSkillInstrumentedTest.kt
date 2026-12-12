package com.pai.android.agent.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
    fun pdfMergeSplitExtractAndRotate() = runBlocking {
        val workspace = File(context.filesDir, "workspace").apply { mkdirs() }
        val dir = File(workspace, "pdf-test-${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val first = copyAsset("test_a.pdf", dir)
            val second = copyAsset("test_b.pdf", dir)

            val info = skill.execute(
                mapOf("command" to "pdf_info", "path" to first.absolutePath)
            )
            assertTrue("info=$info", info is SkillResult.Success)

            val merged = File(dir, "merged.pdf")
            val merge = skill.execute(
                mapOf(
                    "command" to "pdf_merge",
                    "paths" to listOf(first.absolutePath, second.absolutePath),
                    "output" to merged.absolutePath
                )
            )
            assertTrue("merge=$merge", merge is SkillResult.Success)
            assertTrue(merged.isFile && merged.length() > 0)

            val splitDir = File(dir, "split")
            val split = skill.execute(
                mapOf(
                    "command" to "pdf_split",
                    "path" to merged.absolutePath,
                    "output" to splitDir.absolutePath
                )
            )
            assertTrue("split=$split", split is SkillResult.Success)
            assertTrue(splitDir.listFiles()?.isNotEmpty() == true)

            val extracted = File(dir, "extracted.pdf")
            val extract = skill.execute(
                mapOf(
                    "command" to "pdf_extract_pages",
                    "path" to merged.absolutePath,
                    "pages" to "2",
                    "output" to extracted.absolutePath
                )
            )
            assertTrue("extract=$extract", extract is SkillResult.Success)
            assertTrue(extracted.isFile)

            val rotated = File(dir, "rotated.pdf")
            val rotate = skill.execute(
                mapOf(
                    "command" to "pdf_rotate",
                    "path" to extracted.absolutePath,
                    "pages" to "1",
                    "degrees" to 90,
                    "output" to rotated.absolutePath
                )
            )
            assertTrue("rotate=$rotate", rotate is SkillResult.Success)
            assertTrue(rotated.isFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun copyAsset(name: String, dir: File): File {
        val target = File(dir, name)
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        return target
    }

    @Test
    fun csvProfileAnomaliesAndChart() = runBlocking {
        val workspace = File(context.filesDir, "workspace").apply { mkdirs() }
        val dir = File(workspace, "csv-test-${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val csv = File(dir, "data.csv")
            csv.writeText(
                """
                city,amount
                Moscow,10
                Kazan,5
                Moscow,7
                Moscow,1000
                Kazan,6
                Moscow,11
                Kazan,4
                Moscow,9
                """.trimIndent()
            )
            val profile = skill.execute(
                mapOf("command" to "csv_profile", "path" to csv.absolutePath)
            )
            assertTrue("profile=$profile", profile is SkillResult.Success)
            assertTrue((profile as SkillResult.Success).message.contains("amount"))

            val anomalies = skill.execute(
                mapOf("command" to "csv_anomalies", "path" to csv.absolutePath)
            )
            assertTrue("anomalies=$anomalies", anomalies is SkillResult.Success)
            assertTrue((anomalies as SkillResult.Success).message.contains("1000"))

            val chart = File(dir, "chart.svg")
            val result = skill.execute(
                mapOf(
                    "command" to "csv_chart",
                    "path" to csv.absolutePath,
                    "x" to "city",
                    "y" to "amount",
                    "output" to chart.absolutePath
                )
            )
            assertTrue("chart=$result", result is SkillResult.Success)
            assertTrue(chart.isFile && chart.length() > 0)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsFilesOutsideAppDirectories() = runBlocking {
        val result = skill.execute(
            mapOf("command" to "csv_read", "path" to "/etc/hosts")
        )
        assertTrue("result=$result", result is SkillResult.Error)
    }
}
