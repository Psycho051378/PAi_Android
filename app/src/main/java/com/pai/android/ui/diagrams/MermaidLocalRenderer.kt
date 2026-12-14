package com.pai.android.ui.diagrams

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Локальный рендер Mermaid через WebView и bundled mermaid.min.js.
 * Код диаграммы не покидает устройство.
 */
class MermaidLocalRenderer(private val context: Context) {

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun render(code: String, dark: Boolean): String? = withContext(Dispatchers.Main) {
        var webView: WebView? = null
        try {
            withTimeoutOrNull(20_000) {
                suspendCancellableCoroutine { continuation ->
                    val finished = AtomicBoolean(false)
                    val view = WebView(context)
                    webView = view
                    view.setBackgroundColor(Color.TRANSPARENT)
                    view.settings.javaScriptEnabled = true
                    view.settings.domStorageEnabled = true
                    view.settings.allowFileAccess = true
                    view.addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onResult(svg: String) {
                                if (finished.compareAndSet(false, true)) {
                                    continuation.resume(svg.takeIf { it.isNotBlank() })
                                }
                            }

                            @JavascriptInterface
                            fun onError(message: String) {
                                if (finished.compareAndSet(false, true)) {
                                    continuation.resume(null)
                                }
                            }
                        },
                        "PaiMermaid"
                    )
                    view.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String?) {
                            val js = "renderMermaid(${JSONObject.quote(code)}, $dark);"
                            view.evaluateJavascript(js, null)
                        }
                    }
                    view.loadUrl("file:///android_asset/mermaid/render.html")
                }
            }
        } catch (e: Exception) {
            null
        } finally {
            withContext(Dispatchers.Main) {
                webView?.destroy()
            }
        }
    }
}
