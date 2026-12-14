package com.pai.android.agent.browser

import android.webkit.WebView
import java.lang.ref.WeakReference
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Мост между навыком browser и видимым BrowserSessionActivity.
 *
 * Все обращения к WebView выполняются на main-потоке. Страница считается
 * недоверенным содержимым: DOM-снимок только читает, а ввод паролей запрещён.
 */
object BrowserSessionController {

    private const val MAX_PAGE_TEXT = 12_000

    @Volatile
    private var activityRef: WeakReference<BrowserSessionActivity>? = null

    @Volatile
    private var webViewRef: WeakReference<WebView>? = null

    @Volatile
    private var pageReady: Boolean = false

    @Volatile
    private var lastUrl: String = ""

    @Volatile
    private var lastTitle: String = ""

    data class DomResult(
        val ok: Boolean,
        val message: String,
        val data: Map<String, Any> = emptyMap()
    )

    data class PageInfo(
        val url: String,
        val title: String,
        val text: String
    )

    data class TabSummary(
        val index: Int,
        val title: String,
        val url: String,
        val active: Boolean
    )

    fun attach(activity: BrowserSessionActivity, webView: WebView) {
        activityRef = WeakReference(activity)
        webViewRef = WeakReference(webView)
        pageReady = false
    }

    internal fun attachActivity(activity: BrowserSessionActivity) {
        activityRef = WeakReference(activity)
    }

    internal fun attachWebView(webView: WebView) {
        webViewRef = WeakReference(webView)
    }

    internal fun setActivePage(url: String, title: String, ready: Boolean) {
        lastUrl = url
        lastTitle = title
        pageReady = ready
    }

    suspend fun tabs(): DomResult = withContext(Dispatchers.Main) {
        val activity = activityRef?.get()
            ?: return@withContext DomResult(false, "Браузер-сеанс не открыт")
        val summaries = activity.tabSummaries()
        if (summaries.isEmpty()) {
            return@withContext DomResult(false, "В браузере нет вкладок")
        }
        val message = buildString {
            appendLine("Вкладки (${summaries.size}):")
            summaries.forEach { tab ->
                appendLine(
                    "${if (tab.active) "▶" else " "} ${tab.index + 1}. " +
                        "${tab.title.ifBlank { "(без названия)" }} — ${tab.url}"
                )
            }
        }.trim()
        DomResult(
            ok = true,
            message = message,
            data = mapOf(
                "count" to summaries.size,
                "tabs" to summaries.joinToString("\n") {
                    "${it.index}\t${it.title}\t${it.url}\t${it.active}"
                }
            )
        )
    }

    suspend fun newTab(url: String?): DomResult {
        val normalized = url?.trim()?.takeIf { it.isNotBlank() }
        if (normalized != null && !normalized.startsWith("http://") &&
            !normalized.startsWith("https://")
        ) {
            return DomResult(false, "Поддерживаются только http(s) URL: $url")
        }
        val index = withContext(Dispatchers.Main) {
            activityRef?.get()?.addTab(normalized, activate = true)
        } ?: return DomResult(false, "Браузер-сеанс не открыт")
        if (normalized != null && !awaitReady(15_000)) {
            return DomResult(false, "Вкладка создана, но страница не загрузилась: $normalized")
        }
        return DomResult(
            ok = true,
            message = "Открыта вкладка ${index + 1}" +
                if (normalized != null) ": $normalized" else "",
            data = mapOf("index" to index, "url" to (normalized ?: ""))
        )
    }

    suspend fun switchTab(index: Int): DomResult = withContext(Dispatchers.Main) {
        val activity = activityRef?.get()
            ?: return@withContext DomResult(false, "Браузер-сеанс не открыт")
        val summary = activity.switchTab(index)
            ?: return@withContext DomResult(false, "Вкладка ${index + 1} не найдена")
        DomResult(
            ok = true,
            message = "Вкладка ${summary.index + 1}: ${summary.title} — ${summary.url}",
            data = mapOf(
                "index" to summary.index,
                "url" to summary.url,
                "title" to summary.title
            )
        )
    }

    suspend fun closeTab(index: Int): DomResult = withContext(Dispatchers.Main) {
        val activity = activityRef?.get()
            ?: return@withContext DomResult(false, "Браузер-сеанс не открыт")
        val closed = activity.closeTab(index)
        if (!closed) {
            DomResult(false, "Вкладка ${index + 1} не найдена")
        } else {
            DomResult(true, "Вкладка ${index + 1} закрыта")
        }
    }

