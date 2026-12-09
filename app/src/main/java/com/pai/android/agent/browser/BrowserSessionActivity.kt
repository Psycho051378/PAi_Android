package com.pai.android.agent.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Видимый DOM-сеанс браузера для агента.
 *
 * Пользователь видит страницу и может войти в аккаунт вручную. Агент читает
 * DOM и действует по element_id из снимка. Пароли не читаются и не вводятся.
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

    private lateinit var webView: WebView
    private lateinit var urlBar: EditText

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 6, 8, 6)
            setBackgroundColor(Color.rgb(245, 245, 245))
        }
        val back = navButton("‹") { if (webView.canGoBack()) webView.goBack() }
        val forward = navButton("›") { if (webView.canGoForward()) webView.goForward() }
        val reload = navButton("⟳") { webView.reload() }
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
        val close = navButton("✕") { finish() }
        bar.addView(back)
        bar.addView(forward)
        bar.addView(reload)
        bar.addView(urlBar)
        bar.addView(go)
        bar.addView(close)
        root.addView(bar)

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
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
                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    url?.let {
                        BrowserSessionController.onPageStarted(it)
                        urlBar.setText(it)
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    val title = view?.title.orEmpty()
                    val current = url.orEmpty()
                    BrowserSessionController.onPageFinished(current, title)
                    if (urlBar.text.isNullOrBlank() && current.isNotBlank()) {
                        urlBar.setText(current)
                    }
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val url = request?.url?.toString().orEmpty()
                    if (!isAllowedUrl(url)) return true
                    urlBar.setText(url)
                    return false
                }
            }
        }
        root.addView(webView)
        setContentView(root)
        BrowserSessionController.attach(this, webView)

        val initial = intent?.getStringExtra(EXTRA_URL).orEmpty()
        if (initial.isNotBlank()) {
            loadSafeUrl(initial)
        } else {
            webView.loadUrl("about:blank")
        }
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

    private fun loadSafeUrl(raw: String) {
        val normalized = normalizeUrl(raw) ?: return
        urlBar.setText(normalized)
        webView.loadUrl(normalized)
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

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
        BrowserSessionController.detach(this)
        try {
            webView.stopLoading()
            webView.destroy()
        } catch (_: Exception) {
            // ignore
        }
        super.onDestroy()
    }
}
