package com.pai.android.agent.research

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
class ResearchSkillInstrumentedTest {

    @Test
    fun listAndStatusAreAvailableThroughHilt() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val skill = EntryPointAccessors.fromApplication(
            context.applicationContext,
            DebugAgentEntryPoint::class.java
        ).researchSkill()

        val list = runBlocking { skill.execute(mapOf("action" to "list")) }
        assertTrue("list failed: $list", list is SkillResult.Success)

        val missing = runBlocking {
            skill.execute(mapOf("action" to "status", "session_id" to "missing"))
        }
        assertTrue("missing status should be an error", missing is SkillResult.Error)
    }
}
