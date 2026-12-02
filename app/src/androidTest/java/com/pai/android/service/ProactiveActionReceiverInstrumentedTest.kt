package com.pai.android.service

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.ProactiveFeedbackStore
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProactiveActionReceiverInstrumentedTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun muteUsefulAndSnoozeAreRecorded() {
        val store = ProactiveFeedbackStore(context)
        store.clearAll()
        val receiver = ProactiveActionReceiver()

        receiver.onReceive(
            context,
            Intent(ProactiveActionReceiver.ACTION_MUTE).putExtra(
                ProactiveActionReceiver.EXTRA_CATEGORY, "battery"
            )
        )
        assertTrue(store.isMuted("battery"))

        receiver.onReceive(
            context,
            Intent(ProactiveActionReceiver.ACTION_USEFUL).putExtra(
                ProactiveActionReceiver.EXTRA_CATEGORY, "calendar"
            )
        )
        assertTrue(store.categoryScore("calendar") > 0)

        receiver.onReceive(context, Intent(ProactiveActionReceiver.ACTION_SNOOZE))
        assertTrue(store.snoozeUntil() > System.currentTimeMillis())
        store.clearAll()
    }
}
