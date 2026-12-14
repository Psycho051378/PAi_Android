package com.pai.android.agent

import android.content.Context
import android.os.Environment
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Singleton

data class PaiTrashEntry(
    val id: String,
    val originalPath: String,
    val storedPath: String,
    val kind: String = "delete",
    val createdAt: Long = System.currentTimeMillis(),
    val size: Long = 0L
)

/**
 * File system manager for the agent.
 * Manages workspace directory and file operations.
 */
@Singleton
class FileManager constructor(
    @ApplicationContext private val context: Context
) {
    
    companion object {
        const val WORKSPACE_DIR = "workspace"
        const val DOCUMENTS_DIR = "documents"
        const val REPORTS_DIR = "reports"
        const val DATA_DIR = "data"
        const val TEMP_DIR = "temp"
        private const val MAX_BACKUP_BYTES = 20L * 1024 * 1024
        private const val MAX_TRASH_ENTRIES = 100
    }

    private val gson = Gson()
    private val trashLock = Any()

    val workspaceRoot: File
        get() = File(context.getExternalFilesDir(null), WORKSPACE_DIR)
    
    fun initWorkspace() {
        ensureDirectory(workspaceRoot)
        ensureDirectory(getDocumentsDir())
        ensureDirectory(getReportsDir())
        ensureDirectory(getDataDir())
        ensureDirectory(getTempDir())
        
        val readmeFile = File(workspaceRoot, "README.md")
        if (!readmeFile.exists()) {
            writeFile(
                relativePath = "README.md",
                content = "# Workspace\n\nThis is the workspace directory for the AI assistant.\n\n## Structure\n- `documents/` - created documents\n- `reports/` - analysis reports\n- `data/` - structured data\n- `temp/` - temporary files\n- `projects/` - project folders\n"
            )
        }
    }
    
    private fun ensureDirectory(dir: File?) {
        if (dir != null && !dir.exists()) {
            dir.mkdirs()
        }
    }
    
    fun getDocumentsDir(): File = File(workspaceRoot, DOCUMENTS_DIR)
    fun getReportsDir(): File = File(workspaceRoot, REPORTS_DIR)
    fun getDataDir(): File = File(workspaceRoot, DATA_DIR)
    fun getTempDir(): File = File(workspaceRoot, TEMP_DIR)
    
    fun createDirectory(relativePath: String): File? {
        return try {
            val dir = resolveSafe(relativePath) ?: return null
            ensureDirectory(dir)
            dir
        } catch (e: Exception) {
            null
        }
    }
    
    fun writeFile(relativePath: String, content: String, append: Boolean = false): Boolean {
        return try {
            val file = resolveSafe(relativePath) ?: return false
            ensureDirectory(file.parentFile)
            if (append) {
                FileWriter(file, true).use { it.write(content) }
            } else {
                // Перезапись можно отменить: сохраняем прежнюю версию в корзину.
                if (file.isFile && !relativePath.contains(".pai_trash")) {
                    backupOverwrite(relativePath, file)
                }
                file.writeText(content, Charsets.UTF_8)
            }
            true
        } catch (e: Exception) {
            false
        }
    }
    
    fun readFile(relativePath: String): String? {
        return try {
            val file = resolveSafe(relativePath) ?: return null
            if (file.exists() && file.isFile) {
                file.readText(Charsets.UTF_8)
            } else {
                // Try in incoming/ subdirectory
                val incomingFile = resolveSafe("incoming/" + normalizePath(relativePath))
                if (incomingFile != null && incomingFile.exists() && incomingFile.isFile) {
                    incomingFile.readText(Charsets.UTF_8)
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            null
        }
    }
    
    fun delete(relativePath: String, recursive: Boolean = true): Boolean {
        return try {
            val file = resolveSafe(relativePath) ?: return false
            if (file.isDirectory) {
                if (recursive) file.deleteRecursively() else file.delete()
            } else {
                file.delete()
            }
        } catch (e: Exception) {
            false
        }
    }
    
    /**
     * Перемещает удаляемый файл/папку в корзину workspace вместо безвозвратного
     * удаления. Возвращает запись manifest'а или null.
     */
    fun trash(relativePath: String, recursive: Boolean = true): PaiTrashEntry? =
        synchronized(trashLock) {
            if (relativePath.isBlank() || relativePath.contains(".pai_trash")) return null
            val source = resolveSafe(relativePath) ?: return null
            if (!source.exists()) return null
            if (source.isDirectory && !recursive) return null
            val entry = storeInTrash(source, relativePath, kind = "delete") ?: return null
            entry
        }

    fun trashEntries(): List<PaiTrashEntry> = synchronized(trashLock) {
        loadTrash().sortedByDescending { it.createdAt }
    }

    /** Возвращает файл из корзины; текущая цель предварительно сохраняется. */
    fun restoreFromTrash(id: String): Boolean = synchronized(trashLock) {
        val entries = loadTrash().toMutableList()
        val entry = entries.firstOrNull { it.id == id } ?: return false
        val stored = File(entry.storedPath)
        if (!stored.exists()) {
            entries.removeAll { it.id == id }
            saveTrash(entries)
            return false
        }
        val target = resolveSafe(entry.originalPath) ?: return false
        var replacement: PaiTrashEntry? = null
        if (target.exists()) {
            replacement = storeInTrash(target, entry.originalPath, kind = "replace", persist = false)
                ?: return false
        }
        ensureDirectory(target.parentFile)
        val restored = moveFile(stored, target)
        if (!restored) return false
        entries.removeAll { it.id == id }
        if (replacement != null) entries.add(0, replacement)
        pruneTrash(entries)
        saveTrash(entries)
        true
    }

    /** Безвозвратно очищает корзину. */
    fun emptyTrash(): Int = synchronized(trashLock) {
        val entries = loadTrash()
        var removed = 0
        entries.forEach { entry ->
            val stored = File(entry.storedPath)
            val deleted = if (stored.isDirectory) {
                stored.deleteRecursively()
            } else {
                stored.delete()
            }
            if (deleted) removed++
        }
        saveTrash(emptyList())
        runCatching { tempBackupPath().deleteRecursively() }
        removed
    }

    private fun backupOverwrite(relativePath: String, file: File) {
        if (file.length() > MAX_BACKUP_BYTES) return
        synchronized(trashLock) {
            val temp = File(tempBackupPath(), "${System.nanoTime()}-${file.name}")
            val copied = runCatching { file.copyTo(temp, overwrite = true) }.getOrNull() ?: return
            val entry = storeInTrash(copied, relativePath, kind = "overwrite")
            if (entry == null) runCatching { temp.delete() }
        }
    }

    private fun tempBackupPath(): File =
        File(trashRoot(), "tmp").apply { mkdirs() }

    private fun storeInTrash(
        source: File,
        originalPath: String,
        kind: String,
        persist: Boolean = true
    ): PaiTrashEntry? {
        if (source.length() > MAX_BACKUP_BYTES) return null
        val id = System.currentTimeMillis().toString(36) + "-" +
            (1000..9999).random().toString(36)
        val safeName = source.name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        val stored = File(trashRoot(), "$id-$safeName")
        if (!moveFile(source, stored)) return null
        val size = if (stored.isDirectory) {
            stored.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        } else {
            stored.length()
        }
        val entry = PaiTrashEntry(
            id = id,
            originalPath = originalPath,
            storedPath = stored.absolutePath,
            kind = kind,
            size = size
        )
        if (persist) {
            val entries = loadTrash().toMutableList()
            entries.add(0, entry)
            pruneTrash(entries)
            saveTrash(entries)
        }
        return entry
    }

    private fun pruneTrash(entries: MutableList<PaiTrashEntry>) {
        while (entries.size > MAX_TRASH_ENTRIES) {
            val removed = entries.removeAt(entries.lastIndex)
            runCatching {
                val stored = File(removed.storedPath)
                if (stored.isDirectory) stored.deleteRecursively() else stored.delete()
            }
        }
    }

    private fun moveFile(source: File, target: File): Boolean {
        ensureDirectory(target.parentFile)
        if (source.renameTo(target)) return true
        return runCatching {
            if (source.isDirectory) {
                source.copyRecursively(target, overwrite = true)
                source.deleteRecursively()
            } else {
                source.copyTo(target, overwrite = true)
                source.delete()
            }
            true
        }.getOrDefault(false)
    }

    private fun trashRoot(): File = File(workspaceRoot, ".pai_trash")

    private fun trashManifest(): File = File(trashRoot(), "manifest.json")

    private fun loadTrash(): MutableList<PaiTrashEntry> {
        val file = trashManifest()
        if (!file.isFile) return mutableListOf()
        return runCatching {
            val parsed = gson.fromJson(
                file.readText(Charsets.UTF_8),
                Array<PaiTrashEntry>::class.java
            )?.toMutableList()
            parsed?.filterTo(mutableListOf()) { isStoredPathSafe(it.storedPath) }
                ?: mutableListOf()
        }.getOrDefault(mutableListOf())
    }

    private fun isStoredPathSafe(path: String): Boolean = runCatching {
        val root = trashRoot().canonicalPath + File.separator
        File(path).canonicalPath.startsWith(root)
    }.getOrDefault(false)

    private fun saveTrash(entries: List<PaiTrashEntry>) {
        runCatching {
            trashRoot().mkdirs()
            trashManifest().writeText(gson.toJson(entries), Charsets.UTF_8)
        }
    }

    fun move(sourcePath: String, targetPath: String, overwrite: Boolean = false): Boolean {
        return try {
            val sourceFile = resolveSafe(sourcePath) ?: return false
            val targetFile = resolveSafe(targetPath) ?: return false
            if (!sourceFile.exists()) return false
            if (targetFile.exists() && !overwrite) return false
            ensureDirectory(targetFile.parentFile)
            sourceFile.renameTo(targetFile)
        } catch (e: Exception) {
            false
        }
    }
    
    fun listFiles(relativePath: String = "", recursive: Boolean = false): List<FileInfo> {
        val dir = resolveSafe(relativePath) ?: return emptyList()
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        val files = mutableListOf<FileInfo>()
        val children = dir.listFiles() ?: return emptyList()
        for (file in children) {
            try {
                val fileRelativePath = file.relativeTo(workspaceRoot).path
                files.add(
                    FileInfo(
                        path = fileRelativePath,
                        name = file.name,
                        size = file.length(),
                        isDirectory = file.isDirectory,
                        lastModified = file.lastModified()
                    )
                )
                if (recursive && file.isDirectory) {
                    files.addAll(listFiles(fileRelativePath, true))
                }
            } catch (_: Exception) {
                continue
            }
        }
        return files
    }
    
    fun analyzeDirectory(relativePath: String = ""): DirectoryAnalysis {
        val files = listFiles(relativePath, recursive = true)
        val byExtension = files.filter { !it.isDirectory }
        val fileTypes = byExtension.groupBy { it.name.substringAfterLast('.', "no_ext") }
            .mapValues { it.value.size }
        val totalSize = byExtension.sumOf { it.size }
        val lastModified = files.maxOfOrNull { it.lastModified } ?: 0L
        val analysisPath = if (relativePath.isBlank()) "workspace" else relativePath
        return DirectoryAnalysis(
            path = analysisPath,
            totalFiles = byExtension.size,
            totalDirectories = files.count { it.isDirectory },
            totalSizeBytes = totalSize,
            fileTypes = fileTypes,
            lastModified = lastModified
        )
    }
    
    fun getFullFile(relativePath: String): File? {
        val file = resolveSafe(relativePath) ?: return null
        return if (file.exists()) file else null
    }
    
    fun currentDir(): String = ""
    
    fun quickList(maxFiles: Int = 20): String {
        val files = listFiles(currentDir(), recursive = false)
        if (files.isEmpty()) return "пусто"
        val displayList = files.take(maxFiles).map { file ->
            if (file.isDirectory) "${file.name}/" else file.name
        }
        val result = displayList.joinToString(", ")
        if (files.size > maxFiles) {
            return "$result, ... (ещё ${files.size - maxFiles})"
        }
        return result
    }

    /** Нормализация пути вынесена в чистый тестируемый WorkspacePaths. */
    private fun normalizePath(path: String): String = WorkspacePaths.normalize(path)

    /**
     * Разрешает относительный путь в File, гарантированно лежащий внутри [workspaceRoot].
     * null — для небезопасных путей (path traversal).
     */
    private fun resolveSafe(relativePath: String): File? {
        val file = File(workspaceRoot, WorkspacePaths.normalize(relativePath))
        return try {
            val rootPath = workspaceRoot.canonicalFile.path
            val targetPath = file.canonicalFile.path
            if (WorkspacePaths.isInside(rootPath, targetPath)) file else null
        } catch (e: Exception) {
            null
        }
    }

    fun generateTree(relativePath: String = "", maxDepth: Int = 5): String {
        val rootDir = resolveSafe(relativePath) ?: return "[Path not found: $relativePath]"
        if (!rootDir.exists()) return "[Path not found: $relativePath]"
        val sb = StringBuilder()
        sb.append(rootDir.name).append("/\n")
        buildTree(rootDir, "", sb, maxDepth, 0)
        return sb.toString()
    }

    private fun buildTree(dir: File, prefix: String, sb: StringBuilder, maxDepth: Int, depth: Int) {
        if (depth > maxDepth) {
            sb.append(prefix).append("└── ...\n")
            return
        }
        val children = dir.listFiles()?.sortedBy { it.name } ?: return
        for (i in children.indices) {
            val isLast = i == children.lastIndex
            val connector = if (isLast) "└── " else "├── "
            val nextPrefix = if (isLast) "$prefix    " else "$prefix│   "
            val file = children[i]
            if (file.isDirectory) {
                sb.append(prefix).append(connector).append(file.name).append("/\n")
                buildTree(file, nextPrefix, sb, maxDepth, depth + 1)
            } else {
                val size = when {
                    file.length() < 1024 -> "${file.length()} B"
                    file.length() < 1024 * 1024 -> "${file.length() / 1024} KB"
                    else -> "${file.length() / (1024 * 1024)} MB"
                }
                sb.append(prefix).append(connector).append(file.name).append(" ($size)\n")
            }
        }
    }

    fun readDirectory(relativePath: String = "", maxFileSize: Long = 50000, maxTotalChars: Int = 30000): String {
        val rootDir = resolveSafe(relativePath) ?: return "[Path not found: $relativePath]"
        if (!rootDir.exists()) return "[Path not found: $relativePath]"
        val files = listFiles(normalizePath(relativePath), recursive = true)
        val sb = StringBuilder()
        var totalChars = 0
        var skippedCount = 0
        for (fi in files) {
            if (fi.isDirectory) continue
            if (fi.size > maxFileSize) { skippedCount++; continue }
            val content = readFile(fi.path) ?: continue
            val header = "--- ${fi.path} (${fi.sizeFormatted}) ---\n"
            if (totalChars + header.length + content.length > maxTotalChars) { skippedCount++; break }
            sb.append(header)
            sb.append(content)
            if (!content.endsWith("\n")) sb.append("\n")
            sb.append("\n")
            totalChars += header.length + content.length
        }
        if (skippedCount > 0) sb.append("... and $skippedCount more files (skipped due to size)\n")
        return sb.toString()
    }

    fun createReport(content: String, format: String = "md", category: String = "analysis"): String {
        val timestamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.getDefault()).format(Date())
        val filename = "report_${category}_$timestamp.$format"
        val relativePath = "$REPORTS_DIR/$filename"
        if (writeFile(relativePath, content)) {
            return relativePath
        }
        throw IllegalStateException("Failed to create report")
    }

    fun getFileInfo(relativePath: String): FileInfo? {
        val file = resolveSafe(relativePath) ?: return null
        if (!file.exists()) return null
        return FileInfo(
            path = relativePath,
            name = file.name,
            size = if (file.isDirectory) 0 else file.length(),
            isDirectory = file.isDirectory,
            lastModified = file.lastModified()
        )
    }
}

/**
 * Information about a file or directory.
 */
data class FileInfo(
    val path: String,
    val name: String,
    val size: Long,
    val isDirectory: Boolean,
    val lastModified: Long
) {
    val sizeFormatted: String
        get() = when {
            size < 1024 -> "$size B"
            size < 1024 * 1024 -> "${size / 1024} KB"
            size < 1024 * 1024 * 1024 -> "${size / (1024 * 1024)} MB"
            else -> "${size / (1024 * 1024 * 1024)} GB"
        }
    
    val lastModifiedFormatted: String
        get() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(lastModified))
}

/**
 * Directory analysis result.
 */
data class DirectoryAnalysis(
    val path: String,
    val totalFiles: Int,
    val totalDirectories: Int,
    val totalSizeBytes: Long,
    val fileTypes: Map<String, Int>,
    val lastModified: Long
) {
    val totalSizeFormatted: String
        get() = when {
            totalSizeBytes < 1024 -> "$totalSizeBytes B"
            totalSizeBytes < 1024 * 1024 -> "${totalSizeBytes / 1024} KB"
            totalSizeBytes < 1024 * 1024 * 1024 -> "${totalSizeBytes / (1024 * 1024)} MB"
            else -> "${totalSizeBytes / (1024 * 1024 * 1024)} GB"
        }

    fun getSummary(): String {
        return """
        Path: $path
        Files: $totalFiles
        Directories: $totalDirectories
        Total size: $totalSizeFormatted
        File types: ${fileTypes.entries.joinToString { "${it.key}: ${it.value}" }}
        """.trimIndent()
    }
}
