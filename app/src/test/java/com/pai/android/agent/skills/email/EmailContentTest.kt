package com.pai.android.agent.skills.email

import javax.mail.Part
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMultipart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailContentTest {

    @Test
    fun `html to text keeps structure and decodes entities`() {
        val text = EmailContent.htmlToText(
            "<html><head><style>p{color:red}</style></head><body>" +
                "<p>Hello&nbsp;<b>world</b></p><ul><li>One</li><li>Two</li></ul>" +
                "<p>5 &lt; 6 &amp;&amp; 7 &#62; 6</p></body></html>"
        )
        assertTrue(text, text.contains("Hello world"))
        assertTrue(text, text.contains("• One"))
        assertTrue(text, text.contains("• Two"))
        assertTrue(text, text.contains("5 < 6 && 7 > 6"))
        assertFalse(text, text.contains("color:red"))
    }

    @Test
    fun `sanitize removes executable markup but keeps content`() {
        val sanitized = EmailContent.sanitizeHtml(
            "<html><head><script>alert(1)</script></head><body>" +
                "<p onclick=\"steal()\">Click</p>" +
                "<a href=\"javascript:alert(1)\">link</a>" +
                "<iframe src=\"https://track\"></iframe></body></html>"
        )
        assertFalse(sanitized, sanitized.contains("alert(1)"))
        assertFalse(sanitized, sanitized.contains("onclick"))
        assertFalse(sanitized, sanitized.contains("<iframe"))
        assertTrue(sanitized, sanitized.contains("Click"))
        assertTrue(sanitized, sanitized.contains("link"))
    }

    @Test
    fun `inspect separates plain text html and attachments`() {
        val alternative = MimeMultipart("alternative").apply {
            addBodyPart(MimeBodyPart().apply { setText("plain body", "UTF-8") })
            addBodyPart(
                MimeBodyPart().apply {
                    setContent("<p>html <b>body</b></p>", "text/html; charset=UTF-8")
                    setHeader("Content-Type", "text/html; charset=UTF-8")
                }
            )
        }
        val mixed = MimeMultipart("mixed").apply {
            addBodyPart(
                MimeBodyPart().apply {
                    setContent(alternative)
                    setHeader("Content-Type", "multipart/alternative")
                }
            )
            addBodyPart(
                MimeBodyPart().apply {
                    setContent("notes", "text/plain; charset=UTF-8")
                    fileName = "notes.txt"
                    disposition = Part.ATTACHMENT
                }
            )
            addBodyPart(
                MimeBodyPart().apply {
                    setContent(byteArrayOf(1, 2, 3), "application/pdf")
                    setHeader("Content-Type", "application/pdf")
                    fileName = "report.pdf"
                }
            )
        }
        val root = MimeBodyPart().apply {
            setContent(mixed)
            setHeader("Content-Type", "multipart/mixed")
        }

        val inspection = EmailContent.inspect(root)
        assertEquals("plain body", inspection.plain)
        assertTrue(inspection.html.contains("html <b>body</b>"))
        assertEquals(2, inspection.attachments.size)
        assertEquals("notes.txt", inspection.attachments[0].attachment.fileName)
        assertEquals("report.pdf", inspection.attachments[1].attachment.fileName)
        assertEquals("application/pdf", inspection.attachments[1].attachment.mimeType)
    }

    @Test
    fun `inspect falls back to html when plain text is missing`() {
        val root = MimeBodyPart().apply {
            setContent("<p>Only <b>HTML</b></p>", "text/html; charset=UTF-8")
            setHeader("Content-Type", "text/html; charset=UTF-8")
        }
        val inspection = EmailContent.inspect(root)
        assertEquals("", inspection.plain)
        assertEquals("Only HTML", EmailContent.htmlToText(inspection.html))
    }

    @Test
    fun `file names cannot escape the target directory`() {
        assertEquals("passwd", EmailContent.safeFileName("../../passwd"))
        assertEquals("a_b_c.pdf", EmailContent.safeFileName("a:b*c.pdf"))
        assertEquals("attachment.bin", EmailContent.safeFileName(".."))
    }

    @Test
    fun `unknown entities stay literal and numeric ones decode`() {
        assertEquals(
            "A & B &unknown; ©",
            EmailContent.decodeEntities("A &amp; B &unknown; &#169;")
        )
    }
}
