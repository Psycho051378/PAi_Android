package com.pai.android.agent.browser

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.pai.android.PaiApplication
import com.pai.android.agent.Intent as AgentIntent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.agent.device.DeviceUiController
import dagger.hilt.android.qualifiers.ApplicationContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * Интерактивный браузер поверх установленного браузера и Accessibility.
 *
 * Статическое чтение остаётся за web_search/web_fetch. Этот навык нужен там,
 * где важны форма, логин, пагинация или личный кабинет: агент открывает URL,
 * читает видимый экран и действует через device_ui.
 */
@Singleton
class BrowserSkill @Inject constructor(
    @ApplicationContext private val context: Context
) : Skill {

    override val name: String = "browser"
    override val description: String =
        "Interactive web browsing. Two modes: 'open/read/click/type' drives the installed browser " +
            "through Accessibility; 'dom_open/dom_snapshot/dom_click/dom_type/dom_read/dom_extract' " +
            "uses a visible embedded WebView with DOM-level precision, tabs, local history, " +
            "bookmarks and downloads. Use DOM mode for forms, selectors and complex pages; use " +
            "web_search/web_fetch for static reading. The user performs logins and passwords; " +
            "ask before submitting orders, payments or other irreversible forms."

    override fun canHandle(intent: AgentIntent, query: String, params: Map<String, Any>): Boolean {
        val command = (params["command"] ?: params["action"])?.toString()?.lowercase()
        return command == name || command in COMMANDS
    }

    override fun getToolSchema(): String = """
        {
          "type": "object",
          "properties": {
            "command": {
              "enum": ["status", "open", "read", "snapshot", "click", "type", "scroll", "back", "wait", "screenshot", "dom_open", "dom_snapshot", "dom_read", "dom_click", "dom_type", "dom_extract", "dom_back", "dom_forward", "dom_reload", "dom_wait", "dom_close", "dom_tabs", "dom_tab_new", "dom_tab_switch", "dom_tab_close", "history", "bookmarks", "bookmark_add", "bookmark_remove", "bookmark_open", "downloads", "download"],
              "description": "Accessibility mode: open/read/snapshot/click/type/scroll/back/wait/screenshot. DOM mode: dom_open(url), dom_snapshot, dom_read, dom_click(element_id), dom_type(element_id,value), dom_extract(selector), dom_back/forward/reload/wait/close. Tabs: dom_tabs, dom_tab_new(url), dom_tab_switch(index), dom_tab_close(index). Local data: history, bookmarks, bookmark_add(url,title), bookmark_remove(target), bookmark_open(target), downloads, download(url)."
            },
            "url": {"type": "string", "description": "http(s) URL for open/dom_open/dom_tab_new/download/bookmark_add."},
            "target": {"type": "string", "description": "Visible text or id to find/click/wait for; for bookmark_remove/bookmark_open it is a bookmark id or URL."},
            "title": {"type": "string", "description": "Bookmark title; defaults to the current page title."},
            "index": {"type": "integer", "description": "Node index from a snapshot, or zero-based tab index."},
            "element_id": {"type": "string", "description": "DOM element id from dom_snapshot, e.g. pai-3."},
            "selector": {"type": "string", "description": "CSS selector for dom_extract."},
            "value": {"type": "string", "description": "Text to type for type/dom_type."},
            "submit": {"type": "boolean", "description": "Submit the form/IME action after typing."},
            "direction": {"enum": ["down", "up", "left", "right"], "description": "Scroll direction."},
            "timeout_ms": {"type": "integer", "description": "Wait timeout, default 8000 ms."},
            "max_elements": {"type": "integer", "description": "DOM snapshot element limit, default 120."},
            "limit": {"type": "integer", "description": "Maximum history/bookmark/download entries, default 20."}
          },
          "required": ["command"]
        }
    """.trimIndent()

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val command = (params["command"] ?: params["action"])?.toString()?.trim()?.lowercase()
            ?: return SkillResult.Error("Укажите command для browser")
        if (command == name) {
            return SkillResult.Error(
                "Укажите действие browser: open, read, snapshot, click, type, scroll, back, wait, screenshot " +
                    "или DOM-команды dom_open, dom_snapshot, dom_read, dom_click, dom_type, dom_extract, dom_back."
            )
        }
        if (command == "status") return status()
        if (command == "open") return open(params)
        if (command in DOM_COMMANDS) return executeDom(command, params)
        if (command in STORE_COMMANDS) return executeStore(command, params)
        if (!DeviceUiController.isConnected()) {
            return SkillResult.Error(
                "Для интерактивного браузера включите «Управление экраном» в Специальных возможностях.",
                details = "device_ui command=open_settings откроет настройки."
            )
        }
        return when (command) {
            "read" -> read()
            "snapshot" -> snapshot()
            "click" -> click(params)
            "type" -> type(params)
            "scroll" -> scroll(params)
            "back" -> back()
            "wait" -> waitFor(params)
            "screenshot" -> screenshot()
            else -> SkillResult.Error("Неизвестное действие browser: $command")
        }
    }

    private suspend fun executeDom(command: String, params: Map<String, Any>): SkillResult {
        if (command == "dom_open") return openDom(params)
        if (command == "dom_tab_new" && !BrowserSessionController.isActive()) {
            val raw = stringParam(params, "url") ?: stringParam(params, "target")
                ?: return SkillResult.Error("Укажите url для новой вкладки")
            return openDom(mapOf("url" to raw))
        }
        if (!BrowserSessionController.isActive()) {
            return SkillResult.Error(
                "DOM-сеанс не открыт. Сначала выполните browser command=dom_open с url."
            )
        }
        return when (command) {
            "dom_snapshot" -> {
                val result = BrowserSessionController.snapshot(
                    intParam(params, "max_elements") ?: 120
                )
                result.toSkillResult()
            }
            "dom_read" -> BrowserSessionController.read().toSkillResult()
            "dom_click" -> {
                val elementId = stringParam(params, "element_id")
                    ?: stringParam(params, "target")
                    ?: return SkillResult.Error("Укажите element_id из dom_snapshot")
                BrowserSessionController.click(elementId).toSkillResult()
            }
            "dom_type" -> {
                val elementId = stringParam(params, "element_id")
                    ?: stringParam(params, "target")
                    ?: return SkillResult.Error("Укажите element_id из dom_snapshot")
                val value = stringParam(params, "value")
                    ?: stringParam(params, "text")
                    ?: return SkillResult.Error("Укажите value — текст для ввода")
                BrowserSessionController.type(
                    elementId = elementId,
                    text = value,
                    submit = boolParam(params, "submit")
                ).toSkillResult()
            }
            "dom_extract" -> {
                val selector = stringParam(params, "selector")
                    ?: return SkillResult.Error("Укажите selector")
                BrowserSessionController.extract(selector).toSkillResult()
            }
            "dom_back" -> {
                val ok = BrowserSessionController.back()
                if (ok) SkillResult.Success("Назад", responseType = ResponseType.TEXT)
                else SkillResult.Error("История назад пуста")
            }
            "dom_forward" -> {
                val ok = BrowserSessionController.forward()
                if (ok) SkillResult.Success("Вперёд", responseType = ResponseType.TEXT)
                else SkillResult.Error("История вперёд пуста")
            }
            "dom_reload" -> {
                val ok = BrowserSessionController.reload()
                if (ok) {
                    BrowserSessionController.awaitReady(15_000)
                    SkillResult.Success("Страница перезагружена", responseType = ResponseType.TEXT)
                } else {
                    SkillResult.Error("Не удалось перезагрузить страницу")
                }
            }
            "dom_wait" -> {
                val target = stringParam(params, "target")
                    ?: return SkillResult.Error("Укажите target — текст для ожидания")
                val timeout = intParam(params, "timeout_ms")?.toLong() ?: 8_000L
                BrowserSessionController.waitForText(target, timeout).toSkillResult()
            }
            "dom_close" -> {
                BrowserSessionController.close()
                SkillResult.Success("DOM-сеанс закрыт", responseType = ResponseType.TEXT)
            }
            "dom_tabs" -> BrowserSessionController.tabs().toSkillResult()
            "dom_tab_new" -> {
                val rawUrl = stringParam(params, "url") ?: stringParam(params, "target")
                val url = rawUrl?.let { normalizeUrl(it) }
                if (rawUrl != null && url == null) {
                    return SkillResult.Error("Поддерживаются только http(s) URL: $rawUrl")
                }
                BrowserSessionController.newTab(url).toSkillResult()
            }
            "dom_tab_switch" -> {
                val index = intParam(params, "index")
                    ?: return SkillResult.Error("Укажите index вкладки (с нуля)")
                BrowserSessionController.switchTab(index).toSkillResult()
            }
            "dom_tab_close" -> {
                val index = intParam(params, "index")
                    ?: return SkillResult.Error("Укажите index вкладки (с нуля)")
                BrowserSessionController.closeTab(index).toSkillResult()
            }
            else -> SkillResult.Error("Неизвестная DOM-команда: $command")
        }
    }

    private suspend fun executeStore(
        command: String,
        params: Map<String, Any>
    ): SkillResult {
        val store = BrowserStore.get(context)
        val limit = (intParam(params, "limit") ?: 20).coerceIn(1, 100)
        return when (command) {
            "history" -> {
                val entries = store.history(limit)
                if (entries.isEmpty()) {
                    return SkillResult.Success(
                        "🕘 История браузера пуста",
                        data = mapOf("count" to 0),
                        responseType = ResponseType.TEXT
                    )
                }
                val message = buildString {
                    appendLine("🕘 История браузера (${entries.size}):")
                    entries.forEach { entry ->
                        appendLine(
                            "• ${formatTime(entry.visitedAt)} — " +
                                "${entry.title.take(80)} — ${entry.url}"
                        )
                    }
                }.trim()
                SkillResult.Success(
                    message,
                    mapOf(
                        "count" to entries.size,
                        "entries" to entries.joinToString("\n") {
                            "${it.visitedAt}\t${it.title}\t${it.url}"
                        }
                    ),
                    ResponseType.TEXT
                )
            }
            "bookmarks" -> {
                val bookmarks = store.bookmarks().take(limit)
                if (bookmarks.isEmpty()) {
                    return SkillResult.Success(
                        "⭐ Закладок пока нет",
                        data = mapOf("count" to 0),
                        responseType = ResponseType.TEXT
                    )
                }
                val message = buildString {
                    appendLine("⭐ Закладки (${bookmarks.size}):")
                    bookmarks.forEach { bookmark ->
                        appendLine(
                            "• [${bookmark.id}] ${bookmark.title.take(80)} — ${bookmark.url}"
                        )
                    }
                }.trim()
                SkillResult.Success(
                    message,
                    mapOf(
                        "count" to bookmarks.size,
                        "bookmarks" to bookmarks.joinToString("\n") {
                            "${it.id}\t${it.title}\t${it.url}"
                        }
                    ),
                    ResponseType.TEXT
                )
            }
            "bookmark_add" -> {
                val raw = stringParam(params, "url")
                    ?: stringParam(params, "target")
                    ?: BrowserSessionController.currentUrl().takeIf { it.startsWith("http") }
                val url = raw?.let { normalizeUrl(it) }
                    ?: return SkillResult.Error("Укажите http(s) URL для закладки")
                val title = stringParam(params, "title")
                    ?: BrowserSessionController.currentTitle().ifBlank { url }
                val bookmark = store.addBookmark(title, url)
                    ?: return SkillResult.Error("Не удалось сохранить закладку")
                SkillResult.Success(
                    "⭐ Закладка добавлена: ${bookmark.title} — ${bookmark.url}\n" +
                        "id=${bookmark.id}",
                    mapOf(
                        "id" to bookmark.id,
                        "title" to bookmark.title,
                        "url" to bookmark.url
                    ),
                    ResponseType.TEXT
                )
            }
            "bookmark_remove" -> {
                val target = stringParam(params, "target")
                    ?: stringParam(params, "bookmark")
                    ?: stringParam(params, "url")
                    ?: return SkillResult.Error("Укажите id или URL закладки")
                if (store.removeBookmark(target)) {
                    SkillResult.Success("Закладка удалена: $target", responseType = ResponseType.TEXT)
                } else {
                    SkillResult.Error("Закладка не найдена: $target")
                }
            }
            "bookmark_open" -> {
                val target = stringParam(params, "target")
                    ?: stringParam(params, "bookmark")
                    ?: stringParam(params, "url")
                    ?: return SkillResult.Error("Укажите id или URL закладки")
                val bookmark = store.findBookmark(target)
                    ?: return SkillResult.Error("Закладка не найдена: $target")
                if (!BrowserSessionController.isActive()) {
                    return openDom(mapOf("url" to bookmark.url))
                }
                val loaded = BrowserSessionController.loadUrl(bookmark.url) &&
                    BrowserSessionController.awaitReady(15_000)
                if (loaded) {
                    SkillResult.Success(
                        "Открыта закладка: ${bookmark.title} — ${bookmark.url}",
                        mapOf("url" to bookmark.url, "title" to bookmark.title),
                        ResponseType.TEXT
                    )
                } else {
                    SkillResult.Error("Не удалось открыть закладку: ${bookmark.url}")
                }
            }
            "downloads" -> {
                val entries = BrowserDownloads.refresh(context, store.downloads(limit))
                if (entries.isEmpty()) {
                    return SkillResult.Success(
                        "⬇️ Загрузок пока нет",
                        data = mapOf("count" to 0),
                        responseType = ResponseType.TEXT
                    )
                }
                val message = buildString {
                    appendLine("⬇️ Загрузки (${entries.size}):")
                    entries.forEach { download ->
                        appendLine(
                            "• ${downloadEmoji(download.status)} ${download.fileName} · " +
                                "${download.status} — ${download.url}"
                        )
                        if (download.path.isNotBlank()) {
                            appendLine("  ${download.path}")
                        }
                    }
                }.trim()
                SkillResult.Success(
                    message,
                    mapOf(
                        "count" to entries.size,
                        "downloads" to entries.joinToString("\n") {
                            "${it.id}\t${it.fileName}\t${it.status}\t${it.path}"
                        }
                    ),
                    ResponseType.TEXT
                )
            }
            "download" -> {
                val raw = stringParam(params, "url")
                    ?: stringParam(params, "target")
                    ?: return SkillResult.Error("Укажите http(s) URL для загрузки")
                val url = normalizeUrl(raw)
                    ?: return SkillResult.Error("Поддерживаются только http(s) URL: $raw")
                val download = BrowserDownloads.enqueue(context, url)
                    ?: return SkillResult.Error("Не удалось начать загрузку: $url")
                SkillResult.Success(
                    "⬇️ Загрузка началась: ${download.fileName}\n${download.path}",
                    mapOf(
                        "id" to download.id,
                        "file_name" to download.fileName,
                        "path" to download.path
                    ),
                    ResponseType.TEXT
                )
            }
            else -> SkillResult.Error("Неизвестная команда браузера: $command")
        }
    }

    private fun formatTime(timestamp: Long): String =
        SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(timestamp))

    private fun downloadEmoji(status: String): String = when {
        status.contains("готов", ignoreCase = true) -> "✅"
        status.contains("ошиб", ignoreCase = true) -> "❌"
        else -> "⏳"
    }

    private suspend fun openDom(params: Map<String, Any>): SkillResult {
        val raw = stringParam(params, "url")
            ?: stringParam(params, "target")
            ?: return SkillResult.Error("Укажите url для dom_open")
        val url = normalizeUrl(raw)
            ?: return SkillResult.Error("Поддерживаются только http(s) URL: $raw")
        if (BrowserSessionController.isActive()) {
            val loaded = BrowserSessionController.loadUrl(url)
            val ready = loaded && BrowserSessionController.awaitReady(15_000)
            return if (ready) {
                SkillResult.Success(
                    "DOM-сеанс: $url",
                    mapOf("url" to url, "active" to true),
                    ResponseType.TEXT
                )
            } else {
                SkillResult.Error("Страница не загрузилась за 15 секунд: $url")
            }
        }

        val intent = BrowserSessionActivity.intent(context, url)
        var launched = false
        if (PaiApplication.isForeground) {
            try {
                context.startActivity(intent)
                launched = true
            } catch (_: Exception) {
                launched = false
            }
        }
        if (!launched) {
            postOpenNotification(url, intent)
        }
        val ready = BrowserSessionController.awaitReady(20_000)
        return if (ready) {
            SkillResult.Success(
                "DOM-сеанс открыт: $url",
                mapOf("url" to url, "active" to true),
                ResponseType.TEXT
            )
        } else {
            SkillResult.Error(
                "DOM-сеанс подготовлен, но окно не открылось. Нажмите уведомление «PAI Browser», затем повторите dom_snapshot.",
                details = "Android ограничивает запуск Activity из фона. Уведомление уже показано."
            )
        }
    }

    private fun postOpenNotification(url: String, intent: Intent) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            manager.getNotificationChannel(CHANNEL_ID) == null
        ) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "PAI Browser",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }
        val pending = PendingIntent.getActivity(
            context,
            url.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("PAI Browser")
            .setContentText(url.take(120))
            .setStyle(NotificationCompat.BigTextStyle().bigText(url))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted; direct launch remains the only path.
        }
    }

    private fun BrowserSessionController.DomResult.toSkillResult(): SkillResult =
        if (ok) SkillResult.Success(message, data, ResponseType.TEXT)
        else SkillResult.Error(message)

    private fun stringParam(params: Map<String, Any>, key: String): String? =
        params[key]?.toString()?.trim()?.takeIf { it.isNotBlank() }

    private fun intParam(params: Map<String, Any>, key: String): Int? = when (val value = params[key]) {
        is Number -> value.toInt()
        is String -> value.toIntOrNull()
        else -> null
    }

    private fun boolParam(params: Map<String, Any>, key: String): Boolean = when (val value = params[key]) {
        is Boolean -> value
        is Number -> value.toInt() != 0
        else -> value?.toString()?.trim()?.lowercase() in setOf("true", "1", "yes", "on")
    }

    private fun status(): SkillResult {
        val browser = resolveBrowser()
        val accessibility = DeviceUiController.isConnected()
        val domActive = BrowserSessionController.isActive()
        val message = buildString {
            appendLine("Браузер: ${browser?.second ?: "не найден"}")
            appendLine("Управление экраном: ${if (accessibility) "включено" else "выключено"}")
            appendLine(
                "DOM-сеанс: " + if (domActive) {
                    "открыт (${BrowserSessionController.currentUrl()})"
                } else {
                    "закрыт"
                }
            )
            if (browser == null && !domActive) {
                append("Установите браузер или используйте DOM-режим / web_fetch.")
            }
        }.trim()
        return SkillResult.Success(
            message,
            mapOf(
                "browser_package" to (browser?.first ?: ""),
                "browser" to (browser?.second ?: ""),
                "device_ui" to accessibility,
                "dom_active" to domActive,
                "dom_url" to BrowserSessionController.currentUrl()
            ),
            ResponseType.TEXT
        )
    }

    private suspend fun open(params: Map<String, Any>): SkillResult {
        val raw = params["url"]?.toString()?.trim()
            ?: params["target"]?.toString()?.trim()
            ?: return SkillResult.Error("Укажите url")
        val url = normalizeUrl(raw)
            ?: return SkillResult.Error("Поддерживаются только http(s) URL: $raw")
        val browser = resolveBrowser()
            ?: return SkillResult.Error("На устройстве не найден браузер")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            setPackage(browser.first)
        }
        return try {
            context.startActivity(intent)
            delay(1_800)
            val current = DeviceUiController.status(context)
            val pkg = current.data["package"]?.toString().orEmpty()
            SkillResult.Success(
                "Открыл $url в ${browser.second}" +
                    if (pkg.isNotBlank() && pkg != browser.first) " (активно: $pkg)" else "",
                mapOf("url" to url, "browser" to browser.second, "package" to pkg),
                ResponseType.TEXT
            )
        } catch (e: Exception) {
            SkillResult.Error("Не удалось открыть браузер: ${e.message}")
        }
    }

    private suspend fun read(): SkillResult {
        val snapshot = DeviceUiController.snapshot(240)
        if (!snapshot.ok) return SkillResult.Error(snapshot.message)
        val json = snapshot.data["snapshot"]?.toString().orEmpty()
        val text = try {
            visibleText(json)
        } catch (e: Exception) {
            return SkillResult.Error("Не удалось разобрать страницу: ${e.message}")
        }
        if (text.isBlank()) {
            return SkillResult.Error(
                "Страница не отдала текст. Сделайте snapshot или дождитесь загрузки.",
                details = snapshot.message.take(1_000)
            )
        }
        return SkillResult.Success(
            text.take(8_000),
            mapOf(
                "text" to text.take(8_000),
                "package" to snapshot.data["package"].toString(),
                "nodes" to (snapshot.data["nodes"] ?: 0)
            ),
            ResponseType.TEXT
        )
    }

    private suspend fun snapshot(): SkillResult {
        val result = DeviceUiController.snapshot(220)
        return if (result.ok) {
            SkillResult.Success(result.message, result.data, ResponseType.TEXT)
        } else {
            SkillResult.Error(result.message)
        }
    }

    private suspend fun click(params: Map<String, Any>): SkillResult {
        val result = DeviceUiController.click(
            target = params["target"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
            index = (params["index"] as? Number)?.toInt()
                ?: params["index"]?.toString()?.toIntOrNull()
        )
        return result.toSkillResult()
    }

    private suspend fun type(params: Map<String, Any>): SkillResult {
        val value = params["value"]?.toString() ?: params["text"]?.toString()
            ?: return SkillResult.Error("Укажите value — текст для ввода")
        if (value.isEmpty()) return SkillResult.Error("Пустой текст не вводится")
        val result = DeviceUiController.type(
            target = params["target"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
            text = value,
            index = (params["index"] as? Number)?.toInt()
                ?: params["index"]?.toString()?.toIntOrNull(),
            submit = when (val raw = params["submit"]) {
                is Boolean -> raw
                is Number -> raw.toInt() != 0
                else -> raw?.toString()?.trim()?.lowercase() in setOf("true", "1", "yes")
            }
        )
        return result.toSkillResult()
    }

    private suspend fun scroll(params: Map<String, Any>): SkillResult {
        val result = DeviceUiController.scroll(
            direction = params["direction"]?.toString()?.trim() ?: "down",
            target = params["target"]?.toString()?.trim()?.takeIf { it.isNotBlank() }
        )
        return result.toSkillResult()
    }

    private suspend fun back(): SkillResult =
        DeviceUiController.global("back").toSkillResult()

    private suspend fun waitFor(params: Map<String, Any>): SkillResult {
        val target = params["target"]?.toString()?.trim()?.takeIf { it.isNotBlank() }
            ?: return SkillResult.Error("Укажите target — текст, который нужно дождаться")
        val timeout = (params["timeout_ms"] as? Number)?.toLong()
            ?: params["timeout_ms"]?.toString()?.toLongOrNull()
            ?: 8_000L
        return DeviceUiController.waitFor(target, timeout).toSkillResult()
    }

    private suspend fun screenshot(): SkillResult {
        val result = DeviceUiController.screenshot(context)
        return if (result.ok) {
            SkillResult.Success(result.message, result.data, ResponseType.TEXT)
        } else {
            SkillResult.Error(result.message)
        }
    }

    private fun visibleText(snapshotJson: String): String {
        val root = JSONObject(snapshotJson)
        val nodes = root.optJSONArray("nodes") ?: return ""
        val seen = mutableSetOf<String>()
        val lines = mutableListOf<String>()
        for (i in 0 until nodes.length()) {
            val node = nodes.optJSONObject(i) ?: continue
            val text = node.optString("text").trim()
            val desc = node.optString("desc").trim()
            for (value in listOf(text, desc)) {
                if (value.isBlank() || value == "••••••••") continue
                val key = value.lowercase()
                if (seen.add(key)) lines.add(value)
            }
        }
        return lines.joinToString("\n")
    }

    private fun normalizeUrl(raw: String): String? {
        val value = raw.trim()
        if (value.isBlank()) return null
        val candidate = if (value.startsWith("http://") || value.startsWith("https://")) {
            value
        } else if (value.contains('.') && !value.contains(' ')) {
            "https://$value"
        } else {
            return null
        }
        return try {
            val uri = Uri.parse(candidate)
            if (uri.scheme !in setOf("http", "https")) null
            else if (uri.host.isNullOrBlank()) null
            else candidate
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveBrowser(): Pair<String, String>? {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
        val candidates = try {
            context.packageManager.queryIntentActivities(intent, 0)
        } catch (_: Exception) {
            emptyList()
        }
        val preferredPackages = setOf(
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "org.mozilla.firefox",
            "org.mozilla.firefox_beta",
            "com.sec.android.app.sbrowser",
            "com.brave.browser",
            "com.microsoft.emmx"
        )
        val resolved = candidates.firstOrNull {
            val pkg = it.activityInfo?.packageName
            pkg != null && pkg in preferredPackages
        } ?: candidates.firstOrNull {
            val pkg = it.activityInfo?.packageName
            !pkg.isNullOrBlank() && pkg != "android"
        } ?: return null
        val packageName = resolved.activityInfo?.packageName ?: return null
        val label = try {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            context.packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            packageName
        }
        return packageName to label
    }

    private fun DeviceUiController.ActionResult.toSkillResult(): SkillResult =
        if (ok) SkillResult.Success(message, data, ResponseType.TEXT)
        else SkillResult.Error(message)

    companion object {
        private const val CHANNEL_ID = "browser_session"
        private const val NOTIFICATION_ID = 7101

        private val DOM_COMMANDS = setOf(
            "dom_open", "dom_snapshot", "dom_read", "dom_click", "dom_type",
            "dom_extract", "dom_back", "dom_forward", "dom_reload", "dom_wait",
            "dom_close", "dom_tabs", "dom_tab_new", "dom_tab_switch", "dom_tab_close"
        )

        private val STORE_COMMANDS = setOf(
            "history", "bookmarks", "bookmark_add", "bookmark_remove",
            "bookmark_open", "downloads", "download"
        )

        private val COMMANDS = setOf(
            "status", "open", "read", "snapshot", "click", "type",
            "scroll", "back", "wait", "screenshot"
        ) + DOM_COMMANDS + STORE_COMMANDS
    }
}
