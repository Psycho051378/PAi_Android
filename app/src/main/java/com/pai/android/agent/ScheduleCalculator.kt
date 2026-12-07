package com.pai.android.agent

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Чистый расчёт расписания без Android и без побочных эффектов.
 *
 * Поддерживаются те же форматы, что исторически использовал TaskScheduler:
 * - `HH:mm` — ежедневно;
 * - `Mon HH:mm` — еженедельно (Mon..Sun);
 * - `DD HH:mm` — ежемесячно;
 * - `YYYY-MM-DD HH:mm` — однократно;
 * - несколько значений через запятую.
 *
 * Основной инвариант: задача считается созревшей, если ближайшее occurrence
 * после `max(lastRunAt, createdAt)` уже наступило. Это даёт catch-up после
 * сна/перезапуска, но не запускает задачу повторно в тот же день.
 */
object ScheduleCalculator {

    sealed interface Rule {
        data class Daily(val hour: Int, val minute: Int) : Rule
        data class Weekly(val dayOfWeek: Int, val hour: Int, val minute: Int) : Rule
        data class Monthly(val dayOfMonth: Int, val hour: Int, val minute: Int) : Rule
        data class OneTime(
            val year: Int,
            val month: Int, // 1..12
            val day: Int,
            val hour: Int,
            val minute: Int
        ) : Rule
    }

    private val dayNames = mapOf(
        "SUN" to Calendar.SUNDAY,
        "MON" to Calendar.MONDAY,
        "TUE" to Calendar.TUESDAY,
        "WED" to Calendar.WEDNESDAY,
        "THU" to Calendar.THURSDAY,
        "FRI" to Calendar.FRIDAY,
        "SAT" to Calendar.SATURDAY
    )

    fun parse(cronExpression: String): List<Rule> {
        if (cronExpression.isBlank()) return emptyList()
        return cronExpression.split(",")
            .mapNotNull { parsePart(it.trim()) }
    }

    private fun parsePart(raw: String): Rule? {
        val parts = raw.split(" ").filter { it.isNotBlank() }
        return when (parts.size) {
            1 -> {
                val (hour, minute) = parseTime(parts[0]) ?: return null
                Rule.Daily(hour, minute)
            }
            2 -> {
                val (hour, minute) = parseTime(parts[1]) ?: return null
                val first = parts[0]
                when {
                    DATE_REGEX.matches(first) -> {
                        val (y, m, d) = first.split("-").map { it.toInt() }
                        Rule.OneTime(y, m, d, hour, minute)
                    }
                    dayNames.containsKey(first.uppercase(Locale.US)) -> {
                        Rule.Weekly(dayNames.getValue(first.uppercase(Locale.US)), hour, minute)
                    }
                    else -> {
                        val day = first.toIntOrNull() ?: return null
                        if (day !in 1..31) return null
                        Rule.Monthly(day, hour, minute)
                    }
                }
            }
            else -> null
        }
    }

