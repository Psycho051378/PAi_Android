package com.pai.android.agent.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Видимый DOM-сеанс браузера для агента.
 *
 * Несколько вкладок, история/закладки в BrowserStore, загрузки через
 * DownloadManager. Пользователь видит страницу и может войти в аккаунт
 * вручную; агент читает DOM и действует по element_id из снимка.
 * Пароли не читаются и не вводятся.
 */
class BrowserSessionActivity : Activity() {

    companion object {
        const val EXTRA_URL = "url"

        fun intent(context: Context, url: String): Intent =
            Intent(context, BrowserSessionActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(EXTRA_URL, url)
            }
    }

    private data class Tab(
        val id: Int,
        val webView: WebView,
        var title: String = "Новая вкладка",
        var url: String = "",
        var ready: Boolean = false,
        var chip: LinearLayout? = null,
        var label: TextView? = null
    )

    private val tabs = mutableListOf<Tab>()
    private var activeIndex = -1
    private var nextTabId = 1

    private lateinit var container: FrameLayout
    private lateinit var tabBar: LinearLayout
    private lateinit var urlBar: EditText

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 6, 8, 6)
            setBackgroundColor(Color.rgb(245, 245, 245))
        }
        val back = navButton("‹") {
            activeTab()?.webView?.let { if (it.canGoBack()) it.goBack() }
        }
        val forward = navButton("›") {
            activeTab()?.webView?.let { if (it.canGoForward()) it.goForward() }
        }
        val reload = navButton("⟳") { activeTab()?.webView?.reload() }
        urlBar = EditText(this).apply {
            setSingleLine(true)
            setTextColor(Color.DKGRAY)
            hint = "https://"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val go = navButton("→") {
            val value = urlBar.text?.toString()?.trim().orEmpty()
            if (value.isNotBlank()) loadSafeUrl(value)
        }
        val newTab = navButton("＋") { addTab(null, activate = true) }
        val bookmark = navButton("☆") { toggleBookmark() }
        val close = navButton("✕") { finish() }
        bar.addView(back)
        bar.addView(forward)
        bar.addView(reload)
        bar.addView(urlBar)
        bar.addView(go)
        bar.addView(newTab)
        bar.addView(bookmark)
        bar.addView(close)
        root.addView(bar)

        val tabScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.rgb(238, 238, 238))
        }
        tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tabScroll.addView(
            tabBar,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        root.addView(
            tabScroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        container = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        root.addView(container)
        setContentView(root)
        BrowserSessionController.attachActivity(this)

        val initial = intent?.getStringExtra(EXTRA_URL).orEmpty()
        addTab(initial.ifBlank { null }, activate = true)
    }

    private fun navButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 18f
            minWidth = 0
            minimumWidth = 0
            setPadding(18, 0, 18, 0)
            setOnClickListener { onClick() }
        }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView = WebView(this).apply {
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportZoom(false)
            builtInZoomControls = false
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        webViewClient = object : WebViewClient() {
            override fun onPageStarted(
                view: WebView?,
                url: String?,
                favicon: android.graphics.Bitmap?
            ) {
                super.onPageStarted(view, url, favicon)
                val tab = tabFor(view) ?: return
                tab.ready = false
                tab.url = url.orEmpty()
                updateTabChip(tab)
                if (tab === activeTab()) {
                    BrowserSessionController.onPageStarted(tab.url)
                    urlBar.setText(tab.url)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val tab = tabFor(view) ?: return
                tab.title = view?.title.orEmpty()
                    .ifBlank { tab.title }
                    .ifBlank { "(без названия)" }
                tab.url = url.orEmpty()
                tab.ready = true
                updateTabChip(tab)
                if (tab.url.startsWith("http://") || tab.url.startsWith("https://")) {
                    BrowserStore.get(this@BrowserSessionActivity)
                        .recordVisit(tab.url, tab.title)
                }
                if (tab === activeTab()) {
                    BrowserSessionController.onPageFinished(tab.url, tab.title)
                    if (urlBar.text.isNullOrBlank() && tab.url.isNotBlank()) {
                        urlBar.setText(tab.url)
                    }
                }
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString().orEmpty()
                if (!isAllowedUrl(url)) return true
                if (tabFor(view) === activeTab()) urlBar.setText(url)
                return false
            }
        }
        setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            val download = BrowserDownloads.enqueue(
                this@BrowserSessionActivity,
                url,
                contentDisposition,
                mimeType
            )
            Toast.makeText(
                this@BrowserSessionActivity,
                if (download != null) {
                    "Загрузка: ${download.fileName}"
                } else {
                    "Не удалось начать загрузку"
                },
                Toast.LENGTH_LONG
            ).show()
        }
    }

    fun addTab(url: String?, activate: Boolean): Int {
        val tab = Tab(nextTabId++, createWebView())
        tabs.add(tab)
        container.addView(tab.webView)
        tab.webView.visibility = View.GONE
        tab.chip = createTabChip(tab)
        tabBar.addView(tab.chip)
        if (activate) switchTab(tabs.lastIndex)
        val normalized = url?.let { normalizeUrl(it) }
        if (normalized != null) {
            tab.url = normalized
            tab.webView.loadUrl(normalized)
        } else {
            tab.webView.loadUrl("about:blank")
        }
        return tabs.lastIndex
    }

    fun tabSummaries(): List<BrowserSessionController.TabSummary> =
        tabs.mapIndexed { index, tab ->
            BrowserSessionController.TabSummary(
                index = index,
                title = tab.title,
                url = tab.url,
                active = index == activeIndex
            )
        }

    fun switchTab(index: Int): BrowserSessionController.TabSummary? {
        if (index !in tabs.indices) return null
        tabs.forEach { it.webView.visibility = View.GONE }
        activeIndex = index
        val tab = tabs[index]
        tab.webView.visibility = View.VISIBLE
        BrowserSessionController.attachWebView(tab.webView)
        BrowserSessionController.setActivePage(tab.url, tab.title, tab.ready)
        urlBar.setText(tab.url)
        refreshChips()
        return BrowserSessionController.TabSummary(
            index = index,
            title = tab.title,
            url = tab.url,
            active = true
        )
    }

    fun closeTab(index: Int): Boolean {
        if (index !in tabs.indices) return false
        if (tabs.size == 1) {
            val tab = tabs.first()
            tab.webView.loadUrl("about:blank")
            tab.title = "Новая вкладка"
            tab.url = ""
            tab.ready = false
            updateTabChip(tab)
            if (index == activeIndex) {
                BrowserSessionController.setActivePage("", tab.title, false)
                urlBar.setText("")
            }
            return true
        }
        val wasActive = index == activeIndex
        val tab = tabs.removeAt(index)
        container.removeView(tab.webView)
        tab.chip?.let { tabBar.removeView(it) }
        runCatching {
            tab.webView.stopLoading()
            tab.webView.destroy()
        }
        if (wasActive) {
            activeIndex = -1
            switchTab(index.coerceAtMost(tabs.lastIndex))
        } else {
            if (index < activeIndex) activeIndex--
            refreshChips()
        }
        return true
    }

    private fun createTabChip(tab: Tab): LinearLayout {
        val chip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(4), dp(4))
            isClickable = true
            setOnClickListener {
                val index = tabs.indexOf(tab)
                if (index >= 0) switchTab(index)
            }
        }
        val label = TextView(this).apply {
            text = tab.title
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(180)
        }
        val close = TextView(this).apply {
            text = "×"
            textSize = 16f
            setPadding(dp(8), 0, dp(8), 0)
            isClickable = true
            setOnClickListener {
                val index = tabs.indexOf(tab)
                if (index >= 0) closeTab(index)
            }
        }
        chip.addView(label)
        chip.addView(close)
        tab.label = label
        return chip
    }

    private fun updateTabChip(tab: Tab) {
        tab.label?.text = tab.title.ifBlank { "Новая вкладка" }
        tab.chip?.invalidate()
    }

    private fun refreshChips() {
        tabs.forEachIndexed { index, tab ->
            tab.chip?.setBackgroundColor(
                if (index == activeIndex) Color.rgb(224, 224, 224) else Color.TRANSPARENT
            )
            tab.label?.setTypeface(
                null,
                if (index == activeIndex) Typeface.BOLD else Typeface.NORMAL
            )
        }
    }

    private fun activeTab(): Tab? = tabs.getOrNull(activeIndex)

    private fun tabFor(view: WebView?): Tab? =
        tabs.firstOrNull { it.webView === view }

    private fun loadSafeUrl(raw: String) {
        val normalized = normalizeUrl(raw) ?: return
        val tab = activeTab() ?: return
        urlBar.setText(normalized)
        tab.url = normalized
        tab.webView.loadUrl(normalized)
    }

    private fun toggleBookmark() {
        val tab = activeTab() ?: return
        if (!tab.url.startsWith("http")) {
            Toast.makeText(this, "Сначала откройте страницу", Toast.LENGTH_SHORT).show()
            return
        }
        val store = BrowserStore.get(this)
        val existing = store.findBookmark(tab.url)
        if (existing != null) {
            store.removeBookmark(existing.id)
            Toast.makeText(this, "Закладка удалена", Toast.LENGTH_SHORT).show()
        } else {
            store.addBookmark(tab.title, tab.url)
            Toast.makeText(this, "Добавлено в закладки", Toast.LENGTH_SHORT).show()
        }
    }

    private fun normalizeUrl(raw: String): String? {
        val value = raw.trim()
        if (value.isBlank()) return null
        val candidate = if (
            value.startsWith("http://") || value.startsWith("https://") ||
            value.startsWith("data:") || value == "about:blank"
        ) {
            value
        } else if (value.contains('.') && !value.contains(' ')) {
            "https://$value"
        } else {
            null
        }
        return candidate
    }

    private fun isAllowedUrl(url: String): Boolean {
        if (url == "about:blank") return true
        return try {
            val uri = Uri.parse(url)
            uri.scheme == "http" || uri.scheme == "https" || uri.scheme == "data"
        } catch (_: Exception) {
            false
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onPause() {
        tabs.forEach { runCatching { it.webView.onPause() } }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        tabs.forEach { runCatching { it.webView.onResume() } }
    }

    override fun onDestroy() {
        BrowserSessionController.detach(this)
        tabs.forEach { tab ->
            runCatching {
                tab.webView.stopLoading()
                tab.webView.destroy()
            }
        }
        tabs.clear()
        super.onDestroy()
    }
}
