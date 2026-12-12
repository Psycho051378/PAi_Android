package com.pai.android.data.model

import com.pai.android.data.model.NotificationEvent.CallKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationEventCallTest {

    @Test
    fun `missed call category wins over call type`() {
        assertEquals(
            CallKind.MISSED,
            NotificationEvent.detectCallKind("missed_call", callType = 1, hasFullScreenIntent = false)
        )
    }

    @Test
    fun `call style incoming is recognized`() {
        assertEquals(
            CallKind.INCOMING,
            NotificationEvent.detectCallKind("call", callType = 1, hasFullScreenIntent = false)
        )
    }

    @Test
    fun `ongoing call is not treated as outgoing`() {
        assertEquals(
            CallKind.ONGOING,
            NotificationEvent.detectCallKind("call", callType = 2, hasFullScreenIntent = false)
        )
    }

    @Test
    fun `pre call style full screen notification is incoming`() {
        assertEquals(
            CallKind.INCOMING,
            NotificationEvent.detectCallKind("call", callType = null, hasFullScreenIntent = true)
        )
    }

    @Test
    fun `call without direction evidence stays unknown`() {
        assertEquals(
            CallKind.UNKNOWN,
            NotificationEvent.detectCallKind("call", callType = null, hasFullScreenIntent = false)
        )
    }

    @Test
    fun `call style type is trusted even without call category`() {
        assertEquals(
            CallKind.INCOMING,
            NotificationEvent.detectCallKind(
                category = null,
                callType = 1,
                hasFullScreenIntent = false
            )
        )
    }

    @Test
    fun `non call notification has no call kind`() {
        assertNull(
            NotificationEvent.detectCallKind(
                "message",
                callType = null,
                hasFullScreenIntent = true
            )
        )
    }

    @Test
    fun `missed call is important enough for the agent`() {
        val event = NotificationEvent(
            id = 1,
            packageName = "com.google.android.dialer",
            title = "Иван",
            text = "Пропущенный вызов",
            category = "missed_call",
            callKind = CallKind.MISSED
        )
        assertEquals(NotificationEvent.Importance.CRITICAL, event.guessImportance())
    }

    @Test
    fun `context marks unknown call direction`() {
        val event = NotificationEvent(
            id = 1,
            packageName = "com.google.android.dialer",
            title = "Иван",
            text = null,
            category = "call",
            callKind = CallKind.ONGOING
        )
        assertTrue(event.toContextString().contains("[call: ongoing, direction unknown]"))
    }
}
