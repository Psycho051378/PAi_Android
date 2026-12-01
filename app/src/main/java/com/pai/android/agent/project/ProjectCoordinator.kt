package com.pai.android.agent.project

import com.google.gson.Gson
import com.pai.android.agent.FileManager
import com.pai.android.agent.runtime.HybridModelGateway
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Создаёт проект как набор файлов в workspace, а не как один ответ модели.
 *
 * Цикл: спецификация → генерация файла → запись → проверка → repair.
 * Финальную приёмку делает manager-модель по acceptance-критериям.
 */
@Singleton
class ProjectCoordinator @Inject constructor(
    private val planFactory: ProjectPlanFactory,
    private val gateway: HybridModelGateway,
    private val fileManager: FileManager
) {

    private val gson = Gson()

    companion object {
        private const val PROJECTS_DIR = "projects"
        private const val MAX_REPAIR_ATTEMPTS = 2
        private const val MAX_FILE_TOKENS = 4096
        private const val MAX_DEPENDENCY_CHARS = 6000
        private const val MAX_ACCEPTANCE_REVIEW_CHARS = 8000
    }

    suspend fun build(goal: String, context: String = ""): ProjectBuildResult? {
        val spec = planFactory.createSpec(goal, context)
            ?: return ProjectBuildResult(
                projectPath = "",
                spec = ProjectSpec(goal = goal),
                writtenFiles = emptyList(),
                checks = emptyList(),
                accepted = false,
                acceptanceIssues = listOf("Не удалось составить спецификацию проекта"),
                summary = "Проект не создан: планировщик не вернул спецификацию.",
                error = "no project spec"
            )

        val projectDir = resolveProjectDir(spec)
        fileManager.createDirectory(projectDir)
        val state = loadOrCreateState(projectDir, spec)
        saveState(projectDir, state)

        val written = mutableListOf<String>()
        var currentState = state
        for (file in spec.files) {
            val absRelative = "$projectDir/${file.path}"
            val existing = currentState.files.firstOrNull { it.path == file.path }
            if (existing?.status == ProjectFileStatus.CHECKED.name &&
                fileManager.readFile(absRelative)?.isNotBlank() == true
            ) {
                // Продолжение проекта после рестарта.
                written += file.path
                continue
            }

            val generated = generateFile(spec, file, projectDir, context)
            if (generated == null) {
                currentState = updateFileState(
                    currentState,
                    file.path,
                    ProjectFileStatus.FAILED,
                    MAX_REPAIR_ATTEMPTS + 1,
                    listOf("Модель не вернула содержимое файла")
                )
                saveState(projectDir, currentState)
                continue
            }

            var content = generated.second
            var attempts = generated.first
            var issues = ProjectChecker.check(file.path, content).issues
            var checkAttempt = 0
            while (issues.isNotEmpty() && checkAttempt < MAX_REPAIR_ATTEMPTS) {
                checkAttempt++
                val repaired = repairFile(spec, file, content, issues, projectDir, context)
                    ?: break
                content = repaired
                attempts++
                issues = ProjectChecker.check(file.path, content).issues
                currentState = updateFileState(
                    currentState,
                    file.path,
                    if (issues.isEmpty()) ProjectFileStatus.REPAIRED else ProjectFileStatus.GENERATED,
                    attempts,
                    issues
                )
                saveState(projectDir, currentState)
            }

            if (!fileManager.writeFile(absRelative, content)) {
                currentState = updateFileState(
                    currentState,
                    file.path,
                    ProjectFileStatus.FAILED,
                    attempts,
                    listOf("Не удалось записать файл")
                )
                saveState(projectDir, currentState)
                continue
            }
            written += file.path
            currentState = updateFileState(
                currentState,
                file.path,
                if (issues.isEmpty()) ProjectFileStatus.CHECKED else ProjectFileStatus.FAILED,
                attempts,
                issues
            )
            saveState(projectDir, currentState)
        }

        val checks = spec.files.mapNotNull { file ->
            val content = fileManager.readFile("$projectDir/${file.path}") ?: return@mapNotNull null
            ProjectChecker.check(file.path, content)
        }
        var acceptance = reviewAcceptance(spec, projectDir, checks, context)
        var accepted = acceptance.first
        var acceptanceIssues = acceptance.second

        if (!accepted && acceptanceIssues.isNotEmpty()) {
            // Один проход точечного repair по проблемам manager'а.
            for (issue in acceptanceIssues.take(4)) {
                val file = spec.files.firstOrNull { issue.contains(it.path) } ?: continue
                val absRelative = "$projectDir/${file.path}"
                val old = fileManager.readFile(absRelative) ?: continue
                val repaired = repairFile(
                    spec,
                    file,
                    old,
                    listOf(issue),
                    projectDir,
                    context
                ) ?: continue
                fileManager.writeFile(absRelative, repaired)
            }
            acceptance = reviewAcceptance(spec, projectDir, checks, context)
            accepted = acceptance.first
            acceptanceIssues = acceptance.second
        }

        currentState = currentState.copy(
            status = if (accepted) "COMPLETED" else "REVIEW",
            accepted = accepted,
            acceptanceIssues = acceptanceIssues,
            updatedAt = System.currentTimeMillis()
        )
        saveState(projectDir, currentState)

        val summary = buildSummary(projectDir, spec, written, checks, accepted, acceptanceIssues)
        return ProjectBuildResult(
            projectPath = projectDir,
            spec = spec,
            writtenFiles = written,
            checks = checks,
            accepted = accepted,
            acceptanceIssues = acceptanceIssues,
            summary = summary,
            error = if (written.isEmpty()) "no files generated" else null
        )
    }

    private fun resolveProjectDir(spec: ProjectSpec): String {
        val base = "$PROJECTS_DIR/${ProjectPathPolicy.projectSlug(spec.goal)}"
        val existingJson = fileManager.readFile("$base/project.json")
        if (existingJson == null) return base
        val existing = runCatching {
            gson.fromJson(existingJson, ProjectState::class.java)
        }.getOrNull()
        if (existing != null &&
            existing.spec.goal.trim().equals(spec.goal.trim(), ignoreCase = true)
        ) {
            return base
        }
        return "$base-${System.currentTimeMillis() / 1000}"
    }

    private fun loadOrCreateState(projectDir: String, spec: ProjectSpec): ProjectState {
        val json = fileManager.readFile("$projectDir/project.json")
        val existing = json?.let {
            runCatching { gson.fromJson(it, ProjectState::class.java) }.getOrNull()
        }
        if (existing != null &&
            existing.spec.goal.trim().equals(spec.goal.trim(), ignoreCase = true)
        ) {
            return existing.copy(spec = spec, updatedAt = System.currentTimeMillis())
        }
        return ProjectState(spec = spec)
    }

    private fun saveState(projectDir: String, state: ProjectState) {
        fileManager.writeFile(
            "$projectDir/project.json",
            gson.toJson(state.copy(updatedAt = System.currentTimeMillis()))
        )
    }

    private fun updateFileState(
        state: ProjectState,
        path: String,
        status: ProjectFileStatus,
        attempts: Int,
        issues: List<String>
    ): ProjectState {
        val record = ProjectFileRecord(
            path = path,
            status = status.name,
            attempts = attempts,
            issues = issues.take(8)
        )
        val updated = state.files.filterNot { it.path == path } + record
        return state.copy(files = updated, updatedAt = System.currentTimeMillis())
    }

    private suspend fun generateFile(
        spec: ProjectSpec,
        file: ProjectFileSpec,
        projectDir: String,
        context: String
    ): Pair<Int, String>? {
        val dependencies = dependencyContext(file, projectDir)
        var prompt = buildFilePrompt(spec, file, dependencies, context)
        var attempts = 1
        var result = gateway.runCloud(
            prompt = prompt,
            systemPrompt = "Return only the complete content of the requested file. No markdown fences.",
            maxTokens = MAX_FILE_TOKENS
        )
        var text = stripFences(result.getOrNull().orEmpty())
        if (text.isBlank()) {
            result = gateway.runCloud(
                prompt = "$prompt\n\nПредыдущий ответ был пустым. Верни полный файл.",
                systemPrompt = "Return only the complete file content. No markdown.",
                maxTokens = MAX_FILE_TOKENS
            )
            text = stripFences(result.getOrNull().orEmpty())
            attempts++
        }
        return if (text.isNotBlank()) attempts to text else null
    }

    private suspend fun repairFile(
        spec: ProjectSpec,
        file: ProjectFileSpec,
        content: String,
        issues: List<String>,
        projectDir: String,
        context: String
    ): String? {
        val prompt = buildString {
            appendLine("Ты исправляешь один файл проекта.")
            appendLine("Цель проекта: ${spec.goal}")
            appendLine("Стек: ${spec.stack}")
            appendLine("Файл: ${file.path}")
            appendLine("Задача файла: ${file.description}")
            appendLine()
            appendLine("Текущее содержимое:")
            appendLine(content.take(12000))
            appendLine()
            appendLine("Проблемы, которые нужно исправить:")
            issues.take(8).forEach { appendLine("- $it") }
            appendLine()
            appendLine("Верни ТОЛЬКО полное исправленное содержимое файла без markdown.")
            if (context.isNotBlank()) {
                appendLine()
                appendLine("Контекст пользователя: ${context.take(1500)}")
            }
        }
        val result = gateway.runCloud(
            prompt = prompt,
            systemPrompt = "Return only the complete corrected file content. No markdown.",
            maxTokens = MAX_FILE_TOKENS
        )
        val text = stripFences(result.getOrNull().orEmpty())
        return text.takeIf { it.isNotBlank() }
    }

    private fun buildFilePrompt(
        spec: ProjectSpec,
        file: ProjectFileSpec,
        dependencies: String,
        context: String
    ): String = buildString {
        appendLine("Ты генерируешь один файл проекта.")
        appendLine("Цель: ${spec.goal}")
        appendLine("Стек: ${spec.stack}")
        appendLine("Файл: ${file.path}")
        appendLine("Роль: ${file.role}")
        appendLine("Язык: ${file.language}")
        appendLine("Описание: ${file.description}")
        appendLine()
        appendLine("Манифест проекта:")
        spec.files.forEach { appendLine("- ${it.path} — ${it.description}") }
        if (dependencies.isNotBlank()) {
            appendLine()
            appendLine("Зависимые файлы (уже созданные):")
            appendLine(dependencies.take(MAX_DEPENDENCY_CHARS))
        }
        if (spec.acceptance.isNotEmpty()) {
            appendLine()
            appendLine("Критерии приёмки проекта:")
            spec.acceptance.forEach { appendLine("- $it") }
        }
        if (context.isNotBlank()) {
            appendLine()
            appendLine("Контекст пользователя: ${context.take(1500)}")
        }
        appendLine()
        appendLine("Верни ТОЛЬКО полное содержимое файла ${file.path}, без markdown,")
        appendLine("без пояснений, без заглушек. Файл должен быть готов к запуску.")
    }

    private fun dependencyContext(file: ProjectFileSpec, projectDir: String): String = buildString {
        var used = 0
        for (dependency in file.dependsOn) {
            if (used >= MAX_DEPENDENCY_CHARS) break
            val content = fileManager.readFile("$projectDir/$dependency") ?: continue
            val part = content.take(3000)
            appendLine("--- $dependency ---")
            appendLine(part)
            appendLine()
            used += part.length
        }
    }

    private suspend fun reviewAcceptance(
        spec: ProjectSpec,
        projectDir: String,
        checks: List<ProjectCheckResult>,
        context: String
    ): Pair<Boolean, List<String>> {
        val files = spec.files.mapNotNull { file ->
            val content = fileManager.readFile("$projectDir/${file.path}") ?: return@mapNotNull null
            file.path to content
        }
        val prompt = buildString {
            appendLine("Ты принимаешь проект для пользователя.")
            appendLine("Цель: ${spec.goal}")
            appendLine("Стек: ${spec.stack}")
            appendLine("Файлы: ${spec.files.joinToString { it.path }}")
            appendLine("Критерии приёмки:")
            spec.acceptance.ifEmpty { listOf("все файлы содержательны и проект работоспособен") }
                .forEach { appendLine("- $it") }
            appendLine()
            appendLine("Результаты проверок:")
            checks.forEach { check ->
                appendLine("- ${check.path}: ${if (check.ok) "OK" else check.issues.joinToString("; ")}")
            }
            appendLine()
            appendLine("Содержимое (фрагменты):")
            var used = 0
            for ((path, content) in files) {
                if (used >= MAX_ACCEPTANCE_REVIEW_CHARS) break
                val part = content.take(1200)
                appendLine("--- $path ---")
                appendLine(part)
                used += part.length
            }
            if (context.isNotBlank()) {
                appendLine()
                appendLine("Контекст: ${context.take(1200)}")
            }
            appendLine()
            appendLine("Верни JSON: {\"accepted\":true|false,\"issues\":[\"path: проблема\"]}")
        }
        val result = gateway.runCloud(
            prompt = prompt,
            systemPrompt = "Return only JSON for project acceptance.",
            maxTokens = 1024
        )
        val text = result.getOrNull() ?: return checks.all { it.ok } to emptyList()
        val json = extractJson(text)
        if (json == null) return checks.all { it.ok } to emptyList()
        val accepted = json.optBoolean("accepted", checks.all { it.ok })
        val issues = mutableListOf<String>()
        json.optJSONArray("issues")?.let { array ->
            for (i in 0 until array.length()) {
                array.optString(i).takeIf { it.isNotBlank() }?.let { issues += it }
            }
        }
        return accepted to issues
    }

    private fun buildSummary(
        projectDir: String,
        spec: ProjectSpec,
        written: List<String>,
        checks: List<ProjectCheckResult>,
        accepted: Boolean,
        issues: List<String>
    ): String = buildString {
        appendLine(if (accepted) "Проект создан: $projectDir" else "Проект создан частично: $projectDir")
        appendLine("Стек: ${spec.stack.ifBlank { "не указан" }}")
        appendLine("Файлы: ${written.joinToString(", ").ifBlank { "нет" }}")
        val failedChecks = checks.filter { !it.ok }
        if (failedChecks.isNotEmpty()) {
            appendLine("Проверки с замечаниями:")
            failedChecks.forEach { appendLine("- ${it.path}: ${it.issues.joinToString("; ")}") }
        }
        if (issues.isNotEmpty()) {
            appendLine("Приёмка:")
            issues.forEach { appendLine("- $it") }
        }
        append("Открыть проект можно из workspace по пути $projectDir.")
    }

    private fun stripFences(text: String): String {
        val trimmed = text.trim()
        val blocks = Regex(
            "```(?:html|css|javascript|js|python|kotlin|java|json|xml|yaml|yml|typescript|ts)?\\s*\\n?(.*?)\\n?```",
            RegexOption.DOT_MATCHES_ALL
        ).findAll(trimmed).map { it.groupValues[1].trim() }.filter { it.isNotBlank() }.toList()
        return if (blocks.isNotEmpty()) blocks.maxByOrNull { it.length } ?: trimmed else trimmed
    }

    private fun extractJson(text: String): JSONObject? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(text.substring(start, end + 1)) }.getOrNull()
    }
}
