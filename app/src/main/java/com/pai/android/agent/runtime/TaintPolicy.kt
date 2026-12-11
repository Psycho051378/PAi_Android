package com.pai.android.agent.runtime

/**
 * Защита от prompt injection: после чтения внешнего/чужого текста
 * (веб, письма, уведомления, документы, суб-агенты) изменяющее действие
 * требует свежего подтверждения, даже если для навыка есть auto-approve.
 */
object TaintPolicy {

    private val untrustedSources = setOf(
        "web_search", "web_fetch", "browser", "email", "sms",
        "notification", "notif_listener", "delegate", "data",
        "office", "rag", "vision", "audio"
    )

    /** Прочитал ли шаг потенциально недоверенный текст. */
    fun collectsUntrusted(skill: String): Boolean =
        skill.trim().lowercase().removePrefix("tool_") in untrustedSources

    /** Нужно ли заново спросить человека перед этим эффектом. */
    fun requiresFreshApproval(tainted: Boolean, effect: StepEffect): Boolean =
        tainted && (effect == StepEffect.EXTERNAL || effect == StepEffect.IRREVERSIBLE)
}
