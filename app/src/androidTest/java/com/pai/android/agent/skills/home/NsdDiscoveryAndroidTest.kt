package com.pai.android.agent.skills.home

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Системный NsdManager не должен ронять приложение и должен корректно
 * завершать discovery по таймауту даже при пустом результате.
 */
@RunWith(AndroidJUnit4::class)
class NsdDiscoveryAndroidTest {

    @Test
    fun discoveryCompletesWithoutCrash() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val discovery = NsdDiscovery(context)
        val result = discovery.discover(timeoutMs = 300)
        assertNotNull(result)
    }
}
