package com.pai.android.agent.skills.email

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Разбор периода в запросах к почте и очистка текстового запроса.
 *
 * Примеры: «письма за сегодня», «что пришло вчера», «за последние 7 дней»,
 * «письма за 05.12.2026». Чистая логика, покрыта unit-тестами.
 */
object EmailQueryParser {

    data class Period(
        val start: Date,
        val end: Date,
        val label: String,
        val matched: String
    )

    private val GENERIC_WORDS = setOf(
        "письма", "письмо", "письме", "письмам", "письмах", "почта", "почте", "почту",
        "почты", "ящик", "ящике", "ящика", "email", "e-mail", "mail", "inbox",
        "покажи", "показать", "какие", "какое", "что", "есть", "были", "было",
        "новые", "новое", "новых", "непрочитанные", "непрочитанных", "прочитанные",
        "пришло", "пришли", "пришло", "мне", "пожалуйста", "плиз", "все", "всё",
        "за", "в", "на", "от", "по", "и", "с", "за", "the", "my", "emails", "email",
        "inbox", "show", "what", "are", "did", "i", "get", "received", "new", "unread"
    )

    private val EXPLICIT_DATE = Regex("""\b(\d{2})\.(\d{2})\.(\d{4})\b""")
    private val SHORT_DATE = Regex("""\b(\d{2})\.(\d{2})\b""")
    private val ISO_DATE = Regex("""\b(\d{4})-(\d{2})-(\d{2})\b""")
    private val LAST_N_DAYS = Regex(
        """(?:за\s+)?(?:последн[\p{L}\p{N}]*\s+)?(\d+)\s*(?:дн[\p{L}\p{N}]*|день|days?)""",
        RegexOption.IGNORE_CASE
    )
    private val LAST_N_HOURS = Regex(
        """(?:за\s+)?(?:последн[\p{L}\p{N}]*\s+)?(\d+)\s*(?:час[\p{L}\p{N}]*|hours?)""",
        RegexOption.IGNORE_CASE
    )

