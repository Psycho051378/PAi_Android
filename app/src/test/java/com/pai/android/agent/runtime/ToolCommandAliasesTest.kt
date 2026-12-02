package com.pai.android.agent.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ToolCommandAliasesTest {

    @Test
    fun normalizesFileSystemAliases() {
        assertEquals(
            "read_file",
            ToolCommandAliases.normalize("file_system", mapOf("command" to "read"))["command"]
        )
        assertEquals(
            "list_files",
            ToolCommandAliases.normalize("file_system", mapOf("command" to "find"))["command"]
        )
        assertEquals(
            "rename",
            ToolCommandAliases.normalize("tool_file_system", mapOf("command" to "change_extension"))["command"]
        )
    }

    @Test
    fun normalizesMemoryAliases() {
        assertEquals(
            "search_facts",
            ToolCommandAliases.normalize("memory", mapOf("command" to "search"))["command"]
        )
        assertEquals(
            "save_fact",
            ToolCommandAliases.normalize("tool_memory", mapOf("command" to "remember"))["command"]
        )
        assertEquals(
            "update_fact",
            ToolCommandAliases.normalize("memory", mapOf("command" to "edit"))["command"]
        )
        assertEquals(
            "delete_fact",
            ToolCommandAliases.normalize("memory", mapOf("command" to "forget"))["command"]
        )
    }

    @Test
    fun leavesUnknownCommandsUntouched() {
        val params = mapOf("command" to "custom")
        assertSame(params, ToolCommandAliases.normalize("file_system", params))
    }

    @Test
    fun fillsCommonParameterAliases() {
        assertEquals(
            "report.md",
            ToolCommandAliases.normalize(
                "file_system",
                mapOf("command" to "read", "file_path" to "report.md")
            )["path"]
        )
        assertEquals(
            "доллар",
            ToolCommandAliases.normalize(
                "memory",
                mapOf("command" to "search", "text" to "доллар")
            )["query"]
        )
    }
}
