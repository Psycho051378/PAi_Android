package com.pai.android.agent.project

import com.google.gson.Gson
import com.pai.android.agent.FileManager
import com.pai.android.agent.runtime.HybridModelGateway
import kotlinx.coroutines.delay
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
    private val fileManager: FileManager,
    private val sessionStore: ProjectSessionStore
) {

    private val gson = Gson()

    private data class FileGeneration(
        val attempts: Int,
        val content: String?,
        val error: String?
    )

    companion object {
        private const val PROJECTS_DIR = "projects"
        private const val MAX_REPAIR_ATTEMPTS = 2
        private const val MAX_FILE_ATTEMPTS = 3
        private const val MAX_DEPENDENCY_CHARS = 6000
        private const val MAX_ACCEPTANCE_REVIEW_CHARS = 8000
    }

    suspend fun build(goal: String, context: String = "", chatId: String? = null): ProjectBuildResult? {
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

            if (written.isNotEmpty()) {
                // Не долбим провайдера тремя запросами подряд: у бесплатных
                // тарифов это часто приводит к пустому ответу/429.
                delay(1_000L)
            }
            val generated = generateFile(spec, file, projectDir, context)
            val generatedContent = generated.content
            if (generatedContent == null) {
                currentState = updateFileState(
                    currentState,
                    file.path,
                    ProjectFileStatus.FAILED,
                    generated.attempts,
                    listOf(
                        "Модель не вернула содержимое файла" +
                            (generated.error?.takeIf { it.isNotBlank() }?.let { ": ${it.take(300)}" } ?: "")
                    )
                )
                saveState(projectDir, currentState)
                continue
            }

            var content: String = generatedContent
            var attempts = generated.attempts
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

        fun collectChecks(): List<ProjectCheckResult> = spec.files.mapNotNull { file ->
            val content = fileManager.readFile("$projectDir/${file.path}") ?: return@mapNotNull null
            ProjectChecker.check(file.path, content)
        }

        fun checkIssues(checks: List<ProjectCheckResult>): List<String> =
            checks.filterNot { it.ok }.flatMap { check ->
                check.issues.map { "${check.path}: $it" }
            }

        var checks = collectChecks()
        var integrity = integrityIssues(projectDir, spec)
        var acceptance = reviewAcceptance(spec, projectDir, checks, context)
        fun allFilesPresent(): Boolean = spec.files.all {
            fileManager.readFile("$projectDir/${it.path}")?.isNotBlank() == true
        }
        var accepted = acceptance.first && checks.all { it.ok } && allFilesPresent() && integrity.isEmpty()
        var acceptanceIssues = (acceptance.second + checkIssues(checks) + integrity).distinct()

        if (!accepted) {
            // Сначала закрываем самый грубый дефект — отсутствующий файл.
            val missingFiles = spec.files.filter {
                fileManager.readFile("$projectDir/${it.path}").isNullOrBlank()
            }
            for (file in missingFiles) {
                delay(2_000L)
                val generated = generateFile(
                    spec,
                    file,
                    projectDir,
                    "$context\nСоздай отсутствующий файл, проект уже частично готов."
                )
                val generatedContent = generated.content ?: continue
                if (fileManager.writeFile("$projectDir/${file.path}", generatedContent) &&
                    file.path !in written
                ) {
                    written += file.path
                }
            }
            if (missingFiles.isNotEmpty()) {
                checks = collectChecks()
                integrity = integrityIssues(projectDir, spec)
                acceptance = reviewAcceptance(spec, projectDir, checks, context)
                accepted = acceptance.first && checks.all { it.ok } &&
                    allFilesPresent() && integrity.isEmpty()
                acceptanceIssues = (acceptance.second + checkIssues(checks) + integrity).distinct()
            }
        }

        if (!accepted && acceptanceIssues.isNotEmpty()) {
            // Один проход точечного repair по проблемам manager'а, checks и связности.
            for (issue in acceptanceIssues.take(4)) {
                val file = spec.files.firstOrNull { issue.contains(it.path) } ?: continue
                val absRelative = "$projectDir/${file.path}"
                val old = fileManager.readFile(absRelative).orEmpty()
                val repaired = if (old.isBlank()) {
                    delay(2_000L)
                    generateFile(
                        spec,
                        file,
                        projectDir,
                        "$context\nЗамечание приёмки: $issue"
                    ).content
                } else {
                    repairFile(spec, file, old, listOf(issue), projectDir, context)
                } ?: continue
                if (fileManager.writeFile(absRelative, repaired) && file.path !in written) {
                    written += file.path
                }
            }
            checks = collectChecks()
            integrity = integrityIssues(projectDir, spec)
            acceptance = reviewAcceptance(spec, projectDir, checks, context)
            accepted = acceptance.first && checks.all { it.ok } &&
                allFilesPresent() && integrity.isEmpty()
            acceptanceIssues = (acceptance.second + checkIssues(checks) + integrity).distinct()
        }

        currentState = currentState.copy(
            status = if (accepted) "COMPLETED" else "REVIEW",
            accepted = accepted,
            acceptanceIssues = acceptanceIssues,
            runtimeVerified = false,
            updatedAt = System.currentTimeMillis()
        )
        saveState(projectDir, currentState)
        if (written.isNotEmpty()) {
            sessionStore.setActive(projectDir, spec.displayName(), chatId)
        }

        val summary = buildSummary(projectDir, spec, written, checks, accepted, acceptanceIssues, currentState)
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

    /**
     * Продолжает существующий проект по замечанию пользователя. Manager
     * выбирает затронутые файлы, затем выполняется тот же repair/check цикл.
     */
    suspend fun fix(
        projectPath: String?,
        feedback: String,
        context: String = "",
        chatId: String? = null
    ): ProjectBuildResult? {
        val requestedPath = projectPath ?: sessionStore.current()?.path ?: return null
        val safePath = ProjectPathPolicy.safeRelativePath(requestedPath) ?: return null
        if (!safePath.startsWith("$PROJECTS_DIR/")) return null
        val stateJson = fileManager.readFile("$safePath/project.json") ?: return null
        val projectState = runCatching {
            gson.fromJson(stateJson, ProjectState::class.java)
        }.getOrNull() ?: return null
        val spec = projectState.spec
        if (spec.files.isEmpty()) return null

        val selected = selectFilesToFix(spec, safePath, feedback, context)
        val currentContents = spec.files.mapNotNull { file ->
            fileManager.readFile("$safePath/${file.path}")?.let { file.path to it }
        }.toMap()
        val integrityPaths = ProjectIntegrityChecker.check(spec, currentContents)
            .map { it.path }
            .toSet()
        // Порядок spec — топологический: зависимости создаются раньше файлов,
        // которые на них ссылаются.
        val selectedByPath = selected.toMap()
        val orderedSelection = spec.files.mapNotNull { file ->
            when {
                selectedByPath.containsKey(file.path) -> file.path to selectedByPath.getValue(file.path)
                file.path in integrityPaths ->
                    file.path to "Исправь несоответствие разметки, CSS и связей файлов."
                else -> null
            }
        }
        val repairedFiles = mutableListOf<String>()
        var state = projectState

        for (choice in orderedSelection) {
            val file = spec.files.firstOrNull { it.path == choice.first } ?: continue
            val absRelative = "$safePath/${file.path}"
            val old = fileManager.readFile(absRelative).orEmpty()
            var content = old
            var issues = ProjectChecker.check(file.path, content).issues
            var attempts = 0
            var changed = false

            if (old.isBlank()) {
                // Частично созданный проект: файл не был сгенерирован в прошлый
                // раз. Досоздаём его с учётом замечания, а не пропускаем.
                val generated = generateFile(
                    spec,
                    file,
                    safePath,
                    buildString {
                        if (context.isNotBlank()) appendLine(context)
                        appendLine("Замечание пользователя: $feedback")
                        if (choice.second.isNotBlank()) appendLine("Инструкция: ${choice.second}")
                    }
                )
                val generatedContent = generated.content
                if (generatedContent == null) {
                    state = updateFileState(
                        state,
                        file.path,
                        ProjectFileStatus.FAILED,
                        generated.attempts,
                        listOf(
                            "Модель не вернула содержимое файла" +
                                (generated.error?.takeIf { it.isNotBlank() }?.let { ": ${it.take(300)}" } ?: "")
                        )
                    )
                    saveState(safePath, state)
                    continue
                }
                content = generatedContent
                attempts = generated.attempts
                changed = true
                issues = ProjectChecker.check(file.path, content).issues
            }

            val userIssues = buildList {
                if (feedback.isNotBlank()) add("Замечание пользователя: ${feedback.take(1000)}")
                if (choice.second.isNotBlank()) add("Инструкция: ${choice.second.take(1000)}")
                addAll(issues)
            }
            if (old.isNotBlank() || issues.isNotEmpty()) {
                var repairAttempt = 0
                while (repairAttempt < MAX_REPAIR_ATTEMPTS) {
                    repairAttempt++
                    attempts++
                    val repaired = repairFile(spec, file, content, userIssues, safePath, context)
                        ?: break
                    if (repaired == content) break
                    content = repaired
                    changed = true
                    issues = ProjectChecker.check(file.path, content).issues
                    if (issues.isEmpty()) break
                }
            }
            if (changed && fileManager.writeFile(absRelative, content)) {
                repairedFiles += file.path
            }
            state = updateFileState(
                state,
                file.path,
                if (issues.isEmpty()) ProjectFileStatus.REPAIRED else ProjectFileStatus.FAILED,
                attempts,
                issues
            )
            saveState(safePath, state)
        }

        val checks = spec.files.mapNotNull { file ->
            val content = fileManager.readFile("$safePath/${file.path}") ?: return@mapNotNull null
            ProjectChecker.check(file.path, content)
        }
        val integrity = integrityIssues(safePath, spec)
        val acceptance = reviewAcceptance(spec, safePath, checks, context)
        val checkIssues = checks.filterNot { it.ok }.flatMap { check ->
            check.issues.map { "${check.path}: $it" }
        }
        val accepted = acceptance.first && checks.all { it.ok } && integrity.isEmpty() &&
            spec.files.all { fileManager.readFile("$safePath/${it.path}")?.isNotBlank() == true }
        val acceptanceIssues = (acceptance.second + checkIssues + integrity).distinct()
        state = state.copy(
            status = if (accepted) "COMPLETED" else "REVIEW",
            accepted = accepted,
            acceptanceIssues = acceptanceIssues,
            runtimeVerified = false,
            updatedAt = System.currentTimeMillis()
        )
        saveState(safePath, state)
        sessionStore.setActive(safePath, spec.displayName(), chatId)

        val summary = buildString {
            appendLine("Проект обновлён: $safePath")
            appendLine("Замечание: ${feedback.take(500)}")
            appendLine("Изменённые файлы: ${repairedFiles.joinToString(", ").ifBlank { "нет" }}")
            val failedFiles = state.files.filter { it.status == ProjectFileStatus.FAILED.name }
            if (failedFiles.isNotEmpty()) {
                appendLine("Не удалось обновить файлы:")
                failedFiles.forEach { record ->
                    appendLine("- ${record.path}: ${record.issues.joinToString("; ").ifBlank { "нет результата от модели" }}")
                }
            }
            if (acceptanceIssues.isNotEmpty()) {
                appendLine("Остались замечания:")
                acceptanceIssues.take(8).forEach { appendLine("- $it") }
            }
            appendLine("Проверка: статическая; выполнение кода не производилось.")
            append("Статус: ${if (accepted) "принят" else "требует доработки"}.")
        }
        return ProjectBuildResult(
            projectPath = safePath,
            spec = spec,
            writtenFiles = repairedFiles,
            checks = checks,
            accepted = accepted,
            acceptanceIssues = acceptanceIssues,
            summary = summary,
            error = if (repairedFiles.isEmpty()) "no files repaired" else null
        )
    }

    private suspend fun selectFilesToFix(
        spec: ProjectSpec,
        projectDir: String,
        feedback: String,
        context: String
    ): List<Pair<String, String>> {
        val prompt = buildString {
            appendLine("Пользователь просит исправить/доработать существующий проект.")
            appendLine("Цель проекта: ${spec.displayName()}")
            appendLine("Стек: ${spec.stack}")
            appendLine("Файлы проекта:")
            for (file in spec.files) {
                val content = fileManager.readFile("$projectDir/${file.path}").orEmpty()
                appendLine("--- ${file.path} (${file.description.take(120)}) ---")
                appendLine(content.take(600))
                appendLine()
            }
            appendLine("Замечание пользователя: $feedback")
            if (context.isNotBlank()) appendLine("Контекст: ${context.take(1500)}")
            appendLine()
            appendLine("Верни JSON: {\"files\":[{\"path\":\"...\",\"instruction\":\"что изменить\"}]}")
            appendLine("Выбери только файлы, которые действительно нужно менять.")
        }
        val result = gateway.runCloud(
            prompt = prompt,
            systemPrompt = "Return only valid JSON for project repair selection.",
            maxTokens = 1024
        )
        val json = result.getOrNull()?.let { extractJson(it) }
        val selected = mutableListOf<Pair<String, String>>()
        json?.optJSONArray("files")?.let { array ->
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val path = item.optString("path")
                if (spec.files.any { it.path == path }) {
                    selected += path to item.optString("instruction")
                }
            }
        }
        if (selected.isNotEmpty()) {
            val selectedPaths = selected.map { it.first }.toSet()
            val missing = spec.files.filter { file ->
                file.path !in selectedPaths &&
                    fileManager.readFile("$projectDir/${file.path}").isNullOrBlank()
            }.map { it.path to "Файл отсутствует — создай его заново с учётом проекта." }
            return selected + missing
        }
        // Если manager не выбрал файлы — безопасный fallback: все файлы.
        return spec.files.map { it.path to feedback }
    }

    /**
     * Детерминированная проверка связности проекта: ссылки на локальные файлы,
     * DOM-id в JS, пустой body, наличие всех файлов спецификации.
     */
    private fun integrityIssues(projectDir: String, spec: ProjectSpec): List<String> {
        val contents = spec.files.mapNotNull { file ->
            fileManager.readFile("$projectDir/${file.path}")?.let { file.path to it }
        }.toMap()
        return ProjectIntegrityChecker.check(spec, contents)
            .map { "${it.path}: ${it.message}" }
    }

    private fun resolveProjectDir(spec: ProjectSpec): String {
        val base = "$PROJECTS_DIR/${ProjectPathPolicy.projectSlug(spec.displayName())}"
        val existingJson = fileManager.readFile("$base/project.json")
        if (existingJson == null) return base
        val existing = runCatching {
            gson.fromJson(existingJson, ProjectState::class.java)
        }.getOrNull()
        if (existing != null &&
            existing.spec.displayName().trim().equals(spec.displayName().trim(), ignoreCase = true)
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
            existing.spec.displayName().trim().equals(spec.displayName().trim(), ignoreCase = true)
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
    ): FileGeneration {
        val dependencies = dependencyContext(file, projectDir)
        val prompt = buildFilePrompt(spec, file, dependencies, context)
        val compactPrompt = buildCompactFilePrompt(spec, file, dependencies, context)
        val tokenBudgets = fileTokenBudgets(file)
        var lastError: String? = null
        for (attempt in 1..MAX_FILE_ATTEMPTS) {
            val attemptPrompt = when (attempt) {
                1 -> prompt
                2 -> compactPrompt
                else -> "$compactPrompt\n\nСделай компактную, но полностью рабочую версию. " +
                    "Не добавляй длинных комментариев и украшательств."
            }
            val maxTokens = tokenBudgets[attempt - 1]
            val result = gateway.runCloud(
                prompt = attemptPrompt,
                systemPrompt = "Return only the complete content of the requested file. No markdown fences.",
                maxTokens = maxTokens,
                thinkingEnabledOverride = false
            )
            val text = stripFences(result.getOrNull().orEmpty())
            if (text.isNotBlank()) return FileGeneration(attempt, text, null)
            lastError = result.exceptionOrNull()?.message ?: "пустой ответ модели"
            println(
                "[project] file ${file.path}, attempt $attempt (maxTokens=$maxTokens): $lastError"
            )
            if (attempt < MAX_FILE_ATTEMPTS) {
                delay(if (attempt == 1) 2_000L else 5_000L)
            }
        }
        return FileGeneration(MAX_FILE_ATTEMPTS, null, lastError)
    }

    /**
     * Бюджет вывода на один файл. Берём из настроек провайдера
     * (`modelMaxOutput`), но ограничиваем 128K, чтобы не запрашивать
     * 384K на CSS. Если настройка не задана — 8K.
     */
    private suspend fun fileTokenBudgets(file: ProjectFileSpec): List<Int> {
        val configured = gateway.cloudSettings()?.modelMaxOutput?.takeIf { it > 0 } ?: 8192
        val heavy = file.path.substringAfterLast('.', "").lowercase() in setOf(
            "html", "htm", "js", "mjs", "ts", "tsx", "py", "kt", "java"
        )
        val cap = if (heavy) 131_072 else 16_384
        val primary = configured.coerceIn(4096, cap)
        return listOf(
            primary,
            (primary / 4).coerceAtLeast(4096),
            minOf(8192, primary)
        )
    }

    private fun buildCompactFilePrompt(
        spec: ProjectSpec,
        file: ProjectFileSpec,
        dependencies: String,
        context: String
    ): String = buildString {
        appendLine("Проект: ${spec.displayName()}")
        appendLine("Стек: ${spec.stack}")
        appendLine("Файл: ${file.path}")
        appendLine("Роль: ${file.role}")
        appendLine("Что должно быть: ${file.description}")
        if (dependencies.isNotBlank()) {
            appendLine()
            appendLine("Уже готовые файлы (фрагменты):")
            appendLine(dependencies.take(MAX_DEPENDENCY_CHARS))
        }
        if (context.isNotBlank()) {
            appendLine()
            appendLine("Контекст: ${context.take(1200)}")
        }
        appendLine()
        appendLine("Верни ТОЛЬКО полное содержимое файла ${file.path}.")
        appendLine("Без markdown, без пояснений, без заглушек. Код должен быть готов к запуску.")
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
            appendLine("Цель проекта: ${spec.displayName()}")
            appendLine("Стек: ${spec.stack}")
            appendLine("Файл: ${file.path}")
            appendLine("Задача файла: ${file.description}")
            appendLine()
            appendLine("Текущее содержимое:")
            appendLine(content.take(12000))
            appendLine()
            appendLine("Другие файлы проекта (для совместимости):")
            spec.files.filter { it.path != file.path }.forEach {
                appendLine("- ${it.path}: ${it.description.take(120)}")
            }
            val deps = dependencyContext(file, projectDir)
            if (deps.isNotBlank()) {
                appendLine()
                appendLine(deps.take(MAX_DEPENDENCY_CHARS))
            }
            appendLine()
            appendLine("Фрагменты остальных файлов (согласуй классы, id и вызовы):")
            var snippetChars = 0
            for (other in spec.files.filter { it.path != file.path }) {
                if (snippetChars >= 7_000) break
                val otherContent = fileManager.readFile("$projectDir/${other.path}") ?: continue
                val part = otherContent.take(2_000)
                appendLine("--- ${other.path} ---")
                appendLine(part)
                snippetChars += part.length
            }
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
            maxTokens = fileTokenBudgets(file).first(),
            thinkingEnabledOverride = false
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
        appendLine("Цель: ${spec.displayName()}")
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
            appendLine("Цель: ${spec.displayName()}")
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
        issues: List<String>,
        state: ProjectState
    ): String = buildString {
        appendLine(if (accepted) "Проект создан: $projectDir" else "Проект создан частично: $projectDir")
        appendLine("Стек: ${spec.stack.ifBlank { "не указан" }}")
        appendLine("Файлы: ${written.joinToString(", ").ifBlank { "нет" }}")
        val failedFiles = state.files.filter { it.status == ProjectFileStatus.FAILED.name }
        if (failedFiles.isNotEmpty()) {
            appendLine("Не удалось создать файлы:")
            failedFiles.forEach { record ->
                appendLine("- ${record.path}: ${record.issues.joinToString("; ").ifBlank { "нет результата от модели" }}")
            }
        }
        val failedChecks = checks.filter { !it.ok }
        if (failedChecks.isNotEmpty()) {
            appendLine("Проверки с замечаниями:")
            failedChecks.forEach { appendLine("- ${it.path}: ${it.issues.joinToString("; ")}") }
        }
        if (issues.isNotEmpty()) {
            appendLine("Приёмка:")
            issues.forEach { appendLine("- $it") }
        }
        appendLine("Проверка: статическая (файлы, синтаксис, связи); выполнение кода не производилось.")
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
