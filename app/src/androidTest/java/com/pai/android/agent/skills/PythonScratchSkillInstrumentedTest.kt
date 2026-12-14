package com.pai.android.agent.skills

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.SkillResult
import com.pai.android.agent.skills.forge.ForgeModel
import com.pai.android.agent.skills.forge.ForgePolicy
import com.pai.android.agent.skills.forge.ForgePolicyResult
import com.pai.android.agent.skills.forge.ForgeResearch
import com.pai.android.agent.skills.forge.ForgeResearchResult
import com.pai.android.agent.skills.forge.ForgeStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PythonScratchSkillInstrumentedTest {

    private lateinit var skill: PythonScratchSkill
    private val id = "test_scratch_${System.currentTimeMillis()}"

    private val dummyForge = SkillForge(
        model = object : ForgeModel {
            override suspend fun complete(systemPrompt: String, userPrompt: String) =
                Result.failure<String>(IllegalStateException("not used"))
        },
        policy = object : ForgePolicy {
            override fun check(code: String, capabilities: Set<String>) =
                ForgePolicyResult(true)
        },
        signer = object : SkillSigner {
            override fun sign(manifest: SkillManifest) = "sig"
            override fun verify(manifest: SkillManifest) = true
        },
        store = object : ForgeStore {
            override fun uniqueId(preferred: String) = preferred
            override fun write(manifest: SkillManifest, code: String): String? = null
            override suspend fun remember(manifest: SkillManifest) = Unit
        },
        research = object : ForgeResearch {
            override suspend fun research(goal: String) = ForgeResearchResult("")
        }
    )

    @Before
    fun setUp() {
        skill = PythonScratchSkill(
            ApplicationProvider.getApplicationContext(),
            dummyForge
        )
    }

    @After
    fun cleanUp() {
        runBlocking { skill.discardById(id) }
    }

    @Test
    fun writeRunInspectAndDiscard() = runBlocking {
        val write = skill.execute(
            mapOf("command" to "write", "id" to id, "code" to "print('hello-' + query)")
        )
        assertTrue(write is SkillResult.Success)

        val run = skill.execute(
            mapOf("command" to "run", "id" to id, "query" to "x")
        )
        assertTrue(run is SkillResult.Success)
        assertTrue((run as SkillResult.Success).message.contains("hello-x"))

        val inspect = skill.execute(mapOf("command" to "inspect", "id" to id))
        assertTrue(inspect is SkillResult.Success)
        assertTrue((inspect as SkillResult.Success).message.contains("hello-x"))

        val list = skill.execute(mapOf("command" to "list"))
        assertTrue((list as SkillResult.Success).message.contains(id))

        assertTrue(skill.discardById(id))
        val after = skill.execute(mapOf("command" to "inspect", "id" to id))
        assertTrue(after is SkillResult.Error)
    }

    @Test
    fun policyBlocksDangerousScratchCode() = runBlocking {
        val result = skill.execute(
            mapOf(
                "command" to "run",
                "id" to id,
                "code" to "import subprocess\nsubprocess.run(['ls'])"
            )
        )
        assertTrue(result is SkillResult.Error)
        assertFalse((result as SkillResult.Error).message.contains("hello"))
    }
}
