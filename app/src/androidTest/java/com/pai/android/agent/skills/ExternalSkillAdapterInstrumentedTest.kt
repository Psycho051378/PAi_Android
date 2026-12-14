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
            val paramsJson = params["params_json"]?.toString().orEmpty()
            val run = PythonVerifier.runWithOutput(code, query, paramsJson)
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
    fun typedParametersReachThePythonParamsDict() = runBlocking {
        File(dir, "typed.py").writeText(
            """
            value = float(params["value"])
            source = params["from_unit"]
            target = params["to_unit"]
            factor = 1.609344 if source == "miles" and target == "kilometers" else 0.621371192
            print(f"{value} {source} = {value * factor:.6f} {target}")
            """.trimIndent()
        )
        val typed = ExternalSkillAdapter(
            manifest = SkillManifest(
                id = "typed",
                name = "Typed Converter",
                version = "1.0",
                description = "typed converter",
                instructions = "convert",
                type = "python",
                mainScript = "typed.py",
                triggers = listOf("typed converter"),
                parametersSchema = """
                    {"type":"object","properties":{
                      "value":{"type":"number"},
                      "from_unit":{"enum":["miles","kilometers"]},
                      "to_unit":{"enum":["miles","kilometers"]}
                    },"required":["value","from_unit","to_unit"]}
                """.trimIndent(),
                enabled = true
            ),
            pythonSkill = python,
            skillsDir = dir.absolutePath
        )
        val result = typed.execute(
            mapOf(
                "value" to 215,
                "from_unit" to "miles",
                "to_unit" to "kilometers",
                "query" to "сколько км в 215 милях"
            )
        )
        assertTrue(result is SkillResult.Success)
        val message = (result as SkillResult.Success).message
        assertTrue(message, message.contains("215"))
        assertTrue(message, message.contains("346"))
    }

    @Test
    fun typedSkillRejectsMissingRequiredParams() = runBlocking {
        val typed = ExternalSkillAdapter(
            manifest = SkillManifest(
                id = "typed",
                name = "Typed Converter",
                version = "1.0",
                description = "typed converter",
                instructions = "convert",
                type = "python",
                mainScript = "miles.py",
                parametersSchema = """
                    {"type":"object","properties":{
                      "value":{"type":"number"},
                      "from_unit":{"type":"string"}
                    },"required":["value","from_unit"]}
                """.trimIndent(),
                enabled = true
            ),
            pythonSkill = python,
            skillsDir = dir.absolutePath
        )
        val result = typed.execute(mapOf("value" to 215))
        assertTrue(result is SkillResult.Error)
        assertTrue((result as SkillResult.Error).message.contains("неполные"))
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
