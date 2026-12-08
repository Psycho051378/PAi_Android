package com.pai.android.agent.skills

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.SkillResult
import com.pai.android.agent.runtime.DebugAgentEntryPoint
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfficeSkillInstrumentedTest {

    private val created = mutableListOf<File>()

    private val skill: OfficeSkill by lazy {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val entry = EntryPointAccessors.fromApplication(
            context.applicationContext,
            DebugAgentEntryPoint::class.java
        )
        entry.officeSkill()
    }

    @After
    fun cleanup() {
        created.forEach { runCatching { it.delete() } }
    }

    @Test
    fun excelCreateWithExplicitRowsCreatesAndReadsBack() {
        val rows = (1..10).map { index ->
            listOf(index, "Организация $index", 1990 + index)
        }
        val result = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "create",
                        "format" to "xlsx",
                        "path" to "office_engine_test.xlsx",
                        "content" to mapOf(
                            "sheets" to listOf(
                                mapOf(
                                    "name" to "Организации",
                                    "columns" to listOf("№", "Название", "Год создания"),
                                    "row_count" to 10,
                                    "rows" to rows
                                )
                            )
                        )
                    )
                )
            )
        }
        assertTrue("expected success, got $result", result is SkillResult.Success)
        val success = result as SkillResult.Success
        val path = success.data?.get("path") as String
        created += File(path)

        assertTrue(File(path).isFile)
        assertEquals(true, success.data?.get("verified"))
        assertEquals(11, (success.data?.get("total_rows") as Number).toInt())

        val read = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "read",
                        "format" to "xlsx",
                        "path" to path,
                        "content" to mapOf(
                            "read" to mapOf("sheet" to "Организации", "max_rows" to 20)
                        )
                    )
                )
            )
        }
        assertTrue("expected success, got $read", read is SkillResult.Success)
        val output = (read as SkillResult.Success).data?.get("output") as String
        assertTrue(output.contains("Организация 10"))
    }

    @Test
    fun wordCreateWithExplicitSectionsCreatesAndReadsBack() {
        val result = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "create",
                        "format" to "docx",
                        "path" to "office_engine_test.docx",
                        "title" to "Отчёт",
                        "content" to mapOf(
                            "sections" to listOf(
                                mapOf(
                                    "heading" to "Введение",
                                    "level" to 1,
                                    "paragraphs" to listOf("Первый абзац", "Второй абзац"),
                                    "bullets" to listOf("Пункт 1", "Пункт 2"),
                                    "table" to mapOf(
                                        "columns" to listOf("Параметр", "Значение"),
                                        "rows" to listOf(listOf("Курс", "83,04"))
                                    )
                                )
                            )
                        )
                    )
                )
            )
        }
        assertTrue("expected success, got $result", result is SkillResult.Success)
        val success = result as SkillResult.Success
        val path = success.data?.get("path") as String
        created += File(path)

        assertTrue(File(path).isFile)
        assertEquals(true, success.data?.get("verified"))
        assertTrue((success.data?.get("paragraphs") as Number).toInt() >= 2)

        val read = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "read",
                        "format" to "docx",
                        "path" to path
                    )
                )
            )
        }
        assertTrue("expected success, got $read", read is SkillResult.Success)
        assertTrue((read as SkillResult.Success).data?.get("output").toString().contains("Первый абзац"))
    }

    @Test
    fun excelAppendAddsRows() {
        val create = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "create",
                        "format" to "xlsx",
                        "path" to "office_append_test.xlsx",
                        "content" to mapOf(
                            "sheets" to listOf(
                                mapOf(
                                    "name" to "Data",
                                    "columns" to listOf("Name", "Value"),
                                    "rows" to listOf(listOf("A", 1), listOf("B", 2))
                                )
                            )
                        )
                    )
                )
            )
        }
        assertTrue("create failed: $create", create is SkillResult.Success)
        val path = (create as SkillResult.Success).data?.get("path") as String
        created += File(path)

        val append = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "append",
                        "format" to "xlsx",
                        "path" to path,
                        "content" to mapOf(
                            "sheet" to "Data",
                            "sheets" to listOf(
                                mapOf(
                                    "name" to "Data",
                                    "columns" to listOf("Name", "Value"),
                                    "row_count" to 1,
                                    "rows" to listOf(listOf("C", 3))
                                )
                            )
                        )
                    )
                )
            )
        }
        assertTrue("append failed: $append", append is SkillResult.Success)

        val read = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "read",
                        "format" to "xlsx",
                        "path" to path,
                        "content" to mapOf("read" to mapOf("sheet" to "Data"))
                    )
                )
            )
        }
        assertTrue("read failed: $read", read is SkillResult.Success)
        assertTrue((read as SkillResult.Success).data?.get("output").toString().contains("C"))
    }

    @Test
    fun excelEditWithReplaceRewritesSheet() {
        val create = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "create",
                        "format" to "xlsx",
                        "path" to "office_edit_test.xlsx",
                        "content" to mapOf(
                            "sheets" to listOf(
                                mapOf(
                                    "name" to "Data",
                                    "columns" to listOf("Name"),
                                    "rows" to listOf(listOf("Old"))
                                )
                            )
                        )
                    )
                )
            )
        }
        assertTrue("create failed: $create", create is SkillResult.Success)
        val path = (create as SkillResult.Success).data?.get("path") as String
        created += File(path)

        val edit = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "edit",
                        "format" to "xlsx",
                        "path" to path,
                        "replace" to true,
                        "content" to mapOf(
                            "sheets" to listOf(
                                mapOf(
                                    "name" to "Data",
                                    "columns" to listOf("Name"),
                                    "rows" to listOf(listOf("New"))
                                )
                            )
                        )
                    )
                )
            )
        }
        assertTrue("edit failed: $edit", edit is SkillResult.Success)

        val read = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "read",
                        "format" to "xlsx",
                        "path" to path,
                        "content" to mapOf("read" to mapOf("sheet" to "Data"))
                    )
                )
            )
        }
        val output = (read as SkillResult.Success).data?.get("output").toString()
        assertTrue(output.contains("New"))
        assertTrue(!output.contains("Old"))
    }

    @Test
    fun pptxEditReplacesDeck() {
        val create = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "create",
                        "format" to "pptx",
                        "path" to "office_edit_test.pptx",
                        "content" to mapOf(
                            "slides" to listOf(
                                mapOf("title" to "Старый 1"),
                                mapOf("title" to "Старый 2")
                            )
                        )
                    )
                )
            )
        }
        assertTrue("create failed: $create", create is SkillResult.Success)
        val path = (create as SkillResult.Success).data?.get("path") as String
        created += File(path)

        val edit = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "edit",
                        "format" to "pptx",
                        "path" to path,
                        "content" to mapOf(
                            "slides" to listOf(mapOf("title" to "Новый"))
                        )
                    )
                )
            )
        }
        assertTrue("edit failed: $edit", edit is SkillResult.Success)
        assertEquals(1, ((edit as SkillResult.Success).data?.get("slides") as Number).toInt())

        val read = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "read",
                        "format" to "pptx",
                        "path" to path
                    )
                )
            )
        }
        val output = (read as SkillResult.Success).data?.get("output").toString()
        assertTrue(output.contains("Новый"))
        assertTrue(!output.contains("Старый"))
    }

    @Test
    fun wordAppendAddsSections() {
        val create = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "create",
                        "format" to "docx",
                        "path" to "office_append_test.docx",
                        "content" to mapOf(
                            "sections" to listOf(
                                mapOf("heading" to "Первый", "paragraphs" to listOf("Текст 1"))
                            )
                        )
                    )
                )
            )
        }
        assertTrue("create failed: $create", create is SkillResult.Success)
        val path = (create as SkillResult.Success).data?.get("path") as String
        created += File(path)

        val append = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "append",
                        "format" to "docx",
                        "path" to path,
                        "content" to mapOf(
                            "sections" to listOf(
                                mapOf("heading" to "Второй", "paragraphs" to listOf("Текст 2"))
                            )
                        )
                    )
                )
            )
        }
        assertTrue("append failed: $append", append is SkillResult.Success)

        val read = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "read",
                        "format" to "docx",
                        "path" to path
                    )
                )
            )
        }
        assertTrue("read failed: $read", read is SkillResult.Success)
        val output = (read as SkillResult.Success).data?.get("output").toString()
        assertTrue(output.contains("Первый"))
        assertTrue(output.contains("Второй"))
    }

    @Test
    fun pptxAppendAddsSlides() {
        val create = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "create",
                        "format" to "pptx",
                        "path" to "office_append_test.pptx",
                        "content" to mapOf(
                            "slides" to listOf(mapOf("title" to "Первый слайд"))
                        )
                    )
                )
            )
        }
        assertTrue("create failed: $create", create is SkillResult.Success)
        val path = (create as SkillResult.Success).data?.get("path") as String
        created += File(path)

        val append = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "append",
                        "format" to "pptx",
                        "path" to path,
                        "content" to mapOf(
                            "slides" to listOf(mapOf("title" to "Второй слайд"))
                        )
                    )
                )
            )
        }
        assertTrue("append failed: $append", append is SkillResult.Success)
        assertEquals(2, ((append as SkillResult.Success).data?.get("slides") as Number).toInt())

        val read = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "read",
                        "format" to "pptx",
                        "path" to path
                    )
                )
            )
        }
        assertTrue("read failed: $read", read is SkillResult.Success)
        val output = (read as SkillResult.Success).data?.get("output").toString()
        assertTrue(output.contains("Первый слайд"))
        assertTrue(output.contains("Второй слайд"))
    }

    @Test
    fun pptxCreateWithExplicitSlidesCreatesAndReadsBack() {
        val result = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "create",
                        "format" to "pptx",
                        "path" to "office_engine_test.pptx",
                        "content" to mapOf(
                            "slides" to listOf(
                                mapOf(
                                    "layout" to "title",
                                    "title" to "Итоги года",
                                    "subtitle" to "2026",
                                    "bullets" to listOf("Рост", "Планы")
                                ),
                                mapOf(
                                    "layout" to "bullets",
                                    "title" to "Результаты",
                                    "bullets" to listOf("Пункт A", "Пункт B")
                                )
                            )
                        )
                    )
                )
            )
        }
        assertTrue("expected success, got $result", result is SkillResult.Success)
        val success = result as SkillResult.Success
        val path = success.data?.get("path") as String
        created += File(path)

        assertTrue(File(path).isFile)
        assertEquals(true, success.data?.get("verified"))
        assertEquals(2, (success.data?.get("slides") as Number).toInt())

        val read = runBlocking {
            skill.execute(
                mapOf(
                    "document" to mapOf(
                        "operation" to "read",
                        "format" to "pptx",
                        "path" to path
                    )
                )
            )
        }
        assertTrue("expected success, got $read", read is SkillResult.Success)
        assertTrue((read as SkillResult.Success).data?.get("output").toString().contains("Итоги года"))
    }
}
