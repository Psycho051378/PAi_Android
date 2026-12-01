package com.pai.android.data.memory

import java.util.concurrent.ConcurrentHashMap

/**
 * Небольшой кэш собранного memory-контекста. Инвалидируется при записи фактов.
 */
object MemoryContextCache {

    private const val TTL_MS = 5 * 60_000L

    private data class Entry(val value: String, val createdAt: Long)

    private val cache = ConcurrentHashMap<String, Entry>()

    fun get(key: String): String? {
        val entry = cache[key] ?: return null
        if (System.currentTimeMillis() - entry.createdAt > TTL_MS) {
            cache.remove(key)
            return null
        }
        return entry.value
    }

    fun put(key: String, value: String) {
        cache[key] = Entry(value, System.currentTimeMillis())
    }

    fun invalidate() {
        cache.clear()
    }
}
