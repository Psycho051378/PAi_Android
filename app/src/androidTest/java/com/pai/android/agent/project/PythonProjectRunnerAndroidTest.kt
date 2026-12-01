package com.pai.android.agent.project

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Реальный запуск Python-теста через Chaquopy: успешный и падающий сценарии.
 */
@RunWith(AndroidJUnit4::class)
class PythonProjectRunnerAndroidTest {

    private lateinit var projectDir: File
    private lateinit var runner: PythonProjectRunner

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        runner = PythonProjectRunner(context)
        projectDir = File(
            context.getExternalFilesDir(null),
            "workspace/projects/python_runner_test"
        )
        projectDir.mkdirs()
        File(projectDir, "main.py").writeText("def add(a, b):\n    return a + b\n")
    }

    @After
    fun tearDown() {
        projectDir.deleteRecursively()
    }

    @Test
    fun passesValidTest() = runBlocking {
        val test = File(projectDir, "test_project.py")
        test.writeText("from main import add\nassert add(2, 3) == 5\n")
        val outcome = runner.run(projectDir, test)
        assertTrue("Ожидался успех: ${outcome.error}\n${outcome.output}", outcome.verified)
    }

    @Test
    fun reportsFailedAssertion() = runBlocking {
        val test = File(projectDir, "test_project.py")
        test.writeText("from main import add\nassert add(2, 3) == 6\n")
        val outcome = runner.run(projectDir, test)
        assertFalse(outcome.verified)
        assertTrue(outcome.output.contains("AssertionError") || outcome.output.contains("assert"))
    }
}
