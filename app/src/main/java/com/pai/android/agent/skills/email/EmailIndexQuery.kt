package com.pai.android.agent.skills.email

/**
 * Сборка SQL для локального индекса. Чистая логика: SQL и аргументы можно
 * проверить unit-тестами без Android/Room.
 */
data class EmailIndexFilter(
    val accountIds: List<String> = emptyList(),
    val folder: String = "INBOX",
    val fromMs: Long? = null,
    val toMs: Long? = null,
    val sender: String = "",
    val subject: String = "",
    val unreadOnly: Boolean = false,
    val textTerms: List<String> = emptyList(),
    val limit: Int = 50
)

data class EmailIndexQuerySpec(
    val sql: String,
    val args: List<Any?>
)

object EmailIndexQuery {

    fun build(filter: EmailIndexFilter): EmailIndexQuerySpec {
        val where = mutableListOf<String>()
        val args = mutableListOf<Any?>()

        if (filter.accountIds.isNotEmpty()) {
            val placeholders = filter.accountIds.joinToString(", ") { "?" }
            where.add("accountId IN ($placeholders)")
            args.addAll(filter.accountIds)
        }
        if (filter.folder.isNotBlank()) {
            where.add("folder = ?")
            args.add(filter.folder)
        }
        filter.fromMs?.let {
            where.add("receivedAt >= ?")
            args.add(it)
        }
        filter.toMs?.let {
            where.add("receivedAt <= ?")
            args.add(it)
        }
        val sender = normalize(filter.sender)
        if (sender.isNotBlank()) {
            where.add("fromLower LIKE ?")
            args.add("%$sender%")
        }
        val subject = normalize(filter.subject)
        if (subject.isNotBlank()) {
            where.add("subjectLower LIKE ?")
            args.add("%$subject%")
        }
        if (filter.unreadOnly) {
            where.add("seen = 0")
        }
        for (term in filter.textTerms.map(::normalize).filter { it.isNotBlank() }) {
            val variants = if (term.length >= 4) listOf(term, term.take(4)) else listOf(term)
            val clauses = variants.map { "searchText LIKE ?" }
            where.add("(" + clauses.joinToString(" OR ") + ")")
            variants.forEach { args.add("%$it%") }
        }

        val sql = buildString {
            append("SELECT * FROM email_envelopes")
            if (where.isNotEmpty()) append(" WHERE ").append(where.joinToString(" AND "))
            append(" ORDER BY receivedAt DESC LIMIT ?")
        }
        args.add(filter.limit.coerceIn(1, 200))
        return EmailIndexQuerySpec(sql, args)
    }

    private fun normalize(value: String): String =
        value.lowercase().replace('ё', 'е').trim()
}
