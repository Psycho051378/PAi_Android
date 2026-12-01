package com.pai.android.agent.project

import com.google.gson.Gson
import com.pai.android.agent.FileManager
import com.pai.android.agent.runtime.HybridModelGateway
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Проверка поведения проекта. Сейчас реальный запуск поддержан для Python
 * (Chaquopy); для веба/JVM доступна только статическая проверка.
 *
 * Python-тест генерирует manager-модель, затем он исполняется в процессе
 * приложения. Вызов этого координатора разрешён только через подтверждённый
 * шаг project_test (политика CRITICAL).
 */
@Singleton
class ProjectTestCoordinator @Inject constructor(
    private val gateway: HybridModelGateway,
    private val fileManager: FileManager,
    private val sessionStore: ProjectSessionStore,
    private val pythonRunner: PythonProjectRunner
) {

    private val gson = Gson()

    suspend fun test(projectPath: String?, context: String = ""): ProjectTestResult? {
        val requested = projectPath ?: sessionStore.current()?.path ?: return null
        val safePath = ProjectPathPolicy.safeRelativePath(requested) ?: return null
        if (!safePath.startsWith("projects/")) return null
        val stateJson = fileManager.readFile("$safePath/project.json") ?: return null
        val state = runCatching {
            gson.fromJson(stateJson, ProjectState::class.java)
        }.getOrNull() ?: return null
        val spec = state.spec
        if (spec.files.isEmpty()) return null

        val contents = spec.files.mapNotNull { file ->
            fileManager.readFile("$safePath/${file.path}")?.let { file.path to it }
        }.toMap()
        val language = detectLanguage(contents)
        if (language != "python") {
            return ProjectTestResult(
                projectPath = safePath,
                language = language,
                supported = false,
                verified = false,
                summary = "Runtime-проверка для языка '$language' на устройстве недоступна. " +
                    "Проект проверен статически; запуск кода не выполнялся."
            )
        }

        val testCode = generatePythonTest(spec, contents, context)
        if (testCode.isNullOrBlank()) {
            return ProjectTestResult(
                projectPath = safePath,
                language = language,
                supported = true,
                verified = false,
                summary = "Не удалось сгенерировать Python-тест. Runtime-проверка не выполнена.",
                error = "no test code"
            )
        }

        val testsDir = "$safePath/.pai_tests"
        fileManager.createDirectory(testsDir)
        val testRelative = "$testsDir/test_project.py"
        if (!fileManager.writeFile(testRelative, testCode)) {
            return ProjectTestResult(
                projectPath = safePath,
                language = language,
                supported = true,
                verified = false,
                summary = "Не удалось записать Python-тест.",
                error = "cannot write test"
            )
        }

        val projectDir = File(fileManager.workspaceRoot, safePath)
        val testFile = File(fileManager.workspaceRoot, testRelative)
        val outcome = pythonRunner.run(projectDir, testFile)
        runCatching { testFile.delete() }
        runCatching { File(projectDir, ".pai_tests").delete() }

        val issues = if (outcome.verified) {
            emptyList()
        } else {
            listOf("Python-тест не прошёл: " + (outcome.error ?: "без вывода"))
        }
        val updated = state.copy(
            accepted = state.accepted && outcome.verified,
            runtimeVerified = outcome.verified,
            status = if (state.accepted && outcome.verified) "COMPLETED" else "REVIEW",
            acceptanceIssues = if (outcome.verified) {
                state.acceptanceIssues
            } else {
                (state.acceptanceIssues + issues).distinct()
            },
            updatedAt = System.currentTimeMillis()
        )
        fileManager.writeFile("$safePath/project.json", gson.toJson(updated))

        val summary = buildString {
            appendLine("Запуск Python-тестов: ${if (outcome.verified) "успешно" else "ошибка"}")
            if (outcome.output.isNotBlank()) {
                appendLine("Вывод:")
                appendLine(outcome.output.take(4000))
            }
            outcome.error?.takeIf { it.isNotBlank() }?.let {
                appendLine("Ошибка: ${it.take(1000)}")
            }
            append("Проект: $safePath")
        }
        return ProjectTestResult(
            projectPath = safePath,
            language = language,
            supported = true,
            verified = outcome.verified,
            summary = summary,
            output = outcome.output,
            error = outcome.error
        )
    }

    private suspend fun generatePythonTest(
        spec: ProjectSpec,
        contents: Map<String, String>,
        context: String
    ): String? {
        val files = buildString {
            var used = 0
            for ((path, content) in contents) {
                if (used >= 24_000) break
                val part = content.take(4000)
                appendLine("--- $path ---")
                appendLine(part)
                appendLine()
                used += part.length
            }
        }
        val prompt = buildString {
            appendLine("Ты пишешь самопроверку для Python-проекта.")
            appendLine("Цель: ${spec.displayName()}")
            appendLine("Тест будет запущен один раз в Chaquopy с каталогом проекта в sys.path.")
            appendLine("Правила:")
            appendLine("- верни ОДИН Python-скрипт без markdown;")
            appendLine("- не используй input(), сеть, GUI, бесконечные циклы и внешние зависимости;")
            appendLine("- проверяй реальное поведение через assert, а не только наличие файлов;")
            appendLine("- если проект — игра с main-loop, тестируй чистые функции/логику, не запускай игровой цикл;")
            appendLine("- при успехе скрипт завершается без исключения.")
            appendLine()
            appendLine("Файлы проекта:")
            appendLine(files)
            if (context.isNotBlank()) {
                appendLine("Контекст: ${context.take(1000)}")
            }
        }
        val result = gateway.runCloud(
            prompt = prompt,
            systemPrompt = "Return only a complete Python test script. No markdown.",
            maxTokens = 8192,
            thinkingEnabledOverride = false
        )
        return result.getOrNull()?.let { stripFences(it) }?.takeIf { it.isNotBlank() }
    }

    private fun detectLanguage(contents: Map<String, String>): String {
        if (contents.keys.any { it.lowercase().endsWith(".py") }) return "python"
        if (contents.keys.any {
                it.lowercase().endsWith(".html") || it.lowercase().endsWith(".htm")
            }
        ) return "web"
        if (contents.keys.any {
                it.lowercase().endsWith(".kt") || it.lowercase().endsWith(".java")
            }
        ) return "jvm"
        return "other"
    }

    private fun stripFences(text: String): String {
        val trimmed = text.trim()
        val blocks = Regex(
            "```(?:python|py)?\\s*\\n?(.*?)\\n?```",
            RegexOption.DOT_MATCHES_ALL
        ).findAll(trimmed).map { it.groupValues[1].trim() }.filter { it.isNotBlank() }.toList()
        return if (blocks.isNotEmpty()) blocks.maxByOrNull { it.length } ?: trimmed else trimmed
    }
}
