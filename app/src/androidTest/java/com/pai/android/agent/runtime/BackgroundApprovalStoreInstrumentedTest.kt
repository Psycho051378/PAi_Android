package com.pai.android.agent.runtime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackgroundApprovalStoreInstrumentedTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun enqueueAndRemovePendingApproval() {
        context.getSharedPreferences("background_approvals", Context.MODE_PRIVATE)
            .edit().clear().commit()
        val store = BackgroundApprovalStore(context)
        val request = ApprovalRequest(
            id = "step-1",
            taskId = "agent-1",
            stepId = "step-1",
            title = "Отправить письмо",
            description = "send email",
            risk = RiskLevel.HIGH,
            effect = StepEffect.EXTERNAL
        )

        val pending = store.enqueue(
            agentTaskId = "agent-1",
            scheduledTaskId = "task-1",
            taskName = "Почта",
            approval = request,
            now = 1_000L
        )
        assertNotNull(store.get("step-1"))
        assertEquals("task-1", pending.scheduledTaskId)
        assertEquals(1_000L + 30 * 60_000L, pending.expiresAt)

        assertEquals("step-1", store.remove("step-1")?.requestId)
        assertNull(store.get("step-1"))
    }

    @Test
    fun claimIsSingleFlightAndReleaseAllowsRetry() {
        context.getSharedPreferences("background_approvals", Context.MODE_PRIVATE)
            .edit().clear().commit()
        val store = BackgroundApprovalStore(context)
        val request = ApprovalRequest(
            id = "step-2",
            taskId = "agent-2",
            stepId = "step-2",
            title = "Отправить письмо",
            description = "send email",
            risk = RiskLevel.HIGH,
            effect = StepEffect.EXTERNAL
        )
        store.enqueue(
            agentTaskId = "agent-2",
            scheduledTaskId = "task-2",
            taskName = "Почта",
            approval = request,
            now = 1_000L
        )

        assertNotNull(store.claim("step-2"))
        assertNull(store.claim("step-2"))

        store.release("step-2")
        assertNotNull(store.claim("step-2"))
        store.complete("step-2")
        assertNull(store.get("step-2"))
    }
}
