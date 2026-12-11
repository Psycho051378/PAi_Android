package com.pai.android.agent.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserDownloadsTest {

    @Test
    fun `uses RFC 5987 filename`() {
        assertEquals(
            "отчёт.pdf",
            BrowserDownloads.fileNameFrom(
                "https://example.com/download",
                "attachment; filename*=UTF-8''%D0%BE%D1%82%D1%87%D1%91%D1%82.pdf"
            )
        )
    }

    @Test
    fun `uses quoted filename`() {
        assertEquals(
            "report.pdf",
            BrowserDownloads.fileNameFrom(
                "https://example.com/download",
                "attachment; filename=\"report.pdf\""
            )
        )
    }

    @Test
    fun `falls back to the URL path`() {
        assertEquals(
            "doc.pdf",
            BrowserDownloads.fileNameFrom("https://example.com/files/doc.pdf?token=1")
        )
    }

    @Test
    fun `cannot escape the download directory`() {
        val name = BrowserDownloads.fileNameFrom(
            "https://example.com/download",
            "attachment; filename=\"../../passwd\""
        )
        assertEquals("passwd", name)
        assertFalse(name.contains(".."))
        assertFalse(name.contains("/"))
    }

    @Test
    fun `blank input gets a generated name`() {
        val name = BrowserDownloads.fileNameFrom("https://example.com/")
        assertTrue(name, name.startsWith("download-"))
        assertTrue(name, name.endsWith(".bin"))
    }
}
