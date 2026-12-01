package com.pai.android.agent.project

import com.google.gson.annotations.SerializedName
import java.util.Locale

/**
 * Спецификация проекта, которую составляет manager-модель.
 * Не зависит от языка: files — это граф артефактов, а не список ключевых слов.
 */
data class ProjectSpec(
    val goal: String,
    /** Короткое название проекта на языке пользователя (например, «Тетрис»). */
    val name: String? = null,
    /** Исходная формулировка пользователя: по ней называется каталог и проект. */
    val userGoal: String? = null,
    val stack: String = "",
    val files: List<ProjectFileSpec> = emptyList(),
    val acceptance: List<String> = emptyList(),
    val checks: List<String> = emptyList()
) {
    fun displayName(): String =
        (name ?: "").ifBlank { (userGoal ?: "").ifBlank { goal } }
}

data class ProjectFileSpec(
    val path: String,
    val role: String = "",
    val description: String = "",
    val language: String = "",
    @SerializedName("depends_on") val dependsOn: List<String> = emptyList()
)

enum class ProjectFileStatus {
    PENDING,
    GENERATED,
    CHECKED,
    REPAIRED,
    FAILED
}

data class ProjectFileRecord(
    val path: String,
    val status: String = ProjectFileStatus.PENDING.name,
    val attempts: Int = 0,
    val issues: List<String> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class ProjectState(
    val spec: ProjectSpec,
    val status: String = "BUILDING",
    val files: List<ProjectFileRecord> = emptyList(),
    val acceptanceIssues: List<String> = emptyList(),
    val accepted: Boolean = false,
    /** true только после успешного запуска тестов/проверки поведения. */
    val runtimeVerified: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class ProjectCheckResult(
    val path: String,
    val ok: Boolean,
    val issues: List<String> = emptyList()
)

data class ProjectBuildResult(
    val projectPath: String,
    val spec: ProjectSpec,
    val writtenFiles: List<String>,
    val checks: List<ProjectCheckResult>,
    val accepted: Boolean,
    val acceptanceIssues: List<String>,
    val summary: String,
    val error: String? = null
)

data class ProjectTestResult(
    val projectPath: String,
    val language: String,
    val supported: Boolean,
    val verified: Boolean,
    val summary: String,
    val output: String = "",
    val error: String? = null
)

/**
 * Безопасные относительные пути проекта. Чистая логика, тестируется без Android.
 */
object ProjectPathPolicy {

    private val safeSegment = Regex("[\\p{L}\\p{N}._-]+")
    private val slugRegex = Regex("[^\\p{L}\\p{N}]+")

    fun safeRelativePath(raw: String): String? {
        val path = raw.trim().replace('\\', '/').removePrefix("./")
        if (path.isBlank() || path.length > 240) return null
        if (path.startsWith("/") || path.contains(':') || path.contains('\u0000')) return null
        val segments = path.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty() || segments.size > 12) return null
        if (segments.any {
                it == "." || it == ".." ||
                    it.length > 80 || !safeSegment.matches(it)
            }
        ) {
            return null
        }
        return segments.joinToString("/")
    }

    fun projectSlug(goal: String): String {
        val slug = goal.lowercase(Locale.ROOT)
            .replace('ё', 'е')
            .replace(slugRegex, "-")
            .trim('-')
            .take(40)
        return slug.ifBlank { "project" }
    }
}
