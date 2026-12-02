package com.pai.android.agent

import com.google.gson.JsonParser
import com.pai.android.data.model.ContextSnapshot
import com.pai.android.data.model.Message
import com.pai.android.data.repository.AiRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * LLM-фильтр релевантности проактивных подсказок.
 *
 * Модель получает только кандидатов и компактный контекст и решает, стоит ли
 * беспокоить пользователя. Критичные подсказки (priority >= 85) не проходят
 * через фильтр: батарея и событие «через 15 минут» остаются гарантированными.
 * При ошибке провайдера все кандидаты сохраняются.
 */
@Singleton
class ProactiveRelevanceAdvisor @Inject constructor(
    private val aiRepository: AiRepository
) {

    companion object {
        private const val CACHE_TTL_MS = 30 * 60_000L
        private const val PROTECTED_PRIORITY = 85

        internal fun parseSuppressed(text: String): Set<String>? {
            val start = text.indexOf('{')
            val end = text.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return runCatching {
                val obj = JsonParser.parseString(text.substring(start, end + 1)).asJsonObject
                val array = obj.getAsJsonArray("suppress") ?: return@runCatching emptySet<String>()
                (0 until array.size()).map { array.get(it).asString }.toSet()
            }.getOrNull()
        }
    }

    private data class Decision(val keep: Boolean, val at: Long)

    private val cache = ConcurrentHashMap<String, Decision>()

    suspend fun filter(
        suggestions: List<ProactiveSuggestion>,
        snapshot: ContextSnapshot
    ): List<ProactiveSuggestion> {
        if (suggestions.isEmpty()) return suggestions
        val now = System.currentTimeMillis()
        val candidates = suggestions.filter { it.priority < PROTECTED_PRIORITY }
        val protected = suggestions.filter { it.priority >= PROTECTED_PRIORITY }
        if (candidates.isEmpty()) return suggestions

        val unknown = candidates.filter { suggestion ->
            val entry = cache[keyOf(suggestion)]
            entry == null || now - entry.at > CACHE_TTL_MS
        }

        if (unknown.isNotEmpty()) {
            val suppressed = askModel(unknown, snapshot)
            if (suppressed != null) {
                unknown.forEach { suggestion ->
                    cache[keyOf(suggestion)] = Decision(
                        keep = keyOf(suggestion) !in suppressed,
                        at = now
                    )
                }
            }
        }

        val kept = candidates.filter { suggestion ->
            cache[keyOf(suggestion)]?.takeIf { now - it.at <= CACHE_TTL_MS }?.keep ?: true
        }
        return (protected + kept).sortedByDescending { it.priority }
    }

    private suspend fun askModel(
        candidates: List<ProactiveSuggestion>,
        snapshot: ContextSnapshot
    ): Set<String>? {
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val battery = snapshot.systemInfo?.let { info ->
            "battery=${info.batteryLevel}%, charging=${info.isCharging}"
        } ?: "battery=unknown"
        val notifications = snapshot.recentNotifications.size
        val suggestionLines = candidates.joinToString("\n") {
            "- key=${keyOf(it)} | category=${it.category} | priority=${it.priority} | ${it.text}"
        }
        val prompt = """
            You are the relevance filter of a proactive Android assistant.
            Current time: $time. $battery. Buffered notifications: $notifications.
            Decide which suggestions are worth interrupting the user right now.
            Be conservative: suppress low-value, obvious, repetitive, or poorly timed items.
            Keep time-sensitive and clearly useful items. Never invent new items.
            Return ONLY JSON: {"suppress":["key1","key2"]}
            Empty array means keep all.

            Suggestions:
            $suggestionLines
        """.trimIndent()

        val result = runCatching {
            aiRepository.sendMessage(
                messages = listOf(Message.createUserMessage("proactive_relevance", prompt)),
                systemPrompt = "Return only valid JSON.",
                memoryContext = ""
            )
        }.getOrNull()?.getOrNull() ?: return null

        return parseSuppressed(result.text)
    }

    private fun keyOf(suggestion: ProactiveSuggestion): String =
        suggestion.key.ifBlank { suggestion.text }
}
