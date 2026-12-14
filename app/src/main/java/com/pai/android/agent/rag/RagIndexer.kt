package com.pai.android.agent.rag

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.pai.android.agent.FileManager
import com.pai.android.data.model.RagDocumentKind
import com.pai.android.data.repository.MemoryRepository
import com.pai.android.data.repository.RagIndexResult
import com.pai.android.data.repository.RagRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.Reader
import javax.inject.Inject
import javax.inject.Singleton

data class RagFolderResult(
    val indexed: Int,
    val skipped: Int,
    val chunks: Int,
    val errors: List<String> = emptyList()
)

/**
 * Читает поддерживаемые документы и передаёт их в [RagRepository].
 *
 * Текстовые форматы читаются напрямую; PDF/DOCX/XLSX извлекаются встроенным
 * Python (PyPDF2, python-docx, openpyxl). Файлы ограничены по размеру, чтобы
 * индексация не подвешивала приложение.
 */
@Singleton
class RagIndexer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val fileManager: FileManager,
    private val memoryRepository: MemoryRepository,
    private val repository: RagRepository,
    private val extractor: RagDocumentExtractor
) {
    companion object {
        const val MAX_FILE_BYTES = 2L * 1024 * 1024
        const val MAX_BINARY_FILE_BYTES = 15L * 1024 * 1024
        val TEXT_EXTENSIONS = setOf(
            "txt", "md", "markdown", "csv", "json", "xml", "log", "yml", "yaml", "html", "htm"
        )
        val BINARY_EXTENSIONS = setOf("pdf", "docx", "xlsx", "xlsm")
        val SUPPORTED_EXTENSIONS = TEXT_EXTENSIONS + BINARY_EXTENSIONS
    }

    fun isSupported(name: String, mimeType: String? = null): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext in SUPPORTED_EXTENSIONS) return true
        return mimeType?.startsWith("text/") == true
    }

    suspend fun indexFile(relativePath: String): RagIndexResult {
        val file = fileManager.getFullFile(relativePath)
            ?: return RagIndexResult(null, 0, "Файл не найден в workspace: $relativePath")
        if (!file.isFile) return RagIndexResult(null, 0, "Это не файл: $relativePath")
        val ext = file.extension.lowercase()
        if (!isSupported(file.name)) {
            return RagIndexResult(
                null,
                0,
                "Формат не поддерживается: ${file.extension}. " +
                    "Доступны: ${SUPPORTED_EXTENSIONS.sorted().joinToString(", ")}"
            )
        }
        return if (ext in BINARY_EXTENSIONS) {
            indexBinaryFile(file)
        } else {
            if (file.length() > MAX_FILE_BYTES) {
                return RagIndexResult(null, 0, "Текстовый файл больше 2 МБ — уменьшите его или разбейте на части")
            }
            val text = readText(file) ?: return RagIndexResult(null, 0, "Не удалось прочитать файл")
            repository.indexText(
                sourceKey = "file:${file.relativeTo(fileManager.workspaceRoot).path}",
                title = file.name,
                kind = RagDocumentKind.FILE,
                mimeType = mimeTypeFor(file.name),
                text = text
            )
        }
    }

    suspend fun indexFolder(
        relativePath: String = FileManager.DOCUMENTS_DIR,
        recursive: Boolean = true,
        maxFiles: Int = 50
    ): RagFolderResult {
        val folder = normalizeFolder(relativePath)
        val files = fileManager.listFiles(folder, recursive)
            .filter { !it.isDirectory }
            .filter { isSupported(it.name) && it.size <= sizeLimitFor(it.name) }
            .take(maxFiles.coerceIn(1, 200))
        if (files.isEmpty()) {
            return RagFolderResult(0, 0, 0, listOf("В папке нет поддерживаемых файлов"))
        }
        var indexed = 0
        var chunks = 0
        var skipped = 0
        val errors = mutableListOf<String>()
        files.forEach { info ->
            val result = indexFile(info.path)
            if (result.success) {
                indexed++
                chunks += result.chunks
            } else {
                skipped++
                errors += "${info.name}: ${result.error}"
            }
        }
        return RagFolderResult(indexed, skipped, chunks, errors.take(10))
    }

    suspend fun indexMemory(): RagIndexResult {
        val markdown = try {
            memoryRepository.exportMemoryToMarkdown()
        } catch (e: Exception) {
            return RagIndexResult(null, 0, "Не удалось прочитать память: ${e.message}")
        }
        if (markdown.isBlank()) {
            return RagIndexResult(null, 0, "Память пока пуста — нечего индексировать")
        }
        return repository.indexText(
            sourceKey = "memory:export",
            title = "Память и заметки",
            kind = RagDocumentKind.MEMORY_FACTS,
            mimeType = "text/markdown",
            text = markdown
        )
    }

    suspend fun indexUri(uri: Uri): RagIndexResult {
        val info = queryFileInfo(uri)
        val rawName = info.first
        val mime = info.second
        val ext = extensionFor(rawName, mime)
        val name = rawName?.takeIf { it.isNotBlank() }
            ?: "file_${System.currentTimeMillis()}.${ext.ifBlank { "txt" }}"
        if (!isSupported(name, mime) && ext !in BINARY_EXTENSIONS) {
            return RagIndexResult(
                null,
                0,
                "Формат не поддерживается: ${name.substringAfterLast('.', "файл")}. " +
                    "Доступны: ${SUPPORTED_EXTENSIONS.sorted().joinToString(", ")}"
            )
        }
        if (ext in BINARY_EXTENSIONS) {
            val temp = copyUriToTemp(uri, ext)
                ?: return RagIndexResult(
                    null,
                    0,
                    "Не удалось прочитать файл или он больше 15 МБ"
                )
            return try {
                indexBinaryFile(temp, displayName = name, sourceKey = "file:$name")
            } finally {
                temp.delete()
            }
        }
        val text = readUriText(uri)
            ?: return RagIndexResult(null, 0, "Не удалось прочитать выбранный файл или он больше 2 МБ")
        return repository.indexText(
            sourceKey = "file:$name",
            title = name,
            kind = RagDocumentKind.FILE,
            mimeType = mime ?: mimeTypeFor(name),
            text = text
        )
    }

    private suspend fun indexBinaryFile(
        file: File,
        displayName: String = file.name,
        sourceKey: String? = null
    ): RagIndexResult {
        if (file.length() > MAX_BINARY_FILE_BYTES) {
            return RagIndexResult(null, 0, "Файл больше 15 МБ — уменьшите его или разбейте на части")
        }
        val extraction = extractor.extract(file)
        if (!extraction.success) {
            return RagIndexResult(null, 0, extraction.error ?: "Не удалось извлечь текст")
        }
        val text = extraction.text.orEmpty()
        return repository.indexText(
            sourceKey = sourceKey
                ?: "file:${file.relativeTo(fileManager.workspaceRoot).path}",
            title = displayName,
            kind = RagDocumentKind.FILE,
            mimeType = mimeTypeFor(displayName),
            text = text
        )
    }

    private fun readText(file: File): String? = try {
        file.readText(Charsets.UTF_8)
    } catch (e: Exception) {
        null
    }

    private fun readUriText(uri: Uri): String? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                input.bufferedReader().use { reader ->
                    val max = MAX_FILE_BYTES.toInt()
                    val text = readLimited(reader, max + 1)
                    if (text.length > max) null else text
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun readLimited(reader: Reader, maxChars: Int): String {
        val out = StringBuilder()
        val buffer = CharArray(8192)
        while (out.length < maxChars) {
            val read = reader.read(buffer)
            if (read <= 0) break
            out.append(buffer, 0, minOf(read, maxChars - out.length))
        }
        return out.toString()
    }

    private fun copyUriToTemp(uri: Uri, ext: String): File? {
        val temp = File(context.cacheDir, "rag_upload_${System.currentTimeMillis()}.$ext")
        return try {
            val input = context.contentResolver.openInputStream(uri) ?: return null
            input.use { source ->
                FileOutputStream(temp).use { target ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val read = source.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_BINARY_FILE_BYTES) {
                            temp.delete()
                            return null
                        }
                        target.write(buffer, 0, read)
                    }
                }
            }
            temp
        } catch (e: Exception) {
            temp.delete()
            null
        }
    }

    private fun queryFileInfo(uri: Uri): Pair<String?, String?> {
        var name: String? = null
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) name = cursor.getString(index)
                }
            }
        }
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        return name to mime
    }

    private fun extensionFor(name: String?, mime: String?): String {
        val fromMime = extensionFromMime(mime)
        if (fromMime in BINARY_EXTENSIONS) return fromMime
        val fromName = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        if (fromName.isNotBlank()) return fromName
        return fromMime
    }

    private fun extensionFromMime(mime: String?): String = when {
        mime == "application/pdf" -> "pdf"
        mime?.contains("wordprocessingml") == true -> "docx"
        mime?.contains("spreadsheetml") == true -> "xlsx"
        else -> ""
    }

    private fun sizeLimitFor(name: String): Long {
        val ext = name.substringAfterLast('.', "").lowercase()
        return if (ext in BINARY_EXTENSIONS) MAX_BINARY_FILE_BYTES else MAX_FILE_BYTES
    }

    private fun normalizeFolder(raw: String): String {
        val clean = raw.trim().trim('/', '\\')
        return when (clean.lowercase()) {
            "", ".", "документы", "документ" -> FileManager.DOCUMENTS_DIR
            "проекты" -> "projects"
            "отчёты", "отчеты" -> FileManager.REPORTS_DIR
            "данные" -> FileManager.DATA_DIR
            else -> clean
        }
    }

    private fun mimeTypeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "md", "markdown" -> "text/markdown"
        "csv" -> "text/csv"
        "json" -> "application/json"
        "xml" -> "application/xml"
        "html", "htm" -> "text/html"
        "yml", "yaml" -> "application/yaml"
        "pdf" -> "application/pdf"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx", "xlsm" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        else -> "text/plain"
    }
}
