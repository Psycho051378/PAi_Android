package com.pai.android.agent.project

/**
 * Решает, показывать ли активный проект в контексте текущего чата.
 * Проект не должен «протекать» в несвязанные чаты только потому, что был
 * активен вчера.
 */
object ProjectContextPolicy {

    fun shouldExpose(active: ActiveProject, chatId: String, query: String): Boolean {
        if (active.chatId != null && active.chatId == chatId) return true
        if (query.isBlank()) return false
        val lower = query.lowercase()
        val name = active.goal.trim().lowercase()
        val slug = active.path.substringAfterLast('/').lowercase()
        return (name.length >= 4 && lower.contains(name)) ||
            (slug.length >= 3 && lower.contains(slug))
    }
}
