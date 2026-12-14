package com.pai.android.ui.diagrams

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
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
 * Локальный рендер D2 через WebView и bundled @d2lang/d2 (WASM).
 * Ассеты отдаются через https-origin, чтобы ES-модули и worker работали.
 */
class D2LocalRenderer(private val context: Context) {

    companion object {
        private const val ORIGIN = "https://appassets.androidplatform.net/assets/d2/"
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun render(code: String, dark: Boolean): String? = withContext(Dispatchers.Main) {
        var webView: WebView? = null
        try {
            withTimeoutOrNull(45_000) {
                suspendCancellableCoroutine { continuation ->
                    val finished = AtomicBoolean(false)
                    val view = WebView(context)
                    webView = view
                    view.setBackgroundColor(Color.TRANSPARENT)
                    view.settings.javaScriptEnabled = true
                    view.settings.domStorageEnabled = true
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
                        "PaiD2"
                    )
                    view.webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView,
                            request: WebResourceRequest
                        ): WebResourceResponse? {
                            val url = request.url.toString()
                            if (!url.startsWith(ORIGIN)) return null
                            val name = url.substringAfterLast('/').substringBefore('?')
                            return try {
                                val stream = context.assets.open("d2/$name")
                                val mime = when {
                                    name.endsWith(".js") -> "text/javascript"
                                    name.endsWith(".html") -> "text/html"
                                    name.endsWith(".json") -> "application/json"
                                    else -> "application/octet-stream"
                                }
                                WebResourceResponse(mime, "UTF-8", stream)
                            } catch (e: Exception) {
                                WebResourceResponse("text/plain", "UTF-8", null)
                            }
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            val js = """
                                (function wait() {
                                  if (window.paiReady) {
                                    renderD2(${JSONObject.quote(code)}, $dark);
                                  } else {
                                    setTimeout(wait, 120);
                                  }
                                })();
                            """.trimIndent()
                            view.evaluateJavascript(js, null)
                        }
                    }
                    view.loadUrl(ORIGIN + "render.html")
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
