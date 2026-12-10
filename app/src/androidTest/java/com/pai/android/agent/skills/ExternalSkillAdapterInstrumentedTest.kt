package com.pai.android.agent.skills

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.Intent
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ExternalSkillAdapterInstrumentedTest {

    private lateinit var dir: File
    private lateinit var adapter: ExternalSkillAdapter

    private val python = object : Skill {
        override val name = "python"
        override val description = "test python runner"
        override fun canHandle(intent: Intent, query: String, params: Map<String, Any>) = false
        override suspend fun execute(params: Map<String, Any>): SkillResult {
            val code = params["code"]?.toString().orEmpty()
            val query = params["query"]?.toString().orEmpty()
            val run = PythonVerifier.runWithOutput(code, query)
            return if (run.ok) {
                SkillResult.Success(run.output)
            } else {
                SkillResult.Error(run.error)
            }
        }
    }

    @Before
    fun setUp() {
        PythonVerifier.init(ApplicationProvider.getApplicationContext())
        dir = File(
            ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir,
            "external-skill-test"
        ).apply { mkdirs() }
        File(dir, "miles.py").writeText(
            """
            import re
            n = re.search(r'\d+', query).group(0)
            print(n + ' miles = ' + str(round(int(n) * 1.609344, 2)) + ' kilometers')
            """.trimIndent()
        )
        adapter = ExternalSkillAdapter(
            manifest = SkillManifest(
                id = "miles",
                name = "Miles Converter",
                version = "1.0",
                description = "Converts miles to km. Example: 10 miles = 16.09 km",
                instructions = "convert miles",
                type = "python",
                mainScript = "miles.py",
                triggers = listOf("miles"),
                tests = listOf(SkillTestCase("10 miles", "16.09")),
                enabled = true
            ),
            pythonSkill = python,
            skillsDir = dir.absolutePath
        )
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun usesTheOriginalQueryInsteadOfTheManifestExample() = runBlocking {
        val result = adapter.execute(
            mapOf(
                "query" to "10 miles",
                "_original_query" to "переведи 215 миль в километры"
            )
        )
        assertTrue(result is SkillResult.Success)
        val message = (result as SkillResult.Success).message
        assertTrue(message, message.contains("215"))
        assertFalse(message, message.contains("10 miles"))
    }

    @Test
    fun keepsAnActualUserQueryThatMatchesATestInput() = runBlocking {
        val result = adapter.execute(
            mapOf(
                "query" to "10 miles",
                "_original_query" to "10 miles"
            )
        )
        val message = (result as SkillResult.Success).message
        assertTrue(message, message.contains("10 miles"))
    }
}
