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

    private val sendAliases = setOf("send", "email_send", "forward", "email_forward")
    private val checkAliases = setOf("check", "email_check")
    private val listAliases = setOf("list", "email_list", "search", "email_search")
    private val readAliases = setOf("read", "email_read")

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
            else -> raw
        }
    }

    fun isSend(params: Map<String, Any>): Boolean = from(params) == SEND
}
