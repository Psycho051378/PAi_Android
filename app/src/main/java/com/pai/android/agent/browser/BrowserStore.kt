package com.pai.android.agent.browser

import android.content.Context
import com.google.gson.Gson
import java.util.UUID

data class BrowserHistoryEntry(
    val url: String,
    val title: String,
    val visitedAt: Long
)

data class BrowserBookmark(
    val id: String,
    val title: String,
    val url: String,
    val createdAt: Long
)

data class BrowserDownload(
    val id: Long,
    val url: String,
    val fileName: String,
    val path: String,
    val startedAt: Long,
    val status: String = "в процессе"
)

/**
 * Локальная история, закладки и журнал загрузок встроенного браузера.
 * Хранится в SharedPreferences как JSON; это пользовательские данные и
 * они не покидают устройство.
 */
class BrowserStore private constructor(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("browser_store", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val lock = Any()

    fun history(limit: Int = 50): List<BrowserHistoryEntry> = synchronized(lock) {
        readHistory().take(limit.coerceIn(1, 300))
    }

    fun recordVisit(url: String, title: String) {
        if (!isWebUrl(url)) return
        synchronized(lock) {
            val updated = readHistory()
                .filterNot { it.url == url }
                .toMutableList()
            updated.add(
                0,
                BrowserHistoryEntry(
                    url = url,
                    title = title.ifBlank { url },
                    visitedAt = System.currentTimeMillis()
                )
            )
            write(HISTORY_KEY, updated.take(MAX_HISTORY))
        }
    }

    fun clearHistory() {
        synchronized(lock) { prefs.edit().remove(HISTORY_KEY).apply() }
    }

    fun bookmarks(): List<BrowserBookmark> = synchronized(lock) {
        readBookmarks().sortedByDescending { it.createdAt }
    }

    fun addBookmark(title: String, url: String): BrowserBookmark? {
        if (!isWebUrl(url)) return null
        synchronized(lock) {
            val updated = readBookmarks()
                .filterNot { it.url == url }
                .toMutableList()
            val bookmark = BrowserBookmark(
                id = UUID.randomUUID().toString().take(8),
                title = title.ifBlank { url },
                url = url,
                createdAt = System.currentTimeMillis()
            )
            updated.add(0, bookmark)
            write(BOOKMARKS_KEY, updated.take(MAX_BOOKMARKS))
            return bookmark
        }
    }

    fun findBookmark(idOrUrl: String): BrowserBookmark? = synchronized(lock) {
        readBookmarks().firstOrNull {
            it.id.equals(idOrUrl, ignoreCase = true) || it.url == idOrUrl
        }
    }

    fun removeBookmark(idOrUrl: String): Boolean = synchronized(lock) {
        val current = readBookmarks()
        val updated = current.filterNot {
            it.id.equals(idOrUrl, ignoreCase = true) || it.url == idOrUrl
        }
        if (updated.size == current.size) return false
        write(BOOKMARKS_KEY, updated)
        true
    }

    fun downloads(limit: Int = 30): List<BrowserDownload> = synchronized(lock) {
        readDownloads().take(limit.coerceIn(1, 100))
    }

    fun recordDownload(download: BrowserDownload) {
        synchronized(lock) {
            val updated = readDownloads()
                .filterNot { it.id == download.id }
                .toMutableList()
            updated.add(0, download)
            write(DOWNLOADS_KEY, updated.take(MAX_DOWNLOADS))
        }
    }

    fun updateDownload(download: BrowserDownload) {
        synchronized(lock) {
            val updated = readDownloads().toMutableList()
            val index = updated.indexOfFirst { it.id == download.id }
            if (index >= 0) updated[index] = download
            write(DOWNLOADS_KEY, updated)
        }
    }

    private fun readHistory(): List<BrowserHistoryEntry> =
        readArray(HISTORY_KEY, Array<BrowserHistoryEntry>::class.java)

    private fun readBookmarks(): List<BrowserBookmark> =
        readArray(BOOKMARKS_KEY, Array<BrowserBookmark>::class.java)

    private fun readDownloads(): List<BrowserDownload> =
        readArray(DOWNLOADS_KEY, Array<BrowserDownload>::class.java)

    private fun <T> readArray(key: String, type: Class<Array<T>>): List<T> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return runCatching { gson.fromJson(raw, type)?.toList().orEmpty() }
            .getOrDefault(emptyList())
    }

    private fun write(key: String, values: List<*>) {
        prefs.edit().putString(key, gson.toJson(values)).apply()
    }

    private fun isWebUrl(url: String): Boolean =
        url.startsWith("http://") || url.startsWith("https://")

    companion object {
        private const val HISTORY_KEY = "history"
        private const val BOOKMARKS_KEY = "bookmarks"
        private const val DOWNLOADS_KEY = "downloads"
        private const val MAX_HISTORY = 300
        private const val MAX_BOOKMARKS = 200
        private const val MAX_DOWNLOADS = 100

        @Volatile
        private var instance: BrowserStore? = null

        fun get(context: Context): BrowserStore =
            instance ?: synchronized(this) {
                instance ?: BrowserStore(context).also { instance = it }
            }
    }
}
