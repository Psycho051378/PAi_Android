package com.pai.android.agent.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboundMessageGuardTest {

    @Test
    fun blocksUserFacingReportWithChatHistory() {
        val text = """
            Не могу подтвердить, что ответ отправлен: в данных нет отправленного сообщения.
            Что видно в переписке с Мариной:
            • «Доброе утро» — получено в 10:56
            • «Собираюсь собираться через часик» — получено в 15:28
            Скажи, отправить именно это или другой вариант.
        """.trimIndent()
        assertTrue(OutboundMessageGuard.looksLikeAssistantReport(text))
    }

    @Test
    fun allowsShortPersonalReply() {
        assertFalse(
            OutboundMessageGuard.looksLikeAssistantReport(
                "Хорошо, собирайся спокойно. Напиши, как выедешь — я на связи."
            )
        )
    }

    @Test
    fun allowsLongMessageWithoutMetaMarkers() {
        val text = "Привет! Я освобожусь примерно через час и напишу, как поеду. " +
            "Если что-то срочное — звони."
        assertFalse(OutboundMessageGuard.looksLikeAssistantReport(text))
    }
}
