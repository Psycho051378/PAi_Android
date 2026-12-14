package com.pai.android.agent.skills.email

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Сборка компактного утреннего дайджеста из локального индекса.
 * Дедупликация нужна, когда одно письмо пришло в несколько аккаунтов.
 */
object EmailDigestBuilder {

    data class DigestGroup(
        val name: String,
        val accountId: String,
        val emails: List<EmailEnvelopeEntity>
    )

    fun build(
        groups: List<DigestGroup>,
        title: String = "Почта за сегодня",
        maxPerGroup: Int = 5
    ): String {
        val seen = mutableSetOf<String>()
        val unique = groups.map { group ->
            group.copy(
                emails = group.emails
                    .sortedByDescending { it.receivedAt }
                    .filter { email ->
                        val key = dedupeKey(email)
                        seen.add(key)
                    }
            )
        }
        val all = unique.flatMap { it.emails }
        if (all.isEmpty()) {
            return "☀️ **$title**\n\nНовых писем нет."
        }
        val unread = all.count { !it.seen }
        val time = SimpleDateFormat("HH:mm", Locale.getDefault())
        return buildString {
            appendLine("☀️ **$title** — ${all.size} писем, непрочитанных: $unread")
            for (group in unique) {
                if (group.emails.isEmpty()) continue
                val groupUnread = group.emails.count { !it.seen }
                appendLine()
                append("• **${group.name}** — ${group.emails.size}")
                if (groupUnread > 0) append(", непрочитанных: $groupUnread")
                appendLine()
                group.emails.take(maxPerGroup).forEach { email ->
                    val date = Date(if (email.receivedAt > 0) email.receivedAt else email.sentAt)
                    val marker = if (email.seen) "📧" else "📩"
                    val from = email.fromName.ifBlank { email.fromAddress }.ifBlank { "?" }
                    val subject = email.subject.ifBlank { "(без темы)" }
                    appendLine(
                        "$marker ${time.format(date)} · ${from.take(40)} — «${subject.take(70)}» · uid=${email.uid}"
                    )
                }
                if (group.emails.size > maxPerGroup) {
                    appendLine("… и ещё ${group.emails.size - maxPerGroup}")
                }
            }
        }.trimEnd()
    }

    fun dedupeKey(email: EmailEnvelopeEntity): String {
        if (email.messageId.isNotBlank()) return "mid:${email.messageId}"
        val minute = if (email.receivedAt > 0) email.receivedAt / 60_000 else email.sentAt / 60_000
        return "fallback:${email.fromAddress.lowercase()}|${email.subjectLower}|$minute"
    }
}
