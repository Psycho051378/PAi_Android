package com.pai.android.agent.runtime

/**
 * Короткие фразы «повтори» относятся к предыдущей задаче этого чата,
 * а не к активному проекту или случайной теме.
 */
object RetryIntent {

    private val regex = Regex(
        """^\s*(попробуй(те)?\s+(ещ[её]\s+)?раз|ещ[её]\s+раз|повтори(те)?|try\s+again|retry)\s*[.!?]*\s*$""",
        RegexOption.IGNORE_CASE
    )

    fun matches(query: String): Boolean = regex.matches(query.trim())
}