    private fun parseTime(raw: String): Pair<Int, Int>? {
        val normalized = raw.replace('.', ':')
        val pieces = normalized.split(":")
        if (pieces.size != 2) return null
        val hour = pieces[0].toIntOrNull() ?: return null
        val minute = pieces[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour to minute
    }

    /**
     * Ближайший запуск после `lastRunAt`/`createdAt` (а не после `now`):
     * так мы умеем догонять пропущенный запуск.
     */
    fun nextRunAt(
        task: ScheduledTask,
        now: Long,
        zone: TimeZone = TimeZone.getDefault()
    ): Long? {
        // Retry важнее обычного расписания: сначала повторяем упавший запуск.
        if (task.nextRetryAt > 0) return task.nextRetryAt
        if (task.isInterval) {
            val base = task.lastRunAt.takeIf { it > 0 }
                ?: task.createdAt.takeIf { it > 0 }
                ?: now
            return base + task.intervalMinutes.coerceAtLeast(1) * 60_000L
        }
        val rules = parse(task.cronExpression)
        if (rules.isEmpty()) return null
        val base = maxOf(
            task.lastRunAt.takeIf { it > 0 } ?: 0L,
            task.createdAt.takeIf { it > 0 } ?: 0L
        ).takeIf { it > 0 } ?: now
        return rules.mapNotNull { nextForRule(it, base, zone) }.minOrNull()
    }

    fun isDue(
        task: ScheduledTask,
        now: Long,
        zone: TimeZone = TimeZone.getDefault()
    ): Boolean {
        if (!task.enabled) return false
        // Пока висит фоновое подтверждение, не запускаем задачу ещё раз.
        if (task.lastStatus == "AWAITING_APPROVAL") return false
        val next = nextRunAt(task, now, zone) ?: return false
        return next <= now
    }

    /** Однократная задача больше не имеет будущих occurrence. */
    fun isExpiredOneTime(
        task: ScheduledTask,
        now: Long,
        zone: TimeZone = TimeZone.getDefault()
    ): Boolean {
        if (task.isInterval) return false
        if (task.nextRetryAt > 0) return false
        val rules = parse(task.cronExpression)
        if (rules.isEmpty() || rules.any { it !is Rule.OneTime }) return false
        return nextRunAt(task, now, zone) == null
    }

    private fun nextForRule(rule: Rule, after: Long, zone: TimeZone): Long? =
        when (rule) {
            is Rule.Daily -> nextDaily(rule.hour, rule.minute, after, zone)
            is Rule.Weekly -> nextWeekly(rule.dayOfWeek, rule.hour, rule.minute, after, zone)
            is Rule.Monthly -> nextMonthly(rule.dayOfMonth, rule.hour, rule.minute, after, zone)
            is Rule.OneTime -> nextOneTime(rule, after, zone)
        }

    private fun nextDaily(hour: Int, minute: Int, after: Long, zone: TimeZone): Long {
        val base = Calendar.getInstance(zone).apply { timeInMillis = after }
        val candidate = base.clone() as Calendar
        candidate.set(Calendar.HOUR_OF_DAY, hour)
        candidate.set(Calendar.MINUTE, minute)
        candidate.set(Calendar.SECOND, 0)
        candidate.set(Calendar.MILLISECOND, 0)
        if (candidate.timeInMillis <= after) candidate.add(Calendar.DAY_OF_YEAR, 1)
        return candidate.timeInMillis
    }

    private fun nextWeekly(
        dayOfWeek: Int,
        hour: Int,
        minute: Int,
        after: Long,
        zone: TimeZone
    ): Long {
        val base = Calendar.getInstance(zone).apply { timeInMillis = after }
        val candidate = base.clone() as Calendar
        candidate.set(Calendar.HOUR_OF_DAY, hour)
        candidate.set(Calendar.MINUTE, minute)
        candidate.set(Calendar.SECOND, 0)
        candidate.set(Calendar.MILLISECOND, 0)
        var delta = (dayOfWeek - candidate.get(Calendar.DAY_OF_WEEK) + 7) % 7
        if (delta == 0 && candidate.timeInMillis <= after) delta = 7
        candidate.add(Calendar.DAY_OF_YEAR, delta)
        return candidate.timeInMillis
    }

    private fun nextMonthly(
        dayOfMonth: Int,
        hour: Int,
        minute: Int,
        after: Long,
        zone: TimeZone
    ): Long? {
        val base = Calendar.getInstance(zone).apply { timeInMillis = after }
        val baseYear = base.get(Calendar.YEAR)
        val baseMonth = base.get(Calendar.MONTH)
        for (i in 0..36) {
            val candidate = Calendar.getInstance(zone).apply {
                clear()
                set(baseYear, baseMonth + i, 1, hour, minute, 0)
                set(Calendar.DAY_OF_MONTH, dayOfMonth)
            }
            // Calendar lenient: 31 февраля превращается в март. Пропускаем
            // такие месяцы, чтобы не было неожиданного запуска.
            if (candidate.get(Calendar.DAY_OF_MONTH) != dayOfMonth) continue
            if (candidate.timeInMillis > after) return candidate.timeInMillis
        }
        return null
    }

    private fun nextOneTime(rule: Rule.OneTime, after: Long, zone: TimeZone): Long? {
        val candidate = Calendar.getInstance(zone).apply {
            clear()
            set(rule.year, rule.month - 1, rule.day, rule.hour, rule.minute, 0)
        }
        return candidate.timeInMillis.takeIf { it > after }
    }

    private val DATE_REGEX = Regex("""\d{4}-\d{2}-\d{2}""")
}
