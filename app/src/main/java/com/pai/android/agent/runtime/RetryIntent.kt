package com.pai.android.agent.runtime

data class RetryIntentResult(
    val isRetry: Boolean,
    val residualInstruction: String = ""
)

/**
 * Определяет просьбу повторить предыдущую задачу этого чата.
 *
 * Это не «точное совпадение одной фразы»: поддерживаются разные формы
 * («ещё раз», «снова», «заново», «повтори», «сделай ещё попытку»,
 * «попробуй снова», «давай по новой», retry/try again). Если в сообщении есть
 * уточнение, оно возвращается отдельно и добавляется к исходной задаче.
 */
object RetryIntent {

    private val markers = listOf(
        Regex("""\bещ[её]\s+раз\b""", RegexOption.IGNORE_CASE),
        Regex("""\bснова\b""", RegexOption.IGNORE_CASE),
        Regex("""\bзаново\b""", RegexOption.IGNORE_CASE),
        Regex("""\bповтори(те)?\b""", RegexOption.IGNORE_CASE),
        Regex("""\bповтор(ить|и)?\b""", RegexOption.IGNORE_CASE),
        Regex("""\bretry\b""", RegexOption.IGNORE_CASE),
        Regex("""\btry\s+again\b""", RegexOption.IGNORE_CASE),
        Regex("""\bagain\b""", RegexOption.IGNORE_CASE),
        Regex("""\bещ[её]\s+попытк\w*""", RegexOption.IGNORE_CASE),
        Regex("""\bследующ\w*\s+попытк\w*""", RegexOption.IGNORE_CASE),
        Regex("""\bпопробуй(те)?\s+(ещ[её]|снова)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bпопытайся(тесь)?\s+(ещ[её]|снова)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bдавай(те)?\s+(ещ[её]|снова)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bпо\s+новой\b""", RegexOption.IGNORE_CASE)
    )

    fun analyze(query: String): RetryIntentResult {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || trimmed.length > 300) return RetryIntentResult(false)
        val matched = markers.any { it.containsMatchIn(trimmed) }
        if (!matched) return RetryIntentResult(false)
        var residual = trimmed
        for (marker in markers) {
            residual = marker.replace(residual, " ")
        }
        residual = residual
            .replace(Regex("""[,.!?;:]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return RetryIntentResult(true, residual)
    }

    fun matches(query: String): Boolean = analyze(query).isRetry
}
