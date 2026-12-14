package com.pai.android.agent.skills.office

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentSpecCodecTest {

    @Test
    fun `parses typed excel spec with row count`() {
        val spec = DocumentSpecCodec.parse(
            mapOf(
                "operation" to "create",
                "format" to "xlsx",
                "path" to "organizations.xlsx",
                "content" to mapOf(
                    "sheets" to listOf(
                        mapOf(
                            "name" to "Организации",
                            "columns" to listOf("№", "Название", "Год"),
                            "row_count" to 2,
                            "rows" to listOf(
                                listOf(1, "Вектор", 1998),
                                listOf(2, "Север", 2004)
                            )
                        )
                    )
                )
            )
        )

        assertNotNull(spec)
        assertEquals("create", spec!!.operation)
        assertEquals("xlsx", spec.format)
        assertEquals("organizations.xlsx", spec.path)
        assertEquals(1, spec.content.sheets.size)
        assertEquals(3, spec.content.sheets[0].columns.size)
        assertEquals(2, spec.content.sheets[0].rows.size)
        assertEquals(2, spec.content.sheets[0].rowCount)
        assertTrue(DocumentSpecCodec.hasExplicitContent(spec))
        assertNull(DocumentSpecCodec.validate(spec))
    }

    @Test
    fun `parses map rows using column keys and camel case aliases`() {
        val spec = DocumentSpecCodec.parse(
            """
            {
              "operation": "create",
              "format": "excel",
              "content": {
                "sheets": [{
                  "name": "People",
                  "columns": [
                    {"header": "Name", "key": "name"},
                    {"header": "Age", "key": "age", "type": "integer"}
                  ],
                  "rowCount": 1,
                  "rows": [{"name": "Alice", "age": 30}]
                }]
              }
            }
            """.trimIndent()
        )!!

        assertEquals("xlsx", spec.format)
        assertEquals(listOf<Any?>("Alice", 30), spec.content.sheets[0].rows[0])
        assertEquals("integer", spec.content.sheets[0].columns[1].type)
    }

    @Test
    fun `parses word sections and tables`() {
        val spec = DocumentSpecCodec.parse(
            mapOf(
                "format" to "docx",
                "content" to mapOf(
                    "sections" to listOf(
                        mapOf(
                            "heading" to "Введение",
                            "level" to 1,
                            "paragraphs" to listOf("Текст"),
                            "bullets" to listOf("Пункт"),
                            "table" to mapOf(
                                "columns" to listOf("A", "B"),
                                "rows" to listOf(listOf("1", "2"))
                            )
                        )
                    )
                )
            )
        )!!

        assertEquals("docx", spec.format)
        assertEquals("Введение", spec.content.sections[0].heading)
        assertEquals(1, spec.content.sections[0].paragraphs.size)
        assertEquals(2, spec.content.sections[0].table?.columns?.size)
    }

    @Test
    fun `parses slides and read selector`() {
        val spec = DocumentSpecCodec.parse(
            mapOf(
                "operation" to "read",
                "format" to "pptx",
                "path" to "deck.pptx",
                "content" to mapOf(
                    "read" to mapOf("slide" to 2, "max_rows" to 50),
                    "slides" to listOf(
                        mapOf("layout" to "title", "title" to "Итоги", "bullets" to listOf("A"))
                    )
                )
            )
        )!!

        assertEquals("read", spec.operation)
        assertEquals(2, spec.content.read.slide)
        assertEquals(50, spec.content.read.maxRows)
        assertEquals("Итоги", spec.content.slides[0].title)
    }

    @Test
    fun `rejects row count mismatch`() {
        val spec = DocumentSpecCodec.parse(
            mapOf(
                "format" to "xlsx",
                "content" to mapOf(
                    "sheets" to listOf(
                        mapOf(
                            "columns" to listOf("A"),
                            "row_count" to 10,
                            "rows" to listOf(listOf("one"))
                        )
                    )
                )
            )
        )!!
        assertEquals(
            "Лист 1: ожидалось 10 строк, получено 1",
            DocumentSpecCodec.validate(spec)
        )
    }

    @Test
    fun `serializes snake case keys for python`() {
        val spec = DocumentSpec(
            format = "xlsx",
            content = DocumentContent(
                sheets = listOf(
                    SheetSpec(
                        name = "Sheet1",
                        columns = listOf(ColumnSpec("A")),
                        rows = listOf(listOf("x")),
                        rowCount = 1,
                        startCell = "A1"
                    )
                )
            )
        )
        val json = DocumentSpecCodec.toJson(spec)
        assertTrue(json.contains("\"row_count\":1"))
        assertTrue(json.contains("\"start_cell\":\"A1\""))
    }

    @Test
    fun `infers format from content when omitted`() {
        val spec = DocumentSpecCodec.parse(
            mapOf("content" to mapOf("slides" to listOf(mapOf("title" to "Slide"))))
        )!!
        assertEquals("pptx", spec.format)
    }
}
