package com.pai.android.agent

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Буфер низкоприоритетных подсказок.
 *
 * Несколько мелких подсказок за интервал не превращаются в поток пушей:
 * они собираются в одно сообщение. Высокоприоритетные события публикуются
 * сразу и в буфер не попадают.
 */
@Singleton
class ProactiveDigestBuffer @Inject constructor() {

    private val queue = LinkedHashMap<String, ProactiveSuggestion>()
    private var firstQueuedAt = 0L

    @Synchronized
    fun enqueue(suggestion: ProactiveSuggestion, now: Long = System.currentTimeMillis()) {
        if (suggestion.priority >= IMMEDIATE_PRIORITY) return
        val key = suggestion.key.ifBlank { suggestion.text }
        if (key.isBlank()) return
        if (queue.isEmpty()) firstQueuedAt = now
        queue[key] = suggestion
    }

    @Synchronized
    fun flushIfDue(
        now: Long = System.currentTimeMillis(),
        intervalMs: Long,
        maxItems: Int = 6
    ): ProactiveSuggestion? {
        if (queue.isEmpty()) return null
        if (firstQueuedAt <= 0L) firstQueuedAt = now
        if (now - firstQueuedAt < intervalMs.coerceAtLeast(1_000L)) return null

        val items = queue.values.take(maxItems.coerceAtLeast(1)).toList()
        items.forEach { queue.remove(it.key.ifBlank { it.text }) }
        firstQueuedAt = if (queue.isEmpty()) 0L else now

        val text = buildString {
            appendLine("📋 Подсказки за последние ${(intervalMs / 60_000L).coerceAtLeast(1)} мин:")
            items.forEach { appendLine("• ${it.text}") }
            if (queue.isNotEmpty()) appendLine("…")
        }.trim()
        return ProactiveSuggestion(
            text = text,
            priority = items.maxOfOrNull { it.priority } ?: 30,
            category = "digest",
            key = "digest:$now"
        )
    }

    @Synchronized
    fun clear() {
        queue.clear()
        firstQueuedAt = 0L
    }

    companion object {
        fun immediateThreshold(): Int = IMMEDIATE_PRIORITY
        private const val IMMEDIATE_PRIORITY = 80
    }
}
