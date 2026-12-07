package com.pai.android.data.repository

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionAuditRedactionTest {

    @Test
    fun secretsAreNeverWrittenToTheLog() {
        val preview = ActionAuditRepository.paramsPreview(
            mapOf(
                "token" to "abc123",
                "api_key" to "super-secret",
                "password" to "qwerty",
                "recipient" to "user@example.com"
            )
        )

        assertFalse(preview.contains("abc123"))
        assertFalse(preview.contains("super-secret"))
        assertFalse(preview.contains("qwerty"))
        assertTrue(preview.contains("token=***"))
        assertTrue(preview.contains("recipient=user@example.com"))
    }

    @Test
    fun messageContentIsHiddenButLengthIsKept() {
        val body = "Встречаемся завтра в 10:00 у входа"
        val preview = ActionAuditRepository.paramsPreview(
            mapOf("body" to body, "subject" to "Планёрка")
        )

        assertFalse(preview.contains(body))
        assertTrue(preview.contains("body=(скрыто"))
        assertTrue(preview.contains("${body.length} симв."))
        assertTrue(preview.contains("subject=Планёрка"))
    }

    @Test
    fun longValuesAreTruncated() {
        val longValue = "a".repeat(200)

        val preview = ActionAuditRepository.paramsPreview(mapOf("path" to longValue))

        assertTrue(preview.length < 120)
        assertTrue(preview.endsWith("..."))
    }

    @Test
    fun previewStaysBounded() {
        val params = (1..30).associate { "key$it" to "value$it" }

        val preview = ActionAuditRepository.paramsPreview(params)

        assertTrue(preview.length <= 700)
        assertFalse(preview.contains("key30="))
    }
}
