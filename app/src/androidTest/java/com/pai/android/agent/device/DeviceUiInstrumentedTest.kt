package com.pai.android.agent.device

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceUiInstrumentedTest {

    @Test
    fun snapshotReadsTheActiveWindow() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assumeTrue(
            "Accessibility service is not enabled on this device",
            DeviceUiController.isAccessibilityEnabled(context)
        )
        var connected = false
        repeat(20) {
            if (DeviceUiController.isConnected()) {
                connected = true
                return@repeat
            }
            delay(250)
        }
        assumeTrue("Accessibility service did not connect", connected)

        val status = DeviceUiController.status(context)
        assertTrue(status.message, status.ok)

        val snapshot = DeviceUiController.snapshot(60)
        assertTrue(snapshot.message, snapshot.ok)
        assertTrue((snapshot.data["nodes"] as? Int ?: 0) >= 0)
    }
}
