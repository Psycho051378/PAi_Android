package com.pai.android.agent.skills

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillTriggerMatcherTest {

    @Test
    fun `matches Russian trigger inside a Russian sentence`() {
        assertTrue(SkillTriggerMatcher.matches("какая погода сегодня", "погода"))
        assertTrue(SkillTriggerMatcher.matches("ПРИВЕТ", "привет"))
        assertTrue(SkillTriggerMatcher.matches("узнай курс доллара", "курс"))
    }

    @Test
    fun `matches English trigger case-insensitively`() {
        assertTrue(SkillTriggerMatcher.matches("what is the weather today", "weather"))
        assertTrue(SkillTriggerMatcher.matches("NEWS digest", "news"))
    }

    @Test
    fun `does not match a trigger inside another word`() {
        assertFalse(SkillTriggerMatcher.matches("погодный виджет", "погода"))
        assertFalse(SkillTriggerMatcher.matches("weatherman", "weather"))
        assertFalse(SkillTriggerMatcher.matches("курсовой проект", "курс"))
    }

    @Test
    fun `punctuation and underscores are boundaries`() {
        assertTrue(SkillTriggerMatcher.matches("погода, пожалуйста", "погода"))
        assertTrue(SkillTriggerMatcher.matches("(погода)", "погода"))
        assertTrue(SkillTriggerMatcher.matches("skill_weather", "weather"))
    }

    @Test
    fun `blank trigger never matches`() {
        assertFalse(SkillTriggerMatcher.matches("anything", ""))
        assertFalse(SkillTriggerMatcher.matches("anything", "   "))
    }

    @Test
    fun `matchesAny checks all triggers`() {
        assertTrue(SkillTriggerMatcher.matchesAny("нужна погода", listOf("курс", "погода")))
        assertFalse(SkillTriggerMatcher.matchesAny("нужен курс", listOf("погода", "новости")))
    }
}
