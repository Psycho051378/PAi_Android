package com.pai.android.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import com.pai.android.agent.tools.LaunchAppTool
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppLaunchSkillInstrumentedTest {

    private lateinit var skill: AppLaunchSkill

    @Before
    fun setUp() {
        // AI не нужен для локального поиска и информации о пакете.
        skill = AppLaunchSkill(ApplicationProvider.getApplicationContext(), aiRepository = null)
    }

    @Test
    fun listsInstalledApps() = runBlocking {
        val result = skill.execute(mapOf("command" to "list", "limit" to 10))
        assertTrue(result is SkillResult.Success)
        val message = (result as SkillResult.Success).message
        assertTrue(message.contains("Найдено приложений"))
        assertTrue((result.data?.get("apps") as? List<*>)?.isNotEmpty() == true)
    }

    @Test
    fun findsSettingsPackage() = runBlocking {
        val result = skill.execute(mapOf("command" to "info", "app_name" to "Settings"))
        assertTrue(result is SkillResult.Success)
        assertTrue((result as SkillResult.Success).message.contains("com.android.settings"))
    }

    @Test
    fun launchesByPackageName() = runBlocking {
        val result = skill.execute(
            mapOf("command" to "launch", "package_name" to "com.android.settings")
        )
        assertTrue(result is SkillResult.Success)
    }

    @Test
    fun toolWrapperPassesPackageName() = runBlocking {
        val result = LaunchAppTool(skill).execute(
            mapOf("command" to "info", "package_name" to "com.android.settings")
        )
        assertTrue(result is com.pai.android.agent.ToolResult.Success)
    }

    @Test
    fun unknownAppIsReported() = runBlocking {
        val result = skill.execute(
            mapOf("command" to "info", "app_name" to "definitely-not-installed-app-xyz")
        )
        assertTrue(result is SkillResult.Error)
    }
}
