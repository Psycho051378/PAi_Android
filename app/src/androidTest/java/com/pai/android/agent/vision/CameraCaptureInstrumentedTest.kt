package com.pai.android.agent.vision

import android.Manifest
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CameraCaptureInstrumentedTest {

    @Test
    fun visibleCameraReturnsAPhoto() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assumeTrue(
            "No camera on this device",
            context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY)
        )
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .grantRuntimePermission(context.packageName, Manifest.permission.CAMERA)
        val deferred = CameraCaptureController.begin()
        val intent = Intent(context, CameraCaptureActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<CameraCaptureActivity>(intent).use { scenario ->
            var ready = false
            var attempts = 0
            while (!ready && attempts < 20) {
                scenario.onActivity { ready = it.isCameraReadyForTest() }
                attempts++
                if (!ready) delay(500)
            }
            assertTrue("camera did not initialize", ready)
            scenario.onActivity { it.triggerCaptureForTest() }

            val outcome = withTimeoutOrNull(20_000L) { deferred.await() }
            assertTrue("camera returned no outcome", outcome != null)
            if (outcome?.error != null) {
                throw AssertionError(outcome.error)
            }
            val path = outcome?.path
            assertTrue("camera returned no path", !path.isNullOrBlank())
            assertTrue(
                "photo file is missing or empty",
                File(path!!).let { it.isFile && it.length() > 0 }
            )
        }
    }
}
