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
import javax.inject.Inject
import javax.inject.Singleton

data class RagFolderResult(
    val indexed: Int,
    val skipped: Int,
    val chunks: Int,
    val errors: List<String> = emptyList()
)

/**
 * Читает поддерживаемые текстовые материалы и передаёт их в [RagRepository].
 *
 * PDF/DOCX пока не индексируются: для них нужен Python-экстрактор, а
 * текстовые заметки, Markdown, CSV, JSON и память работают офлайн.
 */
@Singleton
class RagIndexer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val fileManager: FileManager,
    private val memoryRepository: MemoryRepository,
    private val repository: RagRepository
) {
    companion object {
        const val MAX_FILE_BYTES = 2L * 1024 * 1024
        val TEXT_EXTENSIONS = setOf(
            "txt", "md", "markdown", "csv", "json", "xml", "log", "yml", "yaml", "html", "htm"
        )
    }

    fun isSupported(name: String, mimeType: String? = null): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext in TEXT_EXTENSIONS) return true
        return mimeType?.startsWith("text/") == true
    }

    suspend fun indexFile(relativePath: String): RagIndexResult {
        val file = fileManager.getFullFile(relativePath)
            ?: return RagIndexResult(null, 0, "Файл не найден в workspace: $relativePath")
        if (!file.isFile) return RagIndexResult(null, 0, "Это не файл: $relativePath")
        if (!isSupported(file.name)) {
            return RagIndexResult(
                null,
                0,
                "Формат не поддерживается: ${file.extension}. " +
                    "Доступны: ${TEXT_EXTENSIONS.sorted().joinToString(", ")}"
            )
        }
        if (file.length() > MAX_FILE_BYTES) {
            return RagIndexResult(null, 0, "Файл больше 2 МБ — уменьшите его или разбейте на части")
        }
        val text = readText(file) ?: return RagIndexResult(null, 0, "Не удалось прочитать файл")
        return repository.indexText(
            sourceKey = "file:${file.relativeTo(fileManager.workspaceRoot).path}",
            title = file.name,
            kind = RagDocumentKind.FILE,
            mimeType = mimeTypeFor(file.name),
            text = text
        )
    }

    suspend fun indexFolder(
        relativePath: String = FileManager.DOCUMENTS_DIR,
        recursive: Boolean = true,
        maxFiles: Int = 50
    ): RagFolderResult {
        val folder = normalizeFolder(relativePath)
        val files = fileManager.listFiles(folder, recursive)
            .filter { !it.isDirectory }
            .filter { isSupported(it.name) && it.size <= MAX_FILE_BYTES }
            .take(maxFiles.coerceIn(1, 200))
        if (files.isEmpty()) {
            return RagFolderResult(0, 0, 0, listOf("В папке нет поддерживаемых текстовых файлов"))
        }
        var indexed = 0
        var chunks = 0
        var skipped = 0
        val errors = mutableListOf<String>()
        files.forEach { info ->
            val file = fileManager.getFullFile(info.path)
            val text = if (file != null && file.isFile) readText(file) else null
            if (text == null) {
                skipped++
                return@forEach
            }
            val result = repository.indexText(
                sourceKey = "file:${info.path}",
                title = info.name,
                kind = RagDocumentKind.FILE,
                mimeType = mimeTypeFor(info.name),
                text = text
            )
            if (result.success) {
                indexed++
                chunks += result.chunks
            } else {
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
        val name = info.first
        val mime = info.second
        if (!isSupported(name, mime)) {
            return RagIndexResult(
                null,
                0,
                "Формат не поддерживается: ${name.substringAfterLast('.', "файл")}. " +
                    "Доступны текстовые файлы: ${TEXT_EXTENSIONS.sorted().joinToString(", ")}"
            )
        }
        val text = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                input.bufferedReader().use { it.readText() }
            }
        } catch (e: Exception) {
            null
        } ?: return RagIndexResult(null, 0, "Не удалось прочитать выбранный файл")
        if (text.length > MAX_FILE_BYTES) {
            return RagIndexResult(null, 0, "Файл слишком большой для индексации (лимит 2 МБ)")
        }
        return repository.indexText(
            sourceKey = "file:$name",
            title = name,
            kind = RagDocumentKind.FILE,
            mimeType = mime,
            text = text
        )
    }

    private fun readText(file: File): String? = try {
        file.readText(Charsets.UTF_8)
    } catch (e: Exception) {
        null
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

    private fun queryFileInfo(uri: Uri): Pair<String, String?> {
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
        return (name ?: "file_${System.currentTimeMillis()}.txt") to mime
    }

    private fun mimeTypeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "md", "markdown" -> "text/markdown"
        "csv" -> "text/csv"
        "json" -> "application/json"
        "xml" -> "application/xml"
        "html", "htm" -> "text/html"
        "yml", "yaml" -> "application/yaml"
        else -> "text/plain"
    }
}
