package com.pai.android.agent.runtime

/**
 * Приводит «человеческие» имена команд из LLM-плана к каноническим командам
 * навыков. Нужен, чтобы hybrid/regular planner мог написать `read` или
 * `search`, а исполнитель не падал на «неизвестной команде».
 */
object ToolCommandAliases {

    private val fileSystemAliases = mapOf(
        "read" to "read_file",
        "open" to "read_file",
        "cat" to "read_file",
        "list" to "list_files",
        "ls" to "list_files",
        "find" to "list_files",
        "search" to "list_files",
        "dir" to "list_files",
        "write" to "write_file",
        "save" to "write_file",
        "create_file" to "write_file",
        "append" to "append_file",
        "add" to "append_file",
        "mkdir" to "create_folder",
        "make_dir" to "create_folder",
        "remove" to "delete",
        "rm" to "delete",
        "delete_file" to "delete",
        "mv" to "move",
        "move_file" to "move",
        "rename_file" to "rename",
        "change_extension" to "rename",
        "cp" to "copy",
        "copy_file" to "copy",
        "stat" to "get_file_info",
        "info" to "get_file_info",
        "edit" to "edit_file",
        "format" to "format_file"
    )

    private val memoryAliases = mapOf(
        "search" to "search_facts",
        "find" to "search_facts",
        "recall" to "search_facts",
        "query" to "search_facts",
        "save" to "save_fact",
        "remember" to "save_fact",
        "store" to "save_fact",
        "add" to "save_fact",
        "update" to "update_fact",
        "edit" to "update_fact",
        "forget" to "delete_fact",
        "delete" to "delete_fact",
        "remove" to "delete_fact",
        "get" to "get_fact",
        "lookup" to "get_fact",
        "explain" to "explain_fact",
        "provenance" to "explain_fact",
        "history" to "history_fact",
        "versions" to "history_fact",
        "restore" to "restore_fact"
    )

    fun normalize(skill: String, params: Map<String, Any>): Map<String, Any> {
        val base = skill.trim().lowercase().removePrefix("tool_")
        val command = params["command"]?.toString()?.trim()?.lowercase() ?: return params
        val canonical = when (base) {
            "file_system" -> fileSystemAliases[command]
            "memory" -> memoryAliases[command]
            else -> null
        }
        var result = if (canonical != null) params + ("command" to canonical) else params
        val effective = (result["command"] as? String)?.lowercase() ?: return result
        when (base) {
            "file_system" -> result = normalizeFileParams(effective, result)
            "memory" -> result = normalizeMemoryParams(effective, result)
        }
        return result
    }

    private fun normalizeFileParams(command: String, params: Map<String, Any>): Map<String, Any> {
        var result = params
        if (command in setOf("read_file", "get_file_info", "delete", "create_folder", "edit_file")) {
            if (result["path"] == null) {
                val path = result["file"] ?: result["file_path"] ?: result["source"]
                if (path != null) result = result + ("path" to path)
            }
        }
        if (command in setOf("write_file", "append_file") && result["content"] == null) {
            val content = result["text"] ?: result["data"]
            if (content != null) result = result + ("content" to content)
        }
        return result
    }

    private fun normalizeMemoryParams(command: String, params: Map<String, Any>): Map<String, Any> {
        if (command == "search_facts" && params["query"] == null) {
            val query = params["text"] ?: params["q"] ?: params["term"] ?: params["topic"]
            if (query != null) return params + ("query" to query)
        }
        if (command == "save_fact" && params["value"] == null && params["text"] != null) {
            return params + ("value" to params.getValue("text"))
        }
        return params
    }
}
