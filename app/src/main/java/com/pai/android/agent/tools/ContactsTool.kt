package com.pai.android.agent.tools

import com.pai.android.agent.BaseAgentTool
import com.pai.android.agent.SkillResult
import com.pai.android.agent.ToolResult
import com.pai.android.agent.skills.ContactsSkill

/**
 * Инструмент работы с контактами: поиск, создание, изменение, удаление.
 * Обёртка над ContactsSkill для ToolRegistry.
 */
class ContactsTool(
    private val contactsSkill: ContactsSkill
) : BaseAgentTool() {
    override val name: String = "contacts"
    override val description: String = "Search, create, edit and delete contacts in the phonebook"
    override val parametersSchema: String = """
        {
            "type": "object",
            "properties": {
                "command": {
                    "type": "string",
                    "enum": ["contacts_search", "contacts_add", "contacts_update", "contacts_delete"],
                    "description": "Command"
                },
                "query": {
                    "type": "string",
                    "description": "Search query (name or phone number); also the target for update/delete"
                },
                "contact_id": {
                    "type": "string",
                    "description": "Stable contact id (preferred for update/delete)"
                },
                "contact_name": {
                    "type": "string",
                    "description": "Target contact name for update/delete"
                },
                "name": {
                    "type": "string",
                    "description": "Contact name (for add)"
                },
                "phone": {
                    "type": "string",
                    "description": "Phone number (for add or update)"
                },
                "email": {
                    "type": "string",
                    "description": "Email (for add or update)"
                },
                "new_name": {
                    "type": "string",
                    "description": "New name (for update)"
                },
                "new_phone": {
                    "type": "string",
                    "description": "New phone number (for update)"
                },
                "new_email": {
                    "type": "string",
                    "description": "New email (for update)"
                }
            },
            "required": ["command"]
        }
    """.trimIndent()
    override val requiresConfirmation: Boolean = false

    override fun requiresConfirmationFor(params: Map<String, Any>): Boolean {
        val command = (params["command"] ?: params["action"]).toString().lowercase()
        return command.startsWith("contacts_delete") || command.startsWith("contacts_remove")
    }

    override suspend fun execute(params: Map<String, Any>): ToolResult {
        val command = (params["command"] as? String) ?: "contacts_search"
        val skillCommand = when {
            command.startsWith("contacts_search") || command.startsWith("contacts_list") ->
                "contacts_search"
            command.startsWith("contacts_add") || command.startsWith("contacts_create") ->
                "contacts_add"
            command.startsWith("contacts_update") || command.startsWith("contacts_edit") ->
                "contacts_update"
            command.startsWith("contacts_delete") || command.startsWith("contacts_remove") ->
                "contacts_delete"
            else -> return ToolResult.Error("Unknown contacts command: $command")
        }
        val result = contactsSkill.execute(params + ("command" to skillCommand))
        return when (result) {
            is SkillResult.Success -> ToolResult.Success(result.message, result.data)
            is SkillResult.Error -> ToolResult.Error(result.message)
            is SkillResult.ConfirmationRequired -> ToolResult.Error("Требуется подтверждение")
        }
    }
}
