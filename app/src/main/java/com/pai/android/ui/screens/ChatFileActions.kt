package com.pai.android.ui.screens

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/** Находит пути/имена файлов, упомянутые в ответе агента (в бэктиках, с расширением). */
private val AGENT_FILE_PATH_REGEX = Regex("`([^`]+)`")

/**
 * Пути, которые агент печатает без бэктиков: «📄 /storage/.../audio/x.m4a»,
 * «Заметки сохранены: /storage/.../meeting.md». Разрешаем пробелы в имени.
 */
private val AGENT_PLAIN_PATH_REGEX = Regex(
    """((?:/storage/emulated/\d+/Android/data/[^/\s]+/files/workspace|/data/(?:user/\d+/|data/)[^/\s]+/files/workspace|workspace)/[^\n`<>"']*?\.(?:m4a|mp3|wav|ogg|aac|flac|md|txt|pdf|docx|xlsx|pptx|csv|json|html|htm|zip|png|jpe?g|webp))""",
    RegexOption.IGNORE_CASE
)

internal fun extractAgentFilePaths(text: String): List<String> {
    val candidates = mutableListOf<String>()
    AGENT_FILE_PATH_REGEX.findAll(text).forEach {
        candidates += it.groupValues[1].trim()
    }
    AGENT_PLAIN_PATH_REGEX.findAll(text).forEach {
        candidates += it.groupValues[1].trim().trimEnd('.', ',', ';', ')')
    }
    return candidates
        .filter { cand ->
            !cand.contains("://") &&
                !cand.startsWith("http") &&
                !cand.contains('{') && !cand.contains('(') &&
                cand.substringAfterLast('.', "").length in 1..6
        }
        .distinct()
        .toList()
}

private fun workspaceRoot(context: Context): File {
    val external = context.getExternalFilesDir(null)
    return if (external != null) File(external, "workspace") else File(context.filesDir, "workspace")
}

/** Находит файл в workspace: абсолютный путь, относительный путь или поиск по имени. */
internal fun resolveAgentFile(context: Context, relativePath: String): File? {
    com.pai.android.data.util.LocalFileResolver.resolve(context, relativePath)
        ?.takeIf { it.isFile }
        ?.let { return it }
    val root = workspaceRoot(context)
    val direct = File(root, relativePath)
    if (direct.exists() && direct.isFile) return direct
    val name = relativePath.substringAfterLast('/')
    if (name.isBlank()) return null
    return root.walkTopDown()
        .firstOrNull { it.isFile && it.name.equals(name, ignoreCase = true) }
}

/** Открывает файл из workspace во внешнем приложении (или сообщает, если не нашлось). */
internal fun openAgentWorkspaceFile(context: Context, relativePath: String) {
    val file = resolveAgentFile(context, relativePath)
    if (file == null) {
        Toast.makeText(context, "Файл не найден: " + relativePath, Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeForName(file.name))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (intent.resolveActivity(context.packageManager) != null) {
            context.startActivity(intent)
        } else {
            Toast.makeText(context, "Нет приложения для этого типа файла", Toast.LENGTH_SHORT).show()
        }
    } catch (e: Exception) {
        Toast.makeText(context, "Не удалось открыть: " + (e.message ?: "?"), Toast.LENGTH_SHORT).show()
    }
}

private fun mimeForName(name: String): String =
    when (name.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "text/html"
        "md" -> "text/markdown"
        "txt", "json", "xml", "csv", "log", "py", "kt", "js", "css" -> "text/plain"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "pdf" -> "application/pdf"
        "m4a" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "ogg", "opus" -> "audio/ogg"
        "aac" -> "audio/aac"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "zip" -> "application/zip"
        else -> "*/*"
    }