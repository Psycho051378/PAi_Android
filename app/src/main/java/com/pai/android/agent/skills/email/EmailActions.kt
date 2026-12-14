package com.pai.android.agent.skills.email

/**
 * Чистые помощники для действий с почтой: разбор UID и поиск системных папок.
 *
 * Держим их отдельно от EmailSkill, чтобы правила не зависели от JavaMail и
 * проверялись обычными unit-тестами.
 */
object EmailActions {

    /** Папки, куда разные IMAP-серверы складывают архив. */
    val ARCHIVE_CANDIDATES = listOf(
        "Archive",
        "Archives",
        "All Mail",
        "[Gmail]/All Mail",
        "Архив"
    )

    /** Папки, куда разные IMAP-серверы складывают удалённые письма. */
    val TRASH_CANDIDATES = listOf(
        "Trash",
        "[Gmail]/Trash",
        "Deleted",
        "Deleted Messages",
        "Deleted Items",
        "Корзина",
        "Удалённые",
        "Удаленные"
    )

    private const val MAX_UIDS = 200
    private const val MAX_RANGE = 500

    /**
     * UID можно передать как uid=12, uids=[12,15], "12,15" или диапазоном
     * "12-15". Всё приводится к списку положительных Long без дублей.
     */
    fun parseUids(params: Map<String, Any>): List<Long> {
        val raw = mutableListOf<String>()
        for (key in listOf("uid", "id", "message_uid", "email_uid")) {
            params[key]?.toString()?.let(raw::add)
        }
        when (val many = params["uids"] ?: params["ids"]) {
            null -> Unit
            is Iterable<*> -> many.forEach { value -> value?.toString()?.let(raw::add) }
            is Array<*> -> many.forEach { value -> value?.toString()?.let(raw::add) }
            else -> raw.add(many.toString())
        }
        return raw.asSequence()
            .flatMap { parseUidSpec(it).asSequence() }
            .distinct()
            .take(MAX_UIDS)
            .toList()
    }

    private fun parseUidSpec(spec: String): List<Long> {
        return spec.split(',', ';', ' ', '\n', '\t')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .flatMap { part ->
                val cleaned = part.replace(Regex("^(uid|id)\\s*=\\s*", RegexOption.IGNORE_CASE), "")
                    .removePrefix("#")
                    .trim()
                val bounds = cleaned.split('-', '–', '—').filter { it.isNotBlank() }
                if (bounds.size == 2) {
                    val start = bounds[0].trim().toLongOrNull()
                    val end = bounds[1].trim().toLongOrNull()
                    if (start != null && end != null && start > 0 && end >= start &&
                        end - start < MAX_RANGE
                    ) {
                        (start..end).toList()
                    } else {
                        emptyList()
                    }
                } else {
                    cleaned.toLongOrNull()?.takeIf { it > 0 }?.let(::listOf) ?: emptyList()
                }
            }
    }

    /**
     * Находит реальное имя папки среди существующих. Сначала точное совпадение
     * без регистра, затем совпадение последнего сегмента: сервер может хранить
     * архив как "INBOX/Archive" или "[Gmail]/All Mail".
     */
    fun resolveFolder(existingNames: Collection<String>, candidates: List<String>): String? {
        val names = existingNames.map { it.trim() }.filter { it.isNotBlank() }
        for (candidate in candidates) {
            names.firstOrNull { it.equals(candidate, ignoreCase = true) }?.let { return it }
        }
        for (candidate in candidates) {
            val leaf = candidate.substringAfterLast('/')
            names.firstOrNull {
                it.substringAfterLast('/').equals(leaf, ignoreCase = true)
            }?.let { return it }
        }
        return null
    }
}
