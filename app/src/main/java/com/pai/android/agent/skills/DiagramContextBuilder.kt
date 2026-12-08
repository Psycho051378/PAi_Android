package com.pai.android.agent.skills

import com.pai.android.agent.FileManager

/**
 * Собирает компактный контекст workspace для генерации диаграммы проекта.
 *
 * Без него модель рисует «примерную» архитектуру по названию. Здесь — дерево
 * файлов и ключевые манифесты, чтобы схема опиралась на реальные модули.
 * Контекст ограничен по размеру и не содержит содержимого произвольных файлов.
 */
class DiagramContextBuilder(private val fileManager: FileManager) {

    private val projectWords = listOf(
        "проект", "project", "архитектур", "architecture", "codebase", "repo",
        "workspace", "исходник", "модул", "сервис", "приложен", "компонент"
    )

    private val ignoredDirs = setOf(
        ".git", ".gradle", "build", "node_modules", "dist", "out", "target",
        "__pycache__", ".idea", ".vscode", "venv", ".venv"
    )

    private val keyFiles = listOf(
        "README.md", "build.gradle.kts", "settings.gradle.kts", "app/build.gradle.kts",
        "package.json", "pyproject.toml", "requirements.txt", "Cargo.toml", "go.mod",
        "docker-compose.yml", "Dockerfile"
    )

    fun build(description: String, explicitPath: String?): String {
        val root = explicitPath?.trim()?.trim('/')?.takeIf { it.isNotBlank() }
        val lower = description.lowercase()
        val wantsProject = root != null || projectWords.any { lower.contains(it) }
        if (!wantsProject) return ""

        val rootInfo = root?.let { fileManager.getFileInfo(it) }
        if (rootInfo != null && !rootInfo.isDirectory) {
            return fileManager.readFile(rootInfo.path)
                ?.take(6000)
                ?.let { "FILE ${rootInfo.path}:\n$it" }
                .orEmpty()
        }

        val files = fileManager.listFiles(root.orEmpty(), recursive = true)
            .filterNot { file ->
                file.path.split('/', '\\').any { part -> part in ignoredDirs }
            }
            .take(250)
        if (files.isEmpty()) return ""

        val builder = StringBuilder("WORKSPACE ${root?.ifBlank { "." } ?: "."}:\n")
        files.take(140).forEach { file ->
            builder.append(if (file.isDirectory) "dir  " else "file ")
                .append(file.path)
            if (!file.isDirectory) builder.append(" (").append(file.sizeFormatted).append(')')
            builder.append('\n')
        }

        for (name in keyFiles) {
            val path = listOfNotNull(root, name).joinToString("/")
            val content = fileManager.readFile(path) ?: continue
            if (content.isBlank()) continue
            builder.append("\n--- $path ---\n")
                .append(content.take(1400))
                .append('\n')
            if (builder.length >= 6500) break
        }
        return builder.toString().take(7000)
    }
}
