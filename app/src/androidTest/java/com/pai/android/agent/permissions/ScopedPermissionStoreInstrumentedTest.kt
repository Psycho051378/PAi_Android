package com.pai.android.agent.permissions

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.EntryPointAccessors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScopedPermissionStoreInstrumentedTest {

    @Test
    fun presetsAndRulesPersist() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("agent_permission_scopes", Context.MODE_PRIVATE)
            .edit().clear().commit()
        val store = ScopedPermissionStore(context)

        store.applyPreset(PermissionPreset.TRUSTED_HOME)
        assertTrue(store.rules().isNotEmpty())
        assertEquals(PermissionPreset.TRUSTED_HOME, store.preset())

        val rule = store.add(
            domain = "home",
            resourcePattern = "room:living",
            actions = setOf("control"),
            effect = PermissionEffect.ALLOW,
            label = "Гостиная",
            expiresAt = System.currentTimeMillis() + 60_000
        )
        assertTrue(store.activeRules().any { it.id == rule.id })

        store.clearExpired(System.currentTimeMillis() + 120_000)
        assertTrue(store.rules().none { it.id == rule.id })
    }

    @Test
    fun screensEntryPointResolves() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val entry = EntryPointAccessors.fromApplication(
            context.applicationContext,
            com.pai.android.ui.screens.AgentPermissionsEntryPoint::class.java
        )

        assertNotNull(entry.permissionStore)
        assertNotNull(entry.mcpConfigStore)
        assertNotNull(entry.fileManager)
        assertNotNull(entry.smartHomeRepository)
        assertNotNull(entry.taskScheduler)
    }
}
