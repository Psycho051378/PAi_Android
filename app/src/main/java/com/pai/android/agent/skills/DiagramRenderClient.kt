package com.pai.android.agent.skills

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Проверка диаграммы настоящим рендерером Kroki.
 *
 * Локальная проверка ловит только грубые ошибки вроде Kotlin-кода вместо
 * Mermaid. Kroki же компилирует схему и возвращает понятную ошибку синтаксиса,
 * которую можно передать модели для автоматического исправления.
 */
class DiagramRenderClient {

    sealed class Check {
        data object Valid : Check()
        data class Invalid(val error: String) : Check()
        data class Unavailable(val error: String) : Check()
    }

    companion object {
        private val JSON_TEXT = "text/plain; charset=utf-8".toMediaType()
        private val HTTP by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .callTimeout(35, TimeUnit.SECONDS)
                .build()
        }
    }

    suspend fun check(kind: DiagramKind, code: String): Check = withContext(Dispatchers.IO) {
        val type = when (kind) {
            DiagramKind.MERMAID -> "mermaid"
            DiagramKind.PLANTUML -> "plantuml"
            DiagramKind.GRAPHVIZ -> "graphviz"
            DiagramKind.D2 -> "d2"
            DiagramKind.C4 -> "c4plantuml"
            DiagramKind.STRUCTURIZR -> "structurizr"
            DiagramKind.EXCALIDRAW -> "excalidraw"
            DiagramKind.BPMN -> "bpmn"
        }
        val request = Request.Builder()
            .url("https://kroki.io/$type/svg")
            .post(code.toRequestBody(JSON_TEXT))
            .header("Accept", "image/svg+xml")
            .header("User-Agent", "PAI-Android-Diagram/0.12.1")
            .build()
        try {
            HTTP.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val contentType = response.header("Content-Type").orEmpty()
                    if (contentType.startsWith("image/")) {
                        Check.Valid
                    } else {
                        Check.Invalid(
                            response.body?.string()?.take(800).orEmpty()
                                .ifBlank { "Рендерер вернул не изображение" }
                        )
                    }
                } else {
                    val text = runCatching { response.body?.string().orEmpty() }
                        .getOrDefault("")
                        .take(800)
                    if (response.code in 400..499) {
                        Check.Invalid(text.ifBlank { "HTTP ${response.code}" })
                    } else {
                        Check.Unavailable("HTTP ${response.code}: ${text.ifBlank { response.message }}")
                    }
                }
            }
        } catch (e: IOException) {
            Check.Unavailable(e.message ?: e.javaClass.simpleName)
        } catch (e: Exception) {
            Check.Unavailable(e.message ?: e.javaClass.simpleName)
        }
    }
}