    fun detach(activity: BrowserSessionActivity) {
        if (activityRef?.get() === activity) {
            activityRef = null
            webViewRef = null
            pageReady = false
        }
    }

    fun isActive(): Boolean = activityRef?.get() != null && webViewRef?.get() != null

    fun isReady(): Boolean = isActive() && pageReady

    fun currentUrl(): String = lastUrl

    fun currentTitle(): String = lastTitle

    internal fun onPageStarted(url: String) {
        lastUrl = url
        pageReady = false
    }

    internal fun onPageFinished(url: String, title: String) {
        lastUrl = url
        lastTitle = title
        pageReady = true
    }

    fun close() {
        val activity = activityRef?.get() ?: return
        activity.finish()
    }

    suspend fun awaitReady(timeoutMs: Long = 12_000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(500L, 60_000L)
        while (System.currentTimeMillis() < deadline) {
            if (isReady()) return true
            delay(200)
        }
        return isReady()
    }

    suspend fun loadUrl(url: String): Boolean = withContext(Dispatchers.Main) {
        val webView = webViewRef?.get() ?: return@withContext false
        pageReady = false
        webView.loadUrl(url)
        true
    }

    suspend fun back(): Boolean = withContext(Dispatchers.Main) {
        val webView = webViewRef?.get() ?: return@withContext false
        if (!webView.canGoBack()) return@withContext false
        webView.goBack()
        true
    }

    suspend fun forward(): Boolean = withContext(Dispatchers.Main) {
        val webView = webViewRef?.get() ?: return@withContext false
        if (!webView.canGoForward()) return@withContext false
        webView.goForward()
        true
    }

    suspend fun reload(): Boolean = withContext(Dispatchers.Main) {
        val webView = webViewRef?.get() ?: return@withContext false
        webView.reload()
        true
    }

    suspend fun snapshot(maxElements: Int = 120): DomResult = withContext(Dispatchers.Main) {
        if (!isActive()) return@withContext DomResult(false, "Браузер-сеанс не открыт")
        val json = evaluate(snapshotScript(maxElements.coerceIn(10, 200)))
            ?: return@withContext DomResult(false, "Страница не вернула DOM-снимок")
        val root = try {
            JSONObject(json)
        } catch (e: Exception) {
            return@withContext DomResult(false, "Ошибка DOM-снимка: ${e.message}")
        }
        val elements = root.optJSONArray("elements") ?: JSONArray()
        val text = root.optString("text").take(MAX_PAGE_TEXT)
        val lines = (0 until elements.length()).mapNotNull { index ->
            elements.optJSONObject(index)?.let { elementLine(it) }
        }
        val message = buildString {
            appendLine("DOM: ${root.optString("title").ifBlank { "(без заголовка)" }}")
            appendLine("URL: ${root.optString("url")}")
            appendLine("Элементов: ${elements.length()}")
            lines.take(60).forEach { appendLine(it) }
            if (lines.size > 60) append("… ещё ${lines.size - 60} элементов")
        }.trim()
        DomResult(
            ok = true,
            message = message,
            data = mapOf(
                "url" to root.optString("url"),
                "title" to root.optString("title"),
                "elements" to elements.toString(),
                "count" to elements.length(),
                "text" to text
            )
        )
    }

    suspend fun read(): DomResult = withContext(Dispatchers.Main) {
        if (!isActive()) return@withContext DomResult(false, "Браузер-сеанс не открыт")
        val json = evaluate(readScript())
            ?: return@withContext DomResult(false, "Страница не вернула текст")
        val root = try {
            JSONObject(json)
        } catch (e: Exception) {
            return@withContext DomResult(false, "Ошибка чтения страницы: ${e.message}")
        }
        val text = root.optString("text").take(MAX_PAGE_TEXT)
        DomResult(
            ok = text.isNotBlank(),
            message = if (text.isBlank()) "Страница не содержит текста" else text,
            data = mapOf(
                "url" to root.optString("url"),
                "title" to root.optString("title"),
                "text" to text
            )
        )
    }

