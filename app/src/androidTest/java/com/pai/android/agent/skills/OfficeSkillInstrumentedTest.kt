package com.pai.android.agent.skills

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.SkillResult
import com.pai.android.agent.runtime.DebugAgentEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfficeSkillInstrumentedTest {

    @Test
    fun createWithoutQueryFailsInsteadOfReturningHelpText() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val entry = EntryPointAccessors.fromApplication(
            context.applicationContext,
            DebugAgentEntryPoint::class.java
        )
        val skill = entry.officeSkill()

        val result = runBlocking {
            skill.execute(
                mapOf(
                    "action" to "excel_create",
                    "path" to "organizations.xlsx"
                )
            )
        }

        assertTrue("expected error, got $result", result is SkillResult.Error)
        assertTrue(
            (result as SkillResult.Error).message.contains("query", ignoreCase = true)
        )
    }
}
