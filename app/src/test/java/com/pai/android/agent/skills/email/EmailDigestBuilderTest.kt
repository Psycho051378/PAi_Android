package com.pai.android.agent.skills.email

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailDigestBuilderTest {

    private fun envelope(
        uid: Long,
        subject: String,
        from: String = "Иван",
        address: String = "ivan@example.com",
        messageId: String = "mid-$uid",
        seen: Boolean = false,
        receivedAt: Long = 1_000_000L + uid
    ) = EmailEnvelopeEntity(
        accountId = "a1",
        folder = "INBOX",
        uid = uid,
        messageId = messageId,
        subject = subject,
        subjectLower = subject.lowercase(),
        fromName = from,
        fromAddress = address,
        fromLower = "$from $address".lowercase(),
        receivedAt = receivedAt,
        sentAt = receivedAt,
        seen = seen,
        flagged = false,
        hasAttachments = false,
        size = 10,
        searchText = (subject + " " + from + " " + address).lowercase(),
        updatedAt = receivedAt
    )

    @Test
    fun `builds a compact digest with counts`() {
        val groups = listOf(
            EmailDigestBuilder.DigestGroup(
                "Работа",
                "a1",
                listOf(envelope(1, "Отчёт"), envelope(2, "Совещание", seen = true))
            )
        )
        val text = EmailDigestBuilder.build(groups)
        assertTrue(text.contains("Работа"))
        assertTrue(text.contains("2 писем"))
        assertTrue(text.contains("непрочитанных: 1"))
        assertTrue(text.contains("Отчёт"))
        assertTrue(text.contains("📩"))
        assertTrue(text.contains("📧"))
    }

    @Test
    fun `deduplicates the same message from different accounts`() {
        val duplicate = envelope(1, "Одно письмо")
        val groups = listOf(
            EmailDigestBuilder.DigestGroup("Работа", "a1", listOf(duplicate)),
            EmailDigestBuilder.DigestGroup(
                "Личное",
                "a2",
                listOf(duplicate.copy(accountId = "a2"))
            )
        )
        val text = EmailDigestBuilder.build(groups)
        assertTrue(text.contains("1 писем"))
        assertEquals(1, text.split("Одно письмо").size - 1)
    }

    @Test
    fun `uses from address when name is blank`() {
        val text = EmailDigestBuilder.build(
            listOf(
                EmailDigestBuilder.DigestGroup(
                    "Работа",
                    "a1",
                    listOf(envelope(1, "Тема", from = "", address = "robot@example.com"))
                )
            )
        )
        assertTrue(text.contains("robot@example.com"))
    }

    @Test
    fun `empty digest is explicit`() {
        val text = EmailDigestBuilder.build(emptyList())
        assertTrue(text.contains("Новых писем нет"))
    }

    @Test
    fun `limits lines per group`() {
        val items = (1L..7L).map { envelope(it, "Письмо $it") }
        val text = EmailDigestBuilder.build(
            listOf(EmailDigestBuilder.DigestGroup("Работа", "a1", items)),
            maxPerGroup = 3
        )
        assertTrue(text.contains("… и ещё 4"))
    }
}
