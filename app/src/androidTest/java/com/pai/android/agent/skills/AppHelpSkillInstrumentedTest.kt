package com.pai.android.agent.skills

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.SkillResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppHelpSkillInstrumentedTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val skill = AppHelpSkill(context)

    @Test
    fun answersYandexSetupInRussian() = runBlocking {
        val result = skill.execute(
            mapOf(
                "command" to "help_search",
                "query" to "как настроить Yandex Smart Home"
            )
        )
        assertTrue(result is SkillResult.Success)
        val message = (result as SkillResult.Success).message
        assertTrue(message.contains("iot:view"))
        assertTrue(message.contains("iot:control"))
        assertTrue(message.contains("Авторизация производителей"))
    }

    @Test
    fun answersXiaomiTokenInEnglish() = runBlocking {
        val result = skill.execute(
            mapOf(
                "command" to "help_search",
                "query" to "where do I get a Xiaomi token"
            )
        )
        assertTrue(result is SkillResult.Success)
        val message = (result as SkillResult.Success).message
        assertTrue(message.contains("Xiaomi"))
        assertTrue(message.contains("32"))
        assertTrue(message.contains("Manufacturer authorization"))
    }
}
