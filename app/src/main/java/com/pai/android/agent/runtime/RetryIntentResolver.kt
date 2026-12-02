package com.pai.android.agent.runtime

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Семантический fallback для retry intent, когда фраза не попала в
 * детерминированные шаблоны. Вызывается только если в этом чате есть
 * последняя FAILED/CANCELLED задача, поэтому не добавляет лишний запрос
 * к обычным сообщениям.
 */
@Singleton
class RetryIntentResolver @Inject constructor(
    private val gateway: HybridModelGateway
) {

    private val gson = Gson()
    private val mapType = object : TypeToken<Map<String, Any>>() {}.type

    suspend fun isRetry(
        currentQuery: String,
        previousQuery: String,
        previousError: String?
    ): Boolean {
        val trimmed = currentQuery.trim()
        if (trimmed.length < 4 || trimmed.length > 240) return false
        if (!gateway.cloudAvailable()) return false
        val prompt = buildString {
            appendLine("Определи, просит ли пользователь повторить предыдущую задачу или это новая задача.")
            appendLine("Предыдущая задача: ${previousQuery.take(1200)}")
            previousError?.takeIf { it.isNotBlank() }?.let {
                appendLine("Предыдущая ошибка: ${it.take(500)}")
            }
            appendLine("Новое сообщение: ${trimmed.take(800)}")
            appendLine()
            appendLine("retry=true, если смысл: «сделай ту же задачу ещё раз / попробуй иначе / продолжи её»,")
            appendLine("возможно с уточнением. retry=false, если это новая тема или другая задача.")
            appendLine("""Верни только JSON: {"retry":true|false,"reason":"..."}""")
        }
        val result = gateway.runCloud(
            prompt = prompt,
            systemPrompt = "Return only JSON for retry intent classification.",
            maxTokens = 128,
            thinkingEnabledOverride = false
        )
        val text = result.getOrNull() ?: return false
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return false
        val json: Map<String, Any> = runCatching {
            gson.fromJson<Map<String, Any>>(text.substring(start, end + 1), mapType)
        }.getOrNull() ?: return false
        return json["retry"] == true
    }
}