    suspend fun click(elementId: String): DomResult = withContext(Dispatchers.Main) {
        if (!isActive()) return@withContext DomResult(false, "Браузер-сеанс не открыт")
        if (!isSafeElementId(elementId)) {
            return@withContext DomResult(false, "Некорректный element_id")
        }
        val result = evaluate(clickScript(elementId))
            ?: return@withContext DomResult(false, "Страница не ответила")
        when (result) {
            "ok" -> DomResult(true, "Нажал элемент $elementId")
            "notfound" -> DomResult(false, "Элемент $elementId не найден; сделайте dom_snapshot")
            else -> DomResult(false, "Не удалось нажать: $result")
        }
    }

    suspend fun type(
        elementId: String,
        text: String,
        submit: Boolean
    ): DomResult = withContext(Dispatchers.Main) {
        if (!isActive()) return@withContext DomResult(false, "Браузер-сеанс не открыт")
        if (!isSafeElementId(elementId)) {
            return@withContext DomResult(false, "Некорректный element_id")
        }
        val result = evaluate(typeScript(elementId, text, submit))
            ?: return@withContext DomResult(false, "Страница не ответила")
        when (result) {
            "ok" -> DomResult(
                true,
                if (submit) "Текст введён и отправлен" else "Текст введён"
            )
            "password" -> DomResult(false, "Поле пароля: ввод через агента запрещён")
            "notfound" -> DomResult(false, "Элемент $elementId не найден; сделайте dom_snapshot")
            else -> DomResult(false, "Не удалось ввести текст: $result")
        }
    }

    suspend fun extract(selector: String): DomResult = withContext(Dispatchers.Main) {
        if (!isActive()) return@withContext DomResult(false, "Браузер-сеанс не открыт")
        if (selector.isBlank()) return@withContext DomResult(false, "Укажите selector")
        val result = evaluate(extractScript(selector))
            ?: return@withContext DomResult(false, "Страница не ответила")
        DomResult(
            ok = true,
            message = result.take(MAX_PAGE_TEXT),
            data = mapOf("selector" to selector, "result" to result.take(MAX_PAGE_TEXT))
        )
    }

    suspend fun waitForText(text: String, timeoutMs: Long): DomResult {
        if (text.isBlank()) return DomResult(false, "Укажите текст для ожидания")
        val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(500L, 60_000L)
        while (System.currentTimeMillis() < deadline) {
            val page = read()
            if (page.ok && page.message.contains(text, ignoreCase = true)) {
                return DomResult(true, "Текст появился: $text")
            }
            delay(400)
        }
        return DomResult(false, "Не дождался текста: $text")
    }

    private suspend fun evaluate(script: String): String? = withContext(Dispatchers.Main) {
        val webView = webViewRef?.get() ?: return@withContext null
        suspendCancellableCoroutine { continuation ->
            try {
                webView.evaluateJavascript(script) { value ->
                    if (continuation.isActive) continuation.resume(decodeJsValue(value))
                }
            } catch (_: Exception) {
                if (continuation.isActive) continuation.resume(null)
            }
        }
    }

    /** evaluateJavascript возвращает JSON-литерал; разворачиваем его в строку. */
    private fun decodeJsValue(value: String?): String? {
        if (value == null || value == "null") return null
        return try {
            when (val parsed = JSONTokener(value).nextValue()) {
                is String -> parsed
                null -> null
                else -> parsed.toString()
            }
        } catch (_: Exception) {
            value
        }
    }

