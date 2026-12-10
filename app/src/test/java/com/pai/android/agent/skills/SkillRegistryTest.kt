package com.pai.android.agent.skills

import com.pai.android.agent.Intent
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillRegistry
import com.pai.android.agent.SkillResult
import org.junit.Assert.assertEquals
import org.junit.Test

class SkillRegistryTest {

    private class FakeSkill(
        override val name: String,
        private val matches: Boolean
    ) : Skill {
        override val description: String = name
        override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean =
            matches
        override suspend fun execute(params: Map<String, Any>): SkillResult =
            SkillResult.Success("ok")
    }

    @Test
    fun `built-in wins over external when both match a trigger`() {
        val registry = SkillRegistry()
        registry.register(FakeSkill("weather", true))
        registry.register(FakeSkill("ext_weather", true))

        val found = registry.findSkill(Intent.CHAT, "погода", emptyMap())
        assertEquals("weather", found?.name)
    }

    @Test
    fun `explicit external command wins`() {
        val registry = SkillRegistry()
        registry.register(FakeSkill("weather", true))
        registry.register(FakeSkill("ext_weather", true))

        val found = registry.findSkill(
            Intent.CHAT,
            "погода",
            mapOf("command" to "ext_weather")
        )
        assertEquals("ext_weather", found?.name)
    }

    @Test
    fun `external is used when no built-in matches`() {
        val registry = SkillRegistry()
        registry.register(FakeSkill("weather", false))
        registry.register(FakeSkill("ext_weather", true))

        val found = registry.findSkill(Intent.CHAT, "погода", emptyMap())
        assertEquals("ext_weather", found?.name)
    }

    @Test
    fun `web fetch is preferred among built-ins`() {
        val registry = SkillRegistry()
        registry.register(FakeSkill("web_search", true))
        registry.register(FakeSkill("web_fetch", true))
        registry.register(FakeSkill("ext_weather", true))

        val found = registry.findSkill(Intent.SEARCH, "news", emptyMap())
        assertEquals("web_fetch", found?.name)
    }
}