    fun parsePeriod(query: String, now: Date = Date()): Period? {
        val lower = query.lowercase(Locale.ROOT).replace('ё', 'е')

        EXPLICIT_DATE.find(lower)?.let { match ->
            val date = runCatching {
                SimpleDateFormat("dd.MM.yyyy", Locale.ROOT).apply { isLenient = false }
                    .parse(match.value)
            }.getOrNull()
            if (date != null) {
                return dayPeriod(date, match.value, lower, now)
            }
        }
        SHORT_DATE.find(lower)?.let { match ->
            val year = Calendar.getInstance().apply { time = now }.get(Calendar.YEAR)
            val date = runCatching {
                SimpleDateFormat("dd.MM.yyyy", Locale.ROOT).apply { isLenient = false }
                    .parse("${match.value}.$year")
            }.getOrNull()
            if (date != null) {
                val adjusted = if (date.after(now) && !sameDay(date, now)) {
                    Calendar.getInstance().apply {
                        time = date
                        add(Calendar.YEAR, -1)
                    }.time
                } else {
                    date
                }
                return dayPeriod(adjusted, match.value, lower, now)
            }
        }
        ISO_DATE.find(lower)?.let { match ->
            val date = runCatching {
                SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { isLenient = false }
                    .parse(match.value)
            }.getOrNull()
            if (date != null) {
                return dayPeriod(date, match.value, lower, now)
            }
        }

        LAST_N_HOURS.find(lower)?.let { match ->
            val hours = match.groupValues[1].toIntOrNull()?.coerceIn(1, 24 * 30) ?: return@let
            val start = Date(now.time - hours * 3_600_000L)
            return Period(
                start = start,
                end = now,
                label = "за последние $hours ч",
                matched = match.value
            )
        }
        LAST_N_DAYS.find(lower)?.let { match ->
            val days = match.groupValues[1].toIntOrNull()?.coerceIn(1, 365) ?: return@let
            val cal = Calendar.getInstance().apply {
                time = now
                add(Calendar.DAY_OF_YEAR, -(days - 1))
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            return Period(
                start = cal.time,
                end = now,
                label = "за последние $days дн.",
                matched = match.value
            )
        }

        if (containsAny(lower, "сегодня", "today", "сегодняшн")) {
            return dayPeriod(now, "сегодня", lower, now)
        }
        if (containsAny(lower, "вчера", "yesterday")) {
            val cal = Calendar.getInstance().apply {
                time = now
                add(Calendar.DAY_OF_YEAR, -1)
            }
            return dayPeriod(cal.time, "вчера", lower, now)
        }
        if (containsAny(
                lower, "за неделю", "на этой неделе", "за эту неделю",
                "эту неделю", "текущую неделю", "this week", "past week", "week"
            )
        ) {
            val cal = Calendar.getInstance().apply {
                time = now
                add(Calendar.DAY_OF_YEAR, -6)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val phrase = listOf(
                "за эту неделю", "за неделю", "на этой неделе", "эту неделю",
                "текущую неделю", "this week", "past week", "week"
            ).firstOrNull { lower.contains(it) } ?: "week"
            return Period(cal.time, now, "за 7 дней", phrase)
        }
        if (containsAny(
                lower, "за месяц", "в этом месяце", "за этот месяц",
                "этот месяц", "текущий месяц", "this month", "past month", "month"
            )
        ) {
            val cal = Calendar.getInstance().apply {
                time = now
                add(Calendar.DAY_OF_YEAR, -29)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val phrase = listOf(
                "за этот месяц", "за месяц", "в этом месяце", "этот месяц",
                "текущий месяц", "this month", "past month", "month"
            ).firstOrNull { lower.contains(it) } ?: "month"
            return Period(cal.time, now, "за 30 дней", phrase)
        }
        return null
    }

    /**
     * Убирает из запроса период и служебные слова. Остаются только значимые
     * слова для поиска по отправителю/теме. Если ничего не осталось — "".
     */
    fun textQuery(query: String, now: Date = Date()): String {
        val period = parsePeriod(query, now)
        var text = if (period != null) {
            query.replace(period.matched, " ", ignoreCase = true)
        } else {
            query
        }
        text = text
            .replace(EXPLICIT_DATE, " ")
            .replace(ISO_DATE, " ")
            .replace(SHORT_DATE, " ")
            .replace(LAST_N_DAYS, " ")
            .replace(LAST_N_HOURS, " ")
            .replace(Regex("[^\\p{L}\\p{N}@._-]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        val words = text.split(' ').filter { it.isNotBlank() }
        val meaningful = words.filter { word ->
            val normalized = word.lowercase(Locale.ROOT).replace('ё', 'е')
            normalized !in GENERIC_WORDS
        }
        return meaningful.joinToString(" ")
    }

    fun matchesText(query: String, haystack: String, now: Date = Date()): Boolean {
        val text = textQuery(query, now)
        return matchesTokens(text, haystack)
    }

    /** Значимые токены для SQL-поиска по локальному индексу. */
    fun searchTerms(query: String, now: Date = Date()): List<String> =
        textQuery(query, now)
            .lowercase(Locale.ROOT)
            .replace('ё', 'е')
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .distinct()

    /** Совпадение уже очищенного текстового запроса с отправителем/темой. */
    fun matchesTokens(query: String, haystack: String): Boolean {
        if (query.isBlank()) return true
        val normalizedHaystack = haystack.lowercase(Locale.ROOT).replace('ё', 'е')
        return query.lowercase(Locale.ROOT)
            .replace('ё', 'е')
            .split(' ')
            .filter { it.isNotBlank() }
            .all { token ->
                normalizedHaystack.contains(token) ||
                    (token.length >= 4 && normalizedHaystack.contains(token.take(4)))
            }
    }

    fun parseDate(raw: String?, now: Date = Date()): Date? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        val patterns = listOf(
            "yyyy-MM-dd" to value,
            "dd.MM.yyyy" to value,
            "dd.MM" to "$value.${Calendar.getInstance().apply { time = now }.get(Calendar.YEAR)}"
        )
        for ((pattern, candidate) in patterns) {
            val date = runCatching {
                SimpleDateFormat(pattern, Locale.ROOT).apply { isLenient = false }.parse(candidate)
            }.getOrNull()
            if (date != null) return date
        }
        return null
    }

    fun endOfDay(date: Date): Date {
        val cal = Calendar.getInstance().apply {
            time = date
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }
        return cal.time
    }

    fun startOfDay(date: Date): Date {
        val cal = Calendar.getInstance().apply {
            time = date
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.time
    }

    private fun dayPeriod(
        date: Date,
        label: String,
        source: String,
        now: Date
    ): Period {
        val cal = Calendar.getInstance().apply {
            time = date
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val start = cal.time
        cal.set(Calendar.HOUR_OF_DAY, 23)
        cal.set(Calendar.MINUTE, 59)
        cal.set(Calendar.SECOND, 59)
        cal.set(Calendar.MILLISECOND, 999)
        val end = if (label == "сегодня") now else cal.time
        val matched = when {
            label == "сегодня" && source.contains("today") -> "today"
            label == "сегодня" -> "сегодня"
            label == "вчера" && source.contains("yesterday") -> "yesterday"
            label == "вчера" -> "вчера"
            else -> label
        }
        return Period(start, end, label, matched)
    }

    private fun containsAny(value: String, vararg needles: String): Boolean =
        needles.any { value.contains(it) }

    private fun sameDay(first: Date, second: Date): Boolean {
        val a = Calendar.getInstance().apply { time = first }
        val b = Calendar.getInstance().apply { time = second }
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    }
}