    private fun elementLine(element: JSONObject): String {
        val id = element.optString("id")
        val tag = element.optString("tag").ifBlank { "node" }
        val type = element.optString("type")
        val text = element.optString("text").take(80)
        val placeholder = element.optString("placeholder").take(60)
        val label = listOf(text, placeholder)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" / ")
            .ifBlank { "—" }
        val flags = buildList {
            if (element.optBoolean("password")) add("password")
            if (element.optBoolean("disabled")) add("disabled")
            if (element.optString("role").isNotBlank()) add(element.optString("role"))
        }.joinToString(",")
        return buildString {
            append("[$id] $tag")
            if (type.isNotBlank()) append("[$type]")
            append(": $label")
            if (flags.isNotBlank()) append(" ($flags)")
        }
    }

    private fun isSafeElementId(id: String): Boolean =
        id.isNotBlank() && id.length <= 80 && id.matches(Regex("[A-Za-z0-9_-]+"))

    private fun snapshotScript(maxElements: Int): String = """
        (function(){
          var MAX = $maxElements;
          var counter = window.__paiCounter || 0;
          var elements = [];
          var nodes = document.querySelectorAll('a,button,input,textarea,select,[role="button"],[role="link"],[onclick],[contenteditable="true"]');
          for (var i = 0; i < nodes.length && elements.length < MAX; i++) {
            var el = nodes[i];
            var rect = el.getBoundingClientRect();
            var style = window.getComputedStyle(el);
            if (rect.width < 2 || rect.height < 2) continue;
            if (style.visibility === 'hidden' || style.display === 'none') continue;
            var id = el.getAttribute('data-pai-id');
            if (!id) { id = 'pai-' + (++counter); el.setAttribute('data-pai-id', id); }
            var tag = el.tagName.toLowerCase();
            var type = (el.getAttribute('type') || '').toLowerCase();
            var value = type === 'password' ? '' : (el.value || '');
            elements.push({
              id: id,
              tag: tag,
              type: type,
              role: el.getAttribute('role') || '',
              text: (el.innerText || el.textContent || '').trim().slice(0, 160),
              name: el.getAttribute('name') || '',
              placeholder: el.getAttribute('placeholder') || '',
              href: el.href ? String(el.href).slice(0, 300) : '',
              value: String(value).slice(0, 200),
              password: type === 'password',
              checked: !!el.checked,
              disabled: !!el.disabled,
              rect: [Math.round(rect.left), Math.round(rect.top), Math.round(rect.width), Math.round(rect.height)]
            });
          }
          window.__paiCounter = counter;
          return JSON.stringify({
            url: location.href,
            title: document.title,
            elements: elements,
            text: (document.body ? document.body.innerText : '').slice(0, 6000)
          });
        })()
    """.trimIndent()

    private fun readScript(): String = """
        JSON.stringify({
          url: location.href,
          title: document.title,
          text: (document.body ? document.body.innerText : '').slice(0, $MAX_PAGE_TEXT)
        })
    """.trimIndent()

    private fun clickScript(elementId: String): String {
        val id = JSONObject.quote(elementId)
        return """
            (function(){
              var el = document.querySelector('[data-pai-id="' + $id + '"]');
              if (!el) return 'notfound';
              el.scrollIntoView({block:'center'});
              el.click();
              return 'ok';
            })()
        """.trimIndent()
    }

    private fun typeScript(elementId: String, text: String, submit: Boolean): String {
        val id = JSONObject.quote(elementId)
        val value = JSONObject.quote(text)
        return """
            (function(){
              var el = document.querySelector('[data-pai-id="' + $id + '"]');
              if (!el) return 'notfound';
              if (el.type === 'password') return 'password';
              el.focus();
              if (el.isContentEditable) {
                el.textContent = $value;
              } else {
                var proto = el.tagName === 'TEXTAREA' ? window.HTMLTextAreaElement.prototype : window.HTMLInputElement.prototype;
                var setter = Object.getOwnPropertyDescriptor(proto, 'value') ? Object.getOwnPropertyDescriptor(proto, 'value').set : null;
                if (setter) setter.call(el, $value); else el.value = $value;
              }
              el.dispatchEvent(new Event('input', {bubbles:true}));
              el.dispatchEvent(new Event('change', {bubbles:true}));
              if ($submit) {
                if (el.form && el.form.requestSubmit) el.form.requestSubmit();
                else el.dispatchEvent(new KeyboardEvent('keydown', {key:'Enter', code:'Enter', bubbles:true}));
              }
              return 'ok';
            })()
        """.trimIndent()
    }

    private fun extractScript(selector: String): String {
        val quoted = JSONObject.quote(selector)
        return """
            (function(){
              var nodes = document.querySelectorAll($quoted);
              var out = [];
              for (var i = 0; i < nodes.length && i < 200; i++) {
                var el = nodes[i];
                out.push({
                  tag: el.tagName.toLowerCase(),
                  text: (el.innerText || el.textContent || '').trim().slice(0, 500),
                  href: el.href ? String(el.href).slice(0, 300) : '',
                  value: (el.type === 'password') ? '' : String(el.value || '').slice(0, 300)
                });
              }
              return JSON.stringify(out);
            })()
        """.trimIndent()
    }
}
