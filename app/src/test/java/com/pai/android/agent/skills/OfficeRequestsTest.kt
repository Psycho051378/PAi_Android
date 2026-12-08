package com.pai.android.agent.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfficeRequestsTest {

    @Test
    fun `planner action aliases are normalized`() {
        assertEquals("excel_create", OfficeRequests.normalizeAction("excel_create"))
        assertEquals("excel_create", OfficeRequests.normalizeAction("create_excel"))
        assertEquals("word_read", OfficeRequests.normalizeAction("read_word"))
        assertNull(OfficeRequests.normalizeAction("make_magic"))
    }

    @Test
    fun `read intent wins over file extension`() {
        assertEquals("excel_read", OfficeRequests.inferAction("прочитай файл отчёт.xlsx"))
        assertEquals("word_read", OfficeRequests.inferAction("open report.docx"))
        assertEquals("excel_create", OfficeRequests.inferAction("создай excel таблицу"))
    }

    @Test
    fun `relative paths cannot escape workspace`() {
        assertEquals(
            "reports/report.xlsx",
            OfficeRequests.sanitizeRelativePath("../../reports/./report.xlsx")
        )
        assertEquals(
            "C:/Users/report.xlsx",
            OfficeRequests.sanitizeRelativePath("C:\\Users\\report.xlsx")
        )
    }

    @Test
    fun `row count follows the wording of the task`() {
        assertEquals(
            10,
            OfficeRequests.requestedRowCount(
                "создай excel таблицу с 10 выдуманными организациями и годами их создания"
            )
        )
        assertEquals(20, OfficeRequests.requestedRowCount("make 20 organizations"))
        assertEquals(7, OfficeRequests.requestedRowCount("7 rows of data"))
        assertNull(OfficeRequests.requestedRowCount("создай таблицу"))
    }

    @Test
    fun `extension matches action`() {
        assertEquals("xlsx", OfficeRequests.extensionFor("excel_create"))
        assertEquals("docx", OfficeRequests.extensionFor("word_read"))
        assertEquals("pptx", OfficeRequests.extensionFor("pptx_create"))
    }
}
