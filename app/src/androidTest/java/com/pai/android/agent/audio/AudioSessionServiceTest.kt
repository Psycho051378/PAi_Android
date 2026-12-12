package com.pai.android.agent.audio

import android.app.ActivityManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AudioSessionServiceTest {

    @Test
    fun recordingSessionStartsForegroundService() {
        val context: Context = ApplicationProvider.getApplicationContext()
        AudioSessionService.startRecording(context, "test.m4a", System.currentTimeMillis())
        try {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            var foreground = false
            repeat(20) {
                val service = manager.getRunningServices(Int.MAX_VALUE)
                    .firstOrNull {
                        it.service.className == AudioSessionService::class.java.name
                    }
                if (service?.foreground == true) {
                    foreground = true
                    return@repeat
                }
                Thread.sleep(100)
            }
            assertTrue("AudioSessionService is not foreground", foreground)
        } finally {
            AudioSessionService.stop(context)
        }
    }
}
