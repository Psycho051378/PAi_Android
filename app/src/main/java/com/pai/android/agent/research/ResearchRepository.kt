package com.pai.android.agent.research

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.pai.android.agent.FileManager
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Файловое хранилище исследований в workspace/research/<id>/.
 * Session JSON атомарно перезаписывается, исходники лежат отдельными файлами.
 */
@Singleton
class ResearchRepository @Inject constructor(
    private val fileManager: FileManager
) {
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private val lock = Any()

    fun root(): File = File(fileManager.workspaceRoot, "research").apply { mkdirs() }

    fun sessionDir(sessionId: String): File =
        File(root(), sessionId).apply { mkdirs() }

    fun create(brief: ResearchBrief): ResearchSession {
        val session = ResearchSession(brief = brief)
        sessionDir(session.id)
        save(session)
        return session
    }

    @Synchronized
    fun save(session: ResearchSession) {
        val dir = sessionDir(session.id)
        val target = File(dir, "session.json")
        val temp = File(dir, "session.json.tmp")
        val serialized = gson.toJson(session.copy(updatedAt = System.currentTimeMillis()))
        temp.writeText(serialized, Charsets.UTF_8)
        if (!temp.renameTo(target)) {
            target.writeText(serialized, Charsets.UTF_8)
            temp.delete()
        }
    }

    fun load(sessionId: String): ResearchSession? {
        val file = File(sessionDir(sessionId), "session.json")
        if (!file.isFile) return null
        return runCatching {
            gson.fromJson(file.readText(Charsets.UTF_8), ResearchSession::class.java)
        }.getOrNull()
    }

    fun listSummaries(): List<ResearchSummary> {
        val dirs = root().listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            load(dir.name)?.let { session ->
                ResearchSummary(
                    id = session.id,
                    question = session.brief.question,
                    status = session.status,
                    stage = session.stage,
                    progress = session.progress,
                    message = session.message,
                    error = session.error,
                    sourceCount = session.sources.size,
                    evidenceCount = session.evidence.size,
                    reports = session.reports,
                    createdAt = session.createdAt,
                    updatedAt = session.updatedAt
                )
            }
        }.sortedByDescending { it.updatedAt }
    }

    fun saveSourceText(sessionId: String, sourceId: String, text: String): String {
        val dir = File(sessionDir(sessionId), "sources").apply { mkdirs() }
        val file = File(dir, "$sourceId.txt")
        file.writeText(text, Charsets.UTF_8)
        return relativeToWorkspace(file)
    }

    fun readSourceText(sessionId: String, source: ResearchSource): String {
        val file = if (source.contentFile.isNotBlank()) {
            File(fileManager.workspaceRoot, source.contentFile)
        } else {
            File(File(sessionDir(sessionId), "sources"), "${source.id}.txt")
        }
        return runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
    }

    fun reportFile(sessionId: String, format: String): File {
        val dir = File(sessionDir(sessionId), "reports").apply { mkdirs() }
        val extension = when (format.lowercase()) {
            "md", "markdown" -> "md"
            "html", "htm" -> "html"
            "docx", "doc" -> "docx"
            "pptx" -> "pptx"
            "pdf" -> "pdf"
            "xlsx" -> "xlsx"
            else -> "txt"
        }
        return File(dir, "report.$extension")
    }

    fun saveReportText(sessionId: String, format: String, text: String): String {
        val file = reportFile(sessionId, format)
        file.writeText(text, Charsets.UTF_8)
        return relativeToWorkspace(file)
    }

    fun saveReportBytes(sessionId: String, format: String, bytes: ByteArray): String {
        val file = reportFile(sessionId, format)
        file.writeBytes(bytes)
        return relativeToWorkspace(file)
    }

    fun relativeToWorkspace(file: File): String = runCatching {
        file.relativeTo(fileManager.workspaceRoot).invariantSeparatorsPath
    }.getOrDefault(file.absolutePath)

    fun absoluteReportPath(relativePath: String): File =
        if (File(relativePath).isAbsolute) File(relativePath)
        else File(fileManager.workspaceRoot, relativePath)

    fun delete(sessionId: String): Boolean {
        val dir = File(root(), sessionId)
        return dir.deleteRecursively()
    }
}
