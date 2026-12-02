package com.pai.android.agent.runtime

/**
 * Пользователь не начинает новую задачу, а говорит, что предыдущий
 * результат не тот. В отличие от retry («попробуй ещё раз»), здесь есть
 * явное указание на подмену задачи: «я просил другое», «задача другая»,
 * «код не нужен».
 *
 * Срабатывает только при наличии последней завершённой задачи в этом же
 * чате; сама формулировка без такого указания остаётся обычным вопросом.
 */
object CorrectionIntent {

    private val markers = listOf(
        Regex("""задач[аи]\s+(была\s+)?друг[а-яё]*""", RegexOption.IGNORE_CASE),
        Regex("""другая\s+задач[а-яё]*""", RegexOption.IGNORE_CASE),
        Regex("""я\s+(же\s+)?просил[а-яё]*\s+не\s+(это|то)(?![\p{L}])""", RegexOption.IGNORE_CASE),
        Regex("""я\s+не\s+это\s+просил[а-яё]*""", RegexOption.IGNORE_CASE),
        Regex("""ты\s+(сделал|прислал|прислала|выполнил)[а-яё]*\s+не\s+то(?![\p{L}])""", RegexOption.IGNORE_CASE),
        Regex("""(это\s+)?не\s+то(?![\p{L}])""", RegexOption.IGNORE_CASE),
        Regex("""код\s+не\s+нужен""", RegexOption.IGNORE_CASE),
        Regex("""неправильн[а-яё]*\s+понял[а-яё]*""", RegexOption.IGNORE_CASE),
        Regex("""не\s+выполнил[а-яё]*\s+(мою\s+)?задач[а-яё]*""", RegexOption.IGNORE_CASE),
        Regex("""\bwrong\s+task\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdifferent\s+task\b""", RegexOption.IGNORE_CASE),
        Regex("""\bnot\s+what\s+i\s+asked\b""", RegexOption.IGNORE_CASE),
        Regex("""\bi\s+asked\s+for\b.*\bnot\b""", RegexOption.IGNORE_CASE),
        Regex("""\bwhy\s+did\s+you\s+send\s+(me\s+)?code\b""", RegexOption.IGNORE_CASE),
        Regex("""\bcode\s+(is\s+)?not\s+needed\b""", RegexOption.IGNORE_CASE),
        Regex("""\byou\s+misunderstood\b""", RegexOption.IGNORE_CASE)
    )

    fun matches(query: String): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || trimmed.length > 300) return false
        return markers.any { it.containsMatchIn(trimmed) }
    }
}
