package com.pai.android.agent.rag

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class RagExtraction(
    val text: String? = null,
    val format: String? = null,
    val truncated: Boolean = false,
    val error: String? = null
) {
    val success: Boolean get() = text != null && error == null
}

/**
 * Извлекает текст из PDF/DOCX/XLSX через встроенный Python.
 *
 * PyPDF2, python-docx и openpyxl уже входят в APK. Извлечение ограничено
 * по времени и объёму: плохой PDF не должен подвешивать индексацию.
 */
@Singleton
class RagDocumentExtractor @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        const val MAX_EXTRACT_CHARS = 250_000
        private const val TIMEOUT_SECONDS = 45L
    }

    suspend fun extract(file: File): RagExtraction = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext RagExtraction(error = "Файл не найден")
        try {
            if (!Python.isStarted()) {
                Python.start(AndroidPlatform(context))
            }
        } catch (e: Exception) {
            return@withContext RagExtraction(
                error = "Python недоступен: ${e.message ?: e.javaClass.simpleName}"
            )
        }

        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "rag-extract").apply { isDaemon = true }
        }
        val future = executor.submit(Callable {
            Python.getInstance()
                .getModule("rag_extract")
                .callAttr("extract", file.absolutePath, MAX_EXTRACT_CHARS)
                .toString()
        })

        try {
            val jsonText = future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            val json = JSONObject(jsonText)
            if (json.optString("status") != "ok") {
                return@withContext RagExtraction(
                    error = json.optString("error").ifBlank { "Не удалось извлечь текст" }
                )
            }
            var text = json.optString("text").trim()
            if (text.isBlank()) {
                return@withContext RagExtraction(
                    error = "В документе не найден текст (возможно, это скан или пустой файл)"
                )
            }
            val truncated = json.optBoolean("truncated", false)
            if (truncated) {
                text += "\n\n[текст обрезан при индексации]"
            }
            RagExtraction(
                text = text,
                format = json.optString("format").takeIf { it.isNotBlank() },
                truncated = truncated
            )
        } catch (e: TimeoutException) {
            future.cancel(true)
            RagExtraction(
                error = "Извлечение текста заняло больше $TIMEOUT_SECONDS секунд"
            )
        } catch (e: Exception) {
            val cause = e.cause
            RagExtraction(
                error = "Ошибка извлечения: ${cause?.message ?: e.message ?: e.javaClass.simpleName}"
            )
        } finally {
            executor.shutdownNow()
        }
    }
}
