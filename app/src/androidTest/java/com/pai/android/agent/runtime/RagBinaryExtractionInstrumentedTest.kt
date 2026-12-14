package com.pai.android.agent.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.core.content.FileProvider
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.pai.android.PaiApplication
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Проверяет извлечение PDF/DOCX/XLSX через встроенный Python и полную
 * индексацию файла в RAG.
 */
@RunWith(AndroidJUnit4::class)
class RagBinaryExtractionInstrumentedTest {

    private val app = ApplicationProvider.getApplicationContext<PaiApplication>()

    @Test
    fun indexesPdfDocxAndXlsx() = runBlocking {
        val entry = EntryPointAccessors.fromApplication(app, DebugAgentEntryPoint::class.java)
        val indexer = entry.ragIndexer()
        val fileManager = entry.fileManager()
        val repository = entry.ragRepository()
        val documentsDir = fileManager.getDocumentsDir().apply { mkdirs() }
        val marker = "BIN${System.currentTimeMillis()}"
        val files = mutableListOf<File>()

        try {
            val docx = File(documentsDir, "rag_docx_$marker.docx")
            createDocx(docx, "PAIRAG_DOCX_$marker")
            files += docx

            val xlsx = File(documentsDir, "rag_xlsx_$marker.xlsx")
            createXlsx(xlsx, "PAIRAG_XLSX_$marker")
            files += xlsx

            val pdf = File(documentsDir, "rag_pdf_$marker.pdf")
            createPdf(pdf, "PAIRAG_PDF_$marker")
            files += pdf

            for (file in files) {
                val relative = "documents/${file.name}"
                val result = indexer.indexFile(relative)
                assertTrue("${file.name}: ${result.error}", result.success)
                assertTrue(result.chunks > 0)

                val expectedMarker = "PAIRAG_${file.extension.uppercase()}_$marker"
                val hits = repository.search(expectedMarker, limit = 3)
                assertTrue(
                    "${file.name}: поиск не нашёл маркер",
                    hits.any { it.text.contains(expectedMarker) }
                )
                when (file.extension.lowercase()) {
                    "pdf" -> assertTrue(
                        "PDF должен сохранять номер страницы",
                        hits.any { it.location?.startsWith("стр.") == true }
                    )
                    "xlsx" -> assertTrue(
                        "XLSX должен сохранять название листа",
                        hits.any { it.location?.contains("лист") == true }
                    )
                }
            }
        } finally {
            for (file in files) {
                val doc = repository.documentBySource("file:documents/${file.name}")
                if (doc != null) repository.deleteDocument(doc.id)
                file.delete()
            }
        }
    }

    @Test
    fun indexesDocxFromContentUri() = runBlocking {
        val entry = EntryPointAccessors.fromApplication(app, DebugAgentEntryPoint::class.java)
        val indexer = entry.ragIndexer()
        val repository = entry.ragRepository()
        val marker = "URI${System.currentTimeMillis()}"
        val file = File(app.cacheDir, "rag_uri_$marker.docx")
        val sourceKey = "file:${file.name}"

        try {
            createDocx(file, "PAIRAG_URI_$marker")
            val uri = FileProvider.getUriForFile(
                app,
                app.packageName + ".fileprovider",
                file
            )

            val result = indexer.indexUri(uri)
            assertTrue(result.error ?: "", result.success)

            val hits = repository.search("PAIRAG_URI_$marker", limit = 3)
            assertTrue(hits.any { it.text.contains("PAIRAG_URI_$marker") })
        } finally {
            repository.documentBySource(sourceKey)?.let { repository.deleteDocument(it.id) }
            file.delete()
        }
    }

    private fun createDocx(file: File, marker: String) {
        runPython(
            """
            from docx import Document
            doc = Document()
            doc.add_paragraph('$marker — тестовый документ для RAG.')
            doc.save(r'${file.absolutePath}')
            """.trimIndent()
        )
    }

    private fun createXlsx(file: File, marker: String) {
        runPython(
            """
            from openpyxl import Workbook
            wb = Workbook()
            ws = wb.active
            ws.title = 'Данные'
            ws['A1'] = '$marker'
            ws['B1'] = 'тестовая строка'
            wb.save(r'${file.absolutePath}')
            """.trimIndent()
        )
    }

    private fun runPython(code: String) {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(app))
        }
        val py = Python.getInstance()
        val builtins = py.getModule("builtins")
        val globals = py.getModule("__main__").get("__dict__")
        builtins.callAttr("exec", code, globals)
    }

    /** Минимальный валидный PDF с одной строкой текста. */
    private fun createPdf(file: File, text: String) {
        val escaped = text.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
        val stream = "BT /F1 18 Tf 72 720 Td ($escaped) Tj ET"
        val objects = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] " +
                "/Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>",
            "<< /Length ${stream.length} >>\nstream\n$stream\nendstream",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"
        )
        val out = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        objects.forEachIndexed { index, obj ->
            offsets += out.length
            out.append("${index + 1} 0 obj\n$obj\nendobj\n")
        }
        val xrefStart = out.length
        out.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { offset ->
            out.append(String.format(Locale.ROOT, "%010d 00000 n \n", offset))
        }
        out.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\n")
        out.append("startxref\n$xrefStart\n%%EOF\n")
        file.writeText(out.toString(), Charsets.ISO_8859_1)
    }
}
