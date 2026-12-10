package com.pai.android.agent.skills.forge

import com.pai.android.agent.skills.SkillForge
import com.pai.android.agent.skills.SkillManifest
import com.pai.android.agent.skills.SkillSigner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillForgeTest {

    private class FakeModel(
        private val responses: MutableList<Result<String>>
    ) : ForgeModel {
        val prompts = mutableListOf<String>()
        override suspend fun complete(systemPrompt: String, userPrompt: String): Result<String> {
            prompts.add(userPrompt)
            if (responses.isEmpty()) return Result.failure(IllegalStateException("no response"))
            return responses.removeAt(0)
        }
    }

    private class FakePolicy(var result: ForgePolicyResult) : ForgePolicy {
        override fun check(code: String, capabilities: Set<String>): ForgePolicyResult = result
    }

    private class FakeSigner : SkillSigner {
        override fun sign(manifest: SkillManifest): String = "sig-${manifest.id}"
        override fun verify(manifest: SkillManifest): Boolean =
            manifest.signature == sign(manifest)
    }

    private class FakeResearch : ForgeResearch {
        override suspend fun research(goal: String): ForgeResearchResult =
            ForgeResearchResult(
                summary = "Official source: https://www.lme.com/en/data",
                sources = listOf("https://www.lme.com/en/data")
            )
    }

    private class FakeStore : ForgeStore {
        var writtenManifest: SkillManifest? = null
        var writtenCode: String? = null
        var remembered: SkillManifest? = null
        override fun uniqueId(preferred: String): String = preferred
        override fun write(manifest: SkillManifest, code: String): String? {
            writtenManifest = manifest
            writtenCode = code
            return "/tmp/${manifest.id}.json"
        }
        override suspend fun remember(manifest: SkillManifest) {
            remembered = manifest
        }
    }

    private val generationJson = """
        {
          "id": "Weather Pro",
          "name": "Weather Pro",
          "description": "Shows weather",
          "triggers": ["погода"],
          "capabilities": ["network"],
          "code": "print('sunny')",
          "tests": [
            {"input": "Moscow", "expected_contains": "sunny"},
            {"input": "Sochi", "expected_contains": "sunny"}
          ],
          "smoke_input": "Moscow"
        }
    """.trimIndent()

    private val reviewJson = """{"matches_goal":true,"reason":"код печатает результат"}"""

    private fun forge(
        model: FakeModel,
        policy: FakePolicy = FakePolicy(ForgePolicyResult(true)),
        store: FakeStore = FakeStore()
    ) = SkillForge(model, policy, FakeSigner(), store, FakeResearch()).let { forge ->
        forge to runBlocking { forge.forge("узнать погоду") }
    }

    @Test
    fun `valid forge saves a disabled signed skill with tests`() {
        val model = FakeModel(
            mutableListOf(Result.success(generationJson), Result.success(reviewJson))
        )
        val store = FakeStore()
        val (_, outcome) = forge(model, store = store)

        assertTrue(outcome.success)
        assertEquals(2, outcome.tests)
        assertTrue(outcome.message.contains("ВЫКЛЮЧЕННЫМ"))
        assertEquals(2, model.prompts.size)
        val manifest = store.writtenManifest
        assertNotNull(manifest)
        assertFalse(manifest!!.enabled)
        assertEquals("sig-weather_pro", manifest.signature)
        assertEquals(2, manifest.tests.size)
        assertEquals(listOf("network"), manifest.capabilities)
        assertTrue(manifest.sha256.matches(Regex("[0-9a-f]{64}")))
        assertEquals(manifest, store.remembered)
        assertEquals("print('sunny')", store.writtenCode)
    }

    @Test
    fun `retries after reviewer rejection and succeeds on a later attempt`() {
        val rejected = Result.success("""{"matches_goal":false,"reason":"использован прокси"}""")
        val model = FakeModel(
            mutableListOf(
                Result.success(generationJson), rejected,
                Result.success(generationJson), Result.success(reviewJson)
            )
        )
        val store = FakeStore()
        val (_, outcome) = forge(model, store = store)

        assertTrue(outcome.success)
        assertEquals(2, outcome.attempts.size)
        assertTrue(outcome.message.contains("Попыток: 2"))
        assertTrue(outcome.attempts.first().detail.contains("прокси"))
        assertNotNull(store.writtenManifest)
    }

    @Test
    fun `repairs invalid JSON and retries`() {
        val model = FakeModel(
            mutableListOf(
                Result.success("not json at all"),
                Result.success(generationJson),
                Result.success(reviewJson)
            )
        )
        val store = FakeStore()
        val (_, outcome) = forge(model, store = store)

        assertTrue(outcome.success)
        assertEquals(2, outcome.attempts.size)
        assertTrue(outcome.attempts.first().stage.contains("манифест"))
        assertNotNull(store.writtenManifest)
    }

    @Test
    fun `policy failure retries and prevents write`() {
        val model = FakeModel(
            mutableListOf(
                Result.success(generationJson),
                Result.success(generationJson),
                Result.success(generationJson)
            )
        )
        val store = FakeStore()
        val (_, outcome) = forge(
            model,
            policy = FakePolicy(ForgePolicyResult(false, listOf("subprocess запрещён"))),
            store = store
        )

        assertFalse(outcome.success)
        assertTrue(outcome.message.contains("subprocess"))
        assertEquals(3, model.prompts.size)
        assertEquals(3, outcome.attempts.size)
        assertNull(store.writtenManifest)
    }

    @Test
    fun `review rejection prevents write`() {
        val rejected = Result.success("""{"matches_goal":false,"reason":"печатает константу"}""")
        val model = FakeModel(
            mutableListOf(
                Result.success(generationJson), rejected,
                Result.success(generationJson), rejected,
                Result.success(generationJson), rejected
            )
        )
        val store = FakeStore()
        val (_, outcome) = forge(model, store = store)

        assertFalse(outcome.success)
        assertTrue(outcome.message.contains("печатает константу"))
        assertEquals(6, model.prompts.size)
        assertEquals(3, outcome.attempts.size)
        assertNull(store.writtenManifest)
    }

    @Test
    fun `missing tests is rejected before review`() {
        val json = """
            {"id":"x","name":"X","description":"d","triggers":["x"],"code":"print(1)"}
        """.trimIndent()
        val model = FakeModel(
            mutableListOf(
                Result.success(json),
                Result.success(json),
                Result.success(json)
            )
        )
        val store = FakeStore()
        val (_, outcome) = forge(model, store = store)

        assertFalse(outcome.success)
        assertEquals(3, model.prompts.size)
        assertNull(store.writtenManifest)
    }

    @Test
    fun `generation failure is reported`() {
        val model = FakeModel(mutableListOf(Result.failure(IllegalStateException("offline"))))
        val store = FakeStore()
        val (_, outcome) = forge(model, store = store)

        assertFalse(outcome.success)
        assertTrue(outcome.message.contains("offline"))
        assertNull(store.writtenManifest)
    }

    @Test
    fun `promote signs a tested scratch script`() {
        val model = FakeModel(mutableListOf(Result.success(reviewJson)))
        val store = FakeStore()
        val forge = SkillForge(
            model,
            FakePolicy(ForgePolicyResult(true)),
            FakeSigner(),
            store,
            FakeResearch()
        )
        val outcome = runBlocking {
            forge.promote(
                goal = "считать цены",
                code = "print('ok')",
                nameHint = "Price helper",
                tests = listOf(com.pai.android.agent.skills.SkillTestCase("x", "ok")),
                capabilities = emptyList()
            )
        }

        assertTrue(outcome.success)
        assertEquals(1, outcome.tests)
        assertTrue(outcome.message.contains("scratchpad"))
        assertEquals(1, model.prompts.size)
        val manifest = store.writtenManifest
        assertNotNull(manifest)
        assertFalse(manifest!!.enabled)
        assertEquals("sig-price_helper", manifest.signature)
        assertEquals(1, manifest.tests.size)
    }

    @Test
    fun `promote rejects a reviewer veto`() {
        val model = FakeModel(
            mutableListOf(
                Result.success("""{"matches_goal":false,"reason":"не тот источник"}""")
            )
        )
        val store = FakeStore()
        val forge = SkillForge(
            model,
            FakePolicy(ForgePolicyResult(true)),
            FakeSigner(),
            store,
            FakeResearch()
        )
        val outcome = runBlocking {
            forge.promote("цены источника", "print('lg')", "Source prices")
        }
        assertFalse(outcome.success)
        assertTrue(outcome.message.contains("не тот источник"))
        assertNull(store.writtenManifest)
    }

    @Test
    fun `write failure is reported`() {
        val model = FakeModel(
            mutableListOf(Result.success(generationJson), Result.success(reviewJson))
        )
        val store = object : ForgeStore {
            override fun uniqueId(preferred: String): String = preferred
            override fun write(manifest: SkillManifest, code: String): String? = null
            override suspend fun remember(manifest: SkillManifest) = Unit
        }
        val forge = SkillForge(
            model,
            FakePolicy(ForgePolicyResult(true)),
            FakeSigner(),
            store,
            FakeResearch()
        )
        val outcome = runBlocking { forge.forge("узнать погоду") }

        assertFalse(outcome.success)
        assertTrue(outcome.message.contains("записать"))
    }
}
