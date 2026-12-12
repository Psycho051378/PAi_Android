package com.pai.android.agent.delegate

import java.util.UUID

enum class DelegateJobStatus {
    RUNNING,
    COMPLETED,
    PARTIAL,
    FAILED,
    CANCELLED,
    INTERRUPTED
}

enum class DelegateTaskStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    ERROR,
    CANCELLED
}

data class DelegateTaskState(
    val index: Int,
    val task: String,
    val status: DelegateTaskStatus = DelegateTaskStatus.PENDING,
    val answer: String = "",
    val error: String = "",
    val artifacts: List<String> = emptyList(),
    val startedAt: Long = 0L,
    val finishedAt: Long = 0L
)

data class DelegateJobSnapshot(
    val id: String,
    val name: String,
    val goal: String,
    val status: DelegateJobStatus = DelegateJobStatus.RUNNING,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val tasks: List<DelegateTaskState> = emptyList(),
    val error: String = "",
    /** Контекст и allowlist нужны, чтобы продолжить job после смерти процесса. */
    val sharedContext: String = "",
    val allowedTools: List<String> = emptyList(),
    val allowedSkills: List<String> = emptyList(),
    val maxSteps: Int = 12,
    val timeoutMinutes: Int = 5,
    val parallel: Boolean = true
) {
    val succeeded: Int get() = tasks.count { it.status == DelegateTaskStatus.COMPLETED }

    val isTerminal: Boolean
        get() = status in setOf(
            DelegateJobStatus.COMPLETED,
            DelegateJobStatus.PARTIAL,
            DelegateJobStatus.FAILED,
            DelegateJobStatus.CANCELLED
        )
}

object DelegateJobIds {
    fun newId(): String = UUID.randomUUID().toString().take(8)
}

/**
 * Артефакты суб-агента: файлы, которые он явно назвал строками
 * `ARTIFACT: <path>` (или 📄-строками). Ничего не угадываем из прозы.
 */
object DelegateArtifacts {
    private val marker = Regex("(?im)^\\s*(?:ARTIFACT|ФАЙЛ)\\s*:\\s*(.+?)\\s*$")
    private val fileLine = Regex("(?m)^\\s*📄\\s*(.+?)\\s*$")

    fun extract(answer: String): List<String> {
        if (answer.isBlank()) return emptyList()
        val found = mutableListOf<String>()
        for (regex in listOf(marker, fileLine)) {
            regex.findAll(answer).forEach { match ->
                val path = clean(match.groupValues[1])
                if (looksLikePath(path) && path !in found) found.add(path)
            }
        }
        return found.take(20)
    }

    private fun clean(raw: String): String =
        raw.substringBefore(" — ")
            .substringBefore(" - ")
            .trim()
            .trim('`', '"', '\'', '*', ' ')
            .trimEnd(',', ';', '.', ')', ']')

    private fun looksLikePath(value: String): Boolean {
        if (value.isBlank() || value.length > 300) return false
        if (value.contains(' ') && !value.contains('/') && !value.contains('\\')) return false
        val extension = value.substringAfterLast('.', "")
        return (value.contains('/') || value.contains('\\')) && extension.length in 1..8
    }
}
