package com.pai.android.agent.skills

/**
 * Приводит команды планировщика к каноническим командам EmailSkill.
 *
 * Модель может прислать command, action или operation; без нормализации
 * `action=email_send` молча превращался в проверку почты.
 */
object EmailCommands {

    const val CHECK = "check"
    const val LIST = "list"
    const val READ = "read"
    const val SEND = "send"
    const val FOLDERS = "folders"
    const val ATTACHMENT = "attachment"
    const val MARK_READ = "mark_read"
    const val MARK_UNREAD = "mark_unread"
    const val ARCHIVE = "archive"
    const val MOVE = "move"
    const val DELETE = "delete"
    const val DIGEST = "digest"

    private val sendAliases = setOf("send", "email_send", "forward", "email_forward")
    private val checkAliases = setOf("check", "email_check")
    private val listAliases = setOf("list", "email_list", "search", "email_search")
    private val readAliases = setOf("read", "email_read")
    private val folderAliases = setOf("folders", "email_folders", "list_folders", "email_list_folders")
    private val attachmentAliases = setOf(
        "attachment", "email_attachment", "save_attachment", "email_save_attachment"
    )
    private val markReadAliases = setOf("mark_read", "email_mark_read", "seen")
    private val markUnreadAliases = setOf("mark_unread", "email_mark_unread", "unseen")
    private val archiveAliases = setOf("archive", "email_archive")
    private val moveAliases = setOf("move", "email_move", "email_move_to")
    private val deleteAliases = setOf("delete", "email_delete", "trash", "email_trash")
    private val digestAliases = setOf(
        "digest", "email_digest", "email_summary", "morning_digest", "email_morning_digest"
    )

    fun from(params: Map<String, Any>): String {
        val raw = (params["command"] ?: params["action"] ?: params["operation"])
            ?.toString()
            ?.trim()
            ?.lowercase()
        if (raw.isNullOrBlank()) {
            // Явный получатель — это попытка отправки, а не чтения.
            return if (params["to"]?.toString()?.isNotBlank() == true) SEND else CHECK
        }
        return when (raw) {
            in sendAliases -> SEND
            in checkAliases -> CHECK
            in listAliases -> LIST
            in readAliases -> READ
            in folderAliases -> FOLDERS
            in attachmentAliases -> ATTACHMENT
            in markReadAliases -> MARK_READ
            in markUnreadAliases -> MARK_UNREAD
            in archiveAliases -> ARCHIVE
            in moveAliases -> MOVE
            in deleteAliases -> DELETE
            in digestAliases -> DIGEST
            else -> raw
        }
    }

    fun isSend(params: Map<String, Any>): Boolean = from(params) == SEND

    /** Изменения, которые меняют сервер, но легко отменяются. */
    fun isMailboxWrite(params: Map<String, Any>): Boolean =
        from(params) in setOf(MARK_READ, MARK_UNREAD, ARCHIVE, MOVE, DELETE)

    /** Действия, которые меняют положение письма и требуют подтверждения. */
    fun requiresApproval(params: Map<String, Any>): Boolean =
        isSend(params) || from(params) in setOf(ARCHIVE, MOVE, DELETE)
}
