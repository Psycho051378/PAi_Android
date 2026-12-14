package com.pai.android.agent.rag

import com.pai.android.agent.Intent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.data.repository.RagRepository
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Поиск по локально проиндексированным документам и заметкам.
 * Не отправляет содержимое документов никуда: индекс и ранжирование локальные.
 */
@Singleton
class RagSkill @Inject constructor(
    private val repository: RagRepository,
    private val indexer: RagIndexer
) : Skill {

    override val name: String = "rag"

    override val description: String =
        "Поиск по проиндексированным документам и заметкам (RAG). " +
            "Поддерживаются текст, PDF, DOCX и XLSX. " +
            "Команды: rag_search — найти фрагменты; rag_index_file — проиндексировать файл из workspace; " +
            "rag_index_folder — проиндексировать папку; rag_index_memory — проиндексировать память и дневник; " +
            "rag_list / rag_status — список и статистика; rag_remove / rag_clear — удалить из индекса."

    override fun getToolSchema(): String = """
{
  "type": "object",
  "properties": {
    "command": {
      "type": "string",
      "enum": [
        "rag_search", "rag_index_file", "rag_index_folder", "rag_index_memory",
        "rag_list", "rag_status", "rag_remove", "rag_clear"
      ],
      "description": "Действие с локальным индексом документов"
    },
    "query": {
      "type": "string",
      "description": "Поисковый запрос для rag_search"
    },
    "path": {
      "type": "string",
      "description": "Путь внутри workspace для rag_index_file / rag_index_folder; по умолчанию documents"
    },
    "recursive": {
      "type": "boolean",
      "description": "Обходить папку рекурсивно (rag_index_folder)"
    },
    "max_files": {
      "type": "integer",
      "description": "Максимум файлов за один проход (rag_index_folder)"
    },
    "id": {
      "type": "string",
      "description": "ID документа для rag_remove"
    },
    "title": {
      "type": "string",
      "description": "Название документа для rag_remove, если нет id"
    },
    "limit": {
      "type": "integer",
      "description": "Количество фрагментов для rag_search (по умолчанию 5)"
    }
  },
  "required": ["command"]
}
""".trimIndent()

    override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean {
        val command = (params["command"] as? String)?.lowercase(Locale.ROOT)
        if (command != null && command in COMMANDS) return true
        val lower = query.lowercase(Locale.ROOT)
        return Regex("\\brag\\b").containsMatchIn(lower) ||
            lower.contains("проиндексируй") ||
            lower.contains("индекс документ") ||
            lower.contains("поиск по документам") ||
            lower.contains("в заметках")
    }

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val command = normalizeCommand((params["command"] as? String).orEmpty())
        return when (command) {
            "rag_search" -> search(params)
            "rag_index_file" -> indexFile(params)
            "rag_index_folder" -> indexFolder(params)
            "rag_index_memory" -> indexMemory()
            "rag_list", "rag_status" -> listDocuments(statusOnly = command == "rag_status")
            "rag_remove" -> remove(params)
            "rag_clear" -> clear()
            else -> SkillResult.Error(
                "Неизвестная команда RAG: ${command.ifBlank { "(пусто)" }}"
            )
        }
    }

    private suspend fun search(params: Map<String, Any>): SkillResult {
        val query = listOf("query", "q", "text")
            .firstNotNullOfOrNull { key ->
                params[key]?.toString()?.trim()?.takeIf { it.isNotBlank() }
            }
            .orEmpty()
        if (query.isBlank()) return SkillResult.Error("Для rag_search нужен query")
        val limit = (params["limit"] as? Number)?.toInt()?.coerceIn(1, 12) ?: 5
        val hits = repository.search(query, limit)
        if (hits.isEmpty()) {
            val docs = repository.documents()
            val hint = if (docs.isEmpty()) {
                "Индекс пуст. Проиндексируй документы: rag_index_folder или rag_index_memory."
            } else {
                "В индексе ${docs.size} документ(ов), но совпадений нет. Попробуй другие слова."
            }
            return SkillResult.Success("По запросу «$query» ничего не найдено. $hint")
        }
        val text = buildString {
            appendLine("📚 Найдено фрагментов: ${hits.size}")
            hits.forEachIndexed { index, hit ->
                appendLine()
                val location = hit.location?.let { " · $it" }.orEmpty()
                appendLine(
                    "[${index + 1}] ${hit.documentTitle}$location · фрагмент ${hit.chunkIndex + 1} · " +
                        "релевантность ${"%.2f".format(hit.score)}"
                )
                appendLine(hit.text.take(1000).trim())
            }
        }.trimEnd()
        return SkillResult.Success(
            message = text,
            data = mapOf(
                "results" to hits.map {
                    mapOf(
                        "document_id" to it.documentId,
                        "title" to it.documentTitle,
                        "chunk" to it.chunkIndex,
                        "location" to (it.location ?: ""),
                        "score" to it.score,
                        "text" to it.text
                    )
                },
                "goal_achieved" to true
            ),
            responseType = ResponseType.RICH_TEXT
        )
    }

    private suspend fun indexFile(params: Map<String, Any>): SkillResult {
        val path = params["path"]?.toString()?.trim().orEmpty()
        if (path.isBlank()) return SkillResult.Error("Для rag_index_file нужен path")
        val result = indexer.indexFile(path)
        return if (result.success) {
            SkillResult.Success(
                "✅ Проиндексировано: ${result.document?.title}, фрагментов: ${result.chunks}"
            )
        } else {
            SkillResult.Error(result.error ?: "Не удалось проиндексировать файл")
        }
    }

    private suspend fun indexFolder(params: Map<String, Any>): SkillResult {
        val path = params["path"]?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: "documents"
        val recursive = params["recursive"] as? Boolean ?: true
        val maxFiles = (params["max_files"] as? Number)?.toInt() ?: 50
        val result = indexer.indexFolder(path, recursive, maxFiles)
        if (result.indexed == 0) {
            return SkillResult.Error(
                result.errors.firstOrNull() ?: "Не найдено файлов для индексации в $path"
            )
        }
        val errors = if (result.errors.isEmpty()) {
            ""
        } else {
            "\nОшибки: ${result.errors.joinToString("; ")}"
        }
        return SkillResult.Success(
            "✅ Проиндексировано файлов: ${result.indexed}, фрагментов: ${result.chunks}. " +
                "Пропущено: ${result.skipped}.$errors"
        )
    }

    private suspend fun indexMemory(): SkillResult {
        val result = indexer.indexMemory()
        return if (result.success) {
            SkillResult.Success(
                "✅ Память и заметки проиндексированы: фрагментов ${result.chunks}"
            )
        } else {
            SkillResult.Error(result.error ?: "Не удалось проиндексировать память")
        }
    }

    private suspend fun listDocuments(statusOnly: Boolean): SkillResult {
        val (docCount, chunkCount) = repository.stats()
        val docs = repository.documents()
        if (docs.isEmpty()) {
            return SkillResult.Success(
                "Индекс пуст. Добавь файлы в workspace/documents и вызови rag_index_folder, " +
                    "или проиндексируй память командой rag_index_memory."
            )
        }
        val text = buildString {
            appendLine("📚 Документов: $docCount, фрагментов: $chunkCount")
            if (!statusOnly) {
                docs.forEach { doc ->
                    appendLine("• ${doc.title} — ${doc.chunkCount} фрагм., ${doc.kind}")
                }
            }
        }.trimEnd()
        return SkillResult.Success(text)
    }

    private suspend fun remove(params: Map<String, Any>): SkillResult {
        val id = params["id"]?.toString()?.trim().orEmpty()
        if (id.isNotBlank()) {
            val doc = repository.documents().firstOrNull { it.id == id }
                ?: return SkillResult.Error("Документ с id $id не найден")
            repository.deleteDocument(id)
            return SkillResult.Success("🗑 Удалён из индекса: ${doc.title}")
        }
        val title = params["title"]?.toString()?.trim().orEmpty()
        if (title.isBlank()) return SkillResult.Error("Для rag_remove нужен id или title")
        val docs = repository.documentsByTitle(title, limit = 5)
        if (docs.isEmpty()) return SkillResult.Error("Документ «$title» не найден")
        docs.forEach { repository.deleteDocument(it.id) }
        return SkillResult.Success("🗑 Удалено документов: ${docs.size}")
    }

    private suspend fun clear(): SkillResult {
        val (docs, _) = repository.stats()
        repository.clear()
        return SkillResult.Success("🗑 Индекс очищен (удалено документов: $docs)")
    }

    private fun normalizeCommand(raw: String): String = when (raw.trim().lowercase(Locale.ROOT)) {
        "", "search", "find", "rag_search", "поиск" -> "rag_search"
        "index_file", "rag_index_file" -> "rag_index_file"
        "index_folder", "rag_index_folder" -> "rag_index_folder"
        "index_memory", "rag_index_memory" -> "rag_index_memory"
        "list", "rag_list" -> "rag_list"
        "status", "rag_status" -> "rag_status"
        "remove", "delete", "rag_remove" -> "rag_remove"
        "clear", "rag_clear" -> "rag_clear"
        else -> raw.trim().lowercase(Locale.ROOT)
    }

    private companion object {
        val COMMANDS = setOf(
            "rag_search", "rag_index_file", "rag_index_folder", "rag_index_memory",
            "rag_list", "rag_status", "rag_remove", "rag_clear",
            "search", "find", "index_file", "index_folder", "index_memory",
            "list", "status", "remove", "delete", "clear"
        )
    }
}
