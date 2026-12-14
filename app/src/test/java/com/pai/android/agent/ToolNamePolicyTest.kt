package com.pai.android.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolNamePolicyTest {

    @Test
    fun acceptsProviderSafeNames() {
        assertTrue(ToolNamePolicy.isValid("app_help"))
        assertTrue(ToolNamePolicy.isValid("task_scheduler"))
        assertTrue(ToolNamePolicy.isValid("ext_my-skill_2"))
        assertTrue(ToolNamePolicy.isValid("A".repeat(64)))
    }

    @Test
    fun rejectsProviderUnsafeNames() {
        assertFalse(ToolNamePolicy.isValid(""))
        assertFalse(ToolNamePolicy.isValid("ext_МойНавык"))
        assertFalse(ToolNamePolicy.isValid("ext_my.skill"))
        assertFalse(ToolNamePolicy.isValid("ext_my skill"))
        assertFalse(ToolNamePolicy.isValid("A".repeat(65)))
    }
}
