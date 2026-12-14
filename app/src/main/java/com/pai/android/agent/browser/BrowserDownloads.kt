package com.pai.android.agent.browser

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import java.io.File
import java.net.URLDecoder
import java.util.Locale

/**
 * Загрузки встроенного браузера через системный DownloadManager.
 * Файлы кладём в приватный каталог приложения — без разрешений на хранилище.
 */
object BrowserDownloads {

    fun enqueue(
        context: Context,
        url: String,
        contentDisposition: String? = null,
        mimeType: String? = null
    ): BrowserDownload? {
        if (!isWebUrl(url)) return null
        val fileName = fileNameFrom(url, contentDisposition)
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        return try {
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(fileName)
                mimeType?.takeIf { it.isNotBlank() }?.let { setMimeType(it) }
                setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                setDestinationInExternalFilesDir(
                    context,
                    Environment.DIRECTORY_DOWNLOADS,
                    fileName
                )
            }
            val id = manager.enqueue(request)
            val path = File(
                context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
                fileName
            ).absolutePath
            val entry = BrowserDownload(
                id = id,
                url = url,
                fileName = fileName,
                path = path,
                startedAt = System.currentTimeMillis()
            )
            BrowserStore.get(context).recordDownload(entry)
            entry
        } catch (_: Exception) {
            null
        }
    }

    /** Обновляет статусы через DownloadManager и возвращает свежий список. */
    fun refresh(context: Context, entries: List<BrowserDownload>): List<BrowserDownload> {
        if (entries.isEmpty()) return entries
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val store = BrowserStore.get(context)
        return entries.map { entry ->
            val updated = runCatching { statusOf(manager, entry) }.getOrNull() ?: entry
            if (updated != entry) store.updateDownload(updated)
            updated
        }
    }

    private fun statusOf(manager: DownloadManager, entry: BrowserDownload): BrowserDownload {
        manager.query(DownloadManager.Query().setFilterById(entry.id)).use { cursor ->
            if (!cursor.moveToFirst()) return entry
            val status = cursor.getInt(
                cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
            )
            val label = when (status) {
                DownloadManager.STATUS_SUCCESSFUL -> "готово"
                DownloadManager.STATUS_FAILED -> "ошибка"
                DownloadManager.STATUS_PAUSED -> "пауза"
                DownloadManager.STATUS_PENDING -> "в очереди"
                DownloadManager.STATUS_RUNNING -> "скачивается"
                else -> entry.status
            }
            val local = cursor.getString(
                cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)
            )?.removePrefix("file://").orEmpty()
            return entry.copy(
                status = label,
                path = if (local.isNotBlank()) local else entry.path
            )
        }
    }

    fun fileNameFrom(url: String, contentDisposition: String? = null): String {
        val fromHeader = parseContentDisposition(contentDisposition)
        val fromUrl = runCatching {
            val path = java.net.URI(url).path.orEmpty()
            URLDecoder.decode(path.substringAfterLast('/'), "UTF-8")
        }.getOrDefault("")
        val candidate = fromHeader.ifBlank { fromUrl }
            .substringAfterLast('/')
            .substringAfterLast('\\')
        val safe = candidate
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
            .trim('.', ' ')
            .take(120)
        return safe.ifBlank {
            "download-${System.currentTimeMillis()}.bin"
        }
    }

    private fun parseContentDisposition(value: String?): String {
        if (value.isNullOrBlank()) return ""
        val extended = Regex("(?i)filename\\*\\s*=\\s*UTF-8''([^;]+)").find(value)
            ?.groupValues?.get(1)
        if (!extended.isNullOrBlank()) {
            return runCatching { URLDecoder.decode(extended.trim(), "UTF-8") }
                .getOrDefault(extended.trim())
        }
        val plain = Regex("(?i)filename\\s*=\\s*(\"([^\"]*)\"|([^;]+))").find(value)
        val raw = plain?.groupValues?.let { groups ->
            groups[2].ifBlank { groups[3] }
        }.orEmpty().trim()
        return raw
    }

    fun statusLabel(status: String): String = status.lowercase(Locale.ROOT)

    private fun isWebUrl(url: String): Boolean =
        url.startsWith("http://") || url.startsWith("https://")
}
