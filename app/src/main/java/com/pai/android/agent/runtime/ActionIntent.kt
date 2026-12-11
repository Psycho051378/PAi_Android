package com.pai.android.agent.runtime

/**
 * Дешёвое распознавание явных команд и URL до вызова планировщика.
 *
 * Нужно, чтобы короткие команды вроде «открой rbc.ru» не попадали в ветку
 * «тривиальный чат» только из-за длины строки.
 */
object ActionIntent {

    private val actionVerb = Regex(
        "(?iu)(?<![\\p{L}\\p{N}])(" +
            "открой|открыть|открывай|запусти|запустить|включи|выключи|найди|поищи|" +
            "покажи|прочитай|напиши|отправь|позвони|создай|сделай|удали|переведи|" +
            "посчитай|напомни|поставь|перейди|зайди|скачай|" +
            "open|launch|start|browse|visit|search|find|show|read|send|call|" +
            "create|make|delete|remove|translate|convert|remind|play|set" +
            ")(?![\\p{L}\\p{N}])"
    )

    private val webUrl = Regex(
        "(?iu)(?:" +
            "https?://[^\\s<>\"']+|" +
            "www\\.[^\\s<>\"']+|" +
            "(?<![\\p{L}\\p{N}])[\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)*" +
            "\\.(?:ru|com|org|net|io|dev|ai|co|me|tv|info|edu|gov|рф)" +
            "(?:/[^\\s<>\"']*)?" +
            ")"
    )

    private val filler = Regex(
        "(?iu)(?<![\\p{L}\\p{N}])(" +
            "в|во|на|сайт|сайте|сайта|страницу|страница|браузере|браузер|" +
            "пожалуйста|please|the|website|site|url|мне|эту|этот|это" +
            ")(?![\\p{L}\\p{N}])"
    )

    /** Явная команда или ссылка — короткий запрос нельзя считать болтовнёй. */
    fun isActionable(query: String): Boolean =
        actionVerb.containsMatchIn(query) || webUrl.containsMatchIn(query)

    /**
     * Самый простой случай: «открой <url>» или голая ссылка без других
     * инструкций. Тогда открываем детерминированно, без планировщика.
     */
    fun simpleOpenUrl(query: String): String? {
        val match = webUrl.find(query) ?: return null
        val url = normalize(match.value)
        val hasOpenVerb = actionVerb.containsMatchIn(query)
        val bareLink = query.trim().trim('.', ',', ';', '!', '?')
            .equals(match.value.trim(), ignoreCase = true)
        if (!hasOpenVerb && !bareLink) return null
        val leftover = query
            .removeRange(match.range)
            .replace(actionVerb, " ")
            .replace(filler, " ")
            .replace(Regex("[\\p{P}\\s]+"), "")
        return if (leftover.isBlank()) url else null
    }

    private fun normalize(raw: String): String {
        val value = raw.trim().trimEnd('.', ',', ';', '!', ')', '(', ']', '}')
        return when {
            value.startsWith("http://", ignoreCase = true) ||
                value.startsWith("https://", ignoreCase = true) -> value
            value.startsWith("www.", ignoreCase = true) -> "https://$value"
            else -> "https://$value"
        }
    }
}
