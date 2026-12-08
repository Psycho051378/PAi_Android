package com.pai.android.agent.permissions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionEvaluatorTest {

    private fun rule(
        domain: String,
        resource: String,
        actions: Set<String>,
        effect: PermissionEffect,
        taskId: String? = null,
        expiresAt: Long? = null
    ) = PermissionRule(
        domain = domain,
        resourcePattern = resource,
        actions = actions,
        effect = effect,
        label = "$domain/$resource",
        taskId = taskId,
        expiresAt = expiresAt
    )

    @Test
    fun roomRuleAllowsOnlyThatRoom() {
        val rules = listOf(rule("home", "room:living", setOf("control"), PermissionEffect.ALLOW))

        val living = PermissionEvaluator.evaluate(
            rules,
            PermissionRequest("home", mapOf("command" to "home_control", "group" to "Living"))
        )
        val bedroom = PermissionEvaluator.evaluate(
            rules,
            PermissionRequest("home", mapOf("command" to "home_control", "group" to "Bedroom"))
        )

        assertEquals(PermissionEffect.ALLOW, living?.effect)
        assertNull(bedroom)
    }

    @Test
    fun deviceAskOverridesBroadAllow() {
        val rules = listOf(
            rule("home", "room:living", setOf("control"), PermissionEffect.ALLOW),
            rule("home", "device:front_door", setOf("control"), PermissionEffect.ASK)
        )

        val decision = PermissionEvaluator.evaluate(
            rules,
            PermissionRequest(
                "home",
                mapOf("command" to "home_control", "group" to "Living", "device_name" to "Front Door")
            )
        )

        assertEquals(PermissionEffect.ASK, decision?.effect)
    }

    @Test
    fun filesRuleMatchesNestedPath() {
        val rules = listOf(rule("files", "projects/**", setOf("write"), PermissionEffect.ALLOW))

        val decision = PermissionEvaluator.evaluate(
            rules,
            PermissionRequest(
                "file_system",
                mapOf("command" to "write_file", "path" to "projects/app/README.md")
            )
        )

        assertEquals(PermissionEffect.ALLOW, decision?.effect)
    }

    @Test
    fun mcpRuleMatchesToolPattern() {
        val rules = listOf(
            rule("mcp", "mcp_deepwiki_*", setOf("call"), PermissionEffect.ALLOW)
        )

        val decision = PermissionEvaluator.evaluate(
            rules,
            PermissionRequest("mcp_deepwiki_search", emptyMap())
        )

        assertEquals(PermissionEffect.ALLOW, decision?.effect)
    }

    @Test
    fun taskRuleOnlyAppliesToThatTask() {
        val rules = listOf(
            rule("home", "*", setOf("control"), PermissionEffect.ALLOW, taskId = "evening")
        )

        assertNotNull(
            PermissionEvaluator.evaluate(
                rules,
                PermissionRequest("home", mapOf("command" to "home_control"), "evening")
            )
        )
        assertNull(
            PermissionEvaluator.evaluate(
                rules,
                PermissionRequest("home", mapOf("command" to "home_control"), "morning")
            )
        )
    }

    @Test
    fun expiredRuleIsIgnored() {
        val rules = listOf(
            rule("home", "*", setOf("control"), PermissionEffect.ALLOW, expiresAt = 1000L)
        )

        assertNull(
            PermissionEvaluator.evaluate(
                rules,
                PermissionRequest("home", mapOf("command" to "home_control")),
                now = 2000L
            )
        )
    }

    @Test
    fun denyWinsAtSameSpecificity() {
        val rules = listOf(
            rule("files", "*", setOf("delete"), PermissionEffect.ALLOW),
            rule("files", "*", setOf("delete"), PermissionEffect.DENY)
        )

        val decision = PermissionEvaluator.evaluate(
            rules,
            PermissionRequest("file_system", mapOf("command" to "delete", "path" to "a.txt"))
        )

        assertEquals(PermissionEffect.DENY, decision?.effect)
    }

    @Test
    fun newerUserAllowOverridesPresetAsk() {
        val preset = rule("home", "*", setOf("control"), PermissionEffect.ASK)
        val user = rule("home", "*", setOf("control"), PermissionEffect.ALLOW)
            .copy(priority = 10)
        val decision = PermissionEvaluator.evaluate(
            listOf(preset, user),
            PermissionRequest("home", mapOf("command" to "home_control"))
        )

        assertEquals(PermissionEffect.ALLOW, decision?.effect)
    }

    @Test
    fun suggestsConcreteRoomAndFileScopes() {
        val room = PermissionEvaluator.suggest(
            PermissionRequest("home", mapOf("command" to "home_control", "group" to "Living"))
        )
        val file = PermissionEvaluator.suggest(
            PermissionRequest("file_system", mapOf("command" to "write_file", "path" to "projects/app"))
        )

        assertEquals("room:living", room?.resourcePattern)
        assertTrue(room?.label.orEmpty().contains("living"))
        assertEquals("projects/app", file?.resourcePattern)
    }

    @Test
    fun presetsContainExpectedScopes() {
        val trusted = PermissionPresets.rules(PermissionPreset.TRUSTED_HOME)
        val dev = PermissionPresets.rules(PermissionPreset.DEVELOPER)

        assertTrue(trusted.any { it.domain == "home" && it.effect == PermissionEffect.ALLOW })
        assertTrue(dev.any { it.domain == "files" && "write" in it.actions && it.effect == PermissionEffect.ALLOW })
    }
}
