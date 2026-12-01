package com.pai.android.agent.project

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName

/**
 * Разбор и валидация ProjectSpec от manager-модели.
 * Проверяет пути, уникальность, зависимости и отсутствие циклов.
 */
object ProjectPlanParser {

    private const val MAX_FILES = 20

    private data class RawProject(
        val name: String? = null,
        val goal: String? = null,
        val stack: String? = null,
        val files: List<RawFile>? = null,
        val acceptance: List<String>? = null,
        val checks: List<String>? = null
    )

    private data class RawFile(
        val path: String? = null,
        val role: String? = null,
        val description: String? = null,
        val language: String? = null,
        @SerializedName("depends_on") val dependsOn: List<String>? = null
    )

    fun parse(jsonText: String, fallbackGoal: String): ProjectSpec? {
        val json = extractJson(jsonText) ?: return null
        val raw = runCatching { Gson().fromJson(json, RawProject::class.java) }.getOrNull() ?: return null
        val rawFiles = raw.files.orEmpty()
        if (rawFiles.isEmpty() || rawFiles.size > MAX_FILES) return null

        val files = mutableListOf<ProjectFileSpec>()
        val paths = mutableSetOf<String>()
        for (file in rawFiles) {
            val safePath = ProjectPathPolicy.safeRelativePath(file.path.orEmpty()) ?: return null
            if (!paths.add(safePath)) return null
            files += ProjectFileSpec(
                path = safePath,
                role = file.role.orEmpty().take(120),
                description = file.description.orEmpty().take(1000),
                language = file.language.orEmpty().take(40)
                    .ifBlank { languageFromPath(safePath) },
                dependsOn = file.dependsOn.orEmpty().mapNotNull {
                    ProjectPathPolicy.safeRelativePath(it)
                }.distinct()
            )
        }
        if (files.any { spec -> spec.dependsOn.any { it !in paths || it == spec.path } }) return null
        val ordered = topological(files) ?: return null

        return ProjectSpec(
            goal = raw.goal?.trim()?.takeIf { it.isNotBlank() } ?: fallbackGoal,
            name = raw.name?.trim()?.take(80)?.takeIf { it.isNotBlank() },
            stack = raw.stack.orEmpty().take(200),
            files = ordered,
            acceptance = raw.acceptance.orEmpty()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .take(12),
            checks = raw.checks.orEmpty()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .take(12)
        )
    }

    private fun topological(files: List<ProjectFileSpec>): List<ProjectFileSpec>? {
        val byPath = files.associateBy { it.path }
        val state = mutableMapOf<String, Int>()
        val result = mutableListOf<ProjectFileSpec>()

        fun visit(path: String): Boolean {
            when (state[path]) {
                1 -> return false
                2 -> return true
            }
            val file = byPath[path] ?: return false
            state[path] = 1
            for (dependency in file.dependsOn) {
                if (!visit(dependency)) return false
            }
            state[path] = 2
            result += file
            return true
        }

        for (file in files) {
            if (!visit(file.path)) return null
        }
        return result
    }

    private fun languageFromPath(path: String): String {
        val ext = path.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "html", "htm" -> "html"
            "css" -> "css"
            "js", "mjs" -> "javascript"
            "ts", "tsx" -> "typescript"
            "py" -> "python"
            "kt" -> "kotlin"
            "java" -> "java"
            "json" -> "json"
            "md" -> "markdown"
            "xml" -> "xml"
            "yml", "yaml" -> "yaml"
            else -> ext
        }
    }

    private fun extractJson(text: String): String? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return text.substring(start, end + 1)
    }
}
