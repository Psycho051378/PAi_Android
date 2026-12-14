package com.pai.android.agent

/**
 * Определение запланированной задачи.
 *
 * @property cronExpression — "HH:MM" (ежедневно), "dow HH:MM" (еженедельно),
 *   "DD HH:MM" (ежемесячно), "YYYY-MM-DD HH:MM" (однократно),
 *   несколько через запятую: "08:00,12:00,18:00"
 * @property intervalMinutes — если > 0, задача выполняется каждые N минут
 *   (cronExpression игнорируется). Пример: 5 = каждые 5 минут.
 * @property lastRunAt — метка времени последнего запуска (общая для cron и interval)
 * @property createdAt — момент создания; нужен, чтобы не запускать старые
 *   пропущенные задачи сразу после обновления приложения
 * @property lastStatus — SUCCESS / FAILED / RUNNING / IDLE
 * @property lastResult — последний результат для UI и диагностики
 */
data class ScheduledTask(
    val id: String,
    val name: String,
    val prompt: String,
    val cronExpression: String = "", // "HH:MM" format, пусто если interval
    val enabled: Boolean = true,
    val intervalMinutes: Int = 0,    // 0 = не интервальная
    val lastRunAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val lastStatus: String = "IDLE",
    val lastResult: String = "",
    /** Чтобы WorkManager не показывал одно и то же напоминание каждые 15 минут. */
    val lastNotifiedAt: Long = 0L,
    /** ASK_EVERY / BALANCED / FULL_AUTO — политика подтверждений для этой задачи. */
    val approvalMode: String = "BALANCED",
    /** Сколько раз задача уже падала подряд. */
    val attempts: Int = 0,
    /** Максимум попыток, включая первый запуск. */
    val maxAttempts: Int = 3,
    /** Если > 0 — следующий запуск является retry, а не обычным расписанием. */
    val nextRetryAt: Long = 0L
) {
    val isInterval: Boolean get() = intervalMinutes > 0

    companion object {
        val DEFAULT_TASKS = listOf(
            ScheduledTask(
                id = "daily_monitoring",
                name = "Ежедневный дайджест",
                prompt = "Выполни анализ мировых новостей за предыдущие сутки. Используй BBC News, Reuters, AP News, The Guardian. Сформируй структурированную сводку: главные события, региональные акценты, экономика и технологии. Нейтральный тон.",
                cronExpression = "09:00"
            ),
            ScheduledTask(
                id = "daily_summary",
                name = "Вечернее резюме",
                prompt = "Составь краткое резюме дня: ключевые события, выводы",
                cronExpression = "21:00"
            ),
            ScheduledTask(
                id = "heartbeat",
                name = "Heartbeat",
                prompt = "Check current weather and top news. If anything notable requires attention, prepare a brief 1-2 sentence summary. Otherwise respond with 'OK'.",
                cronExpression = "08:00,09:00,10:00,11:00,12:00,13:00,14:00,15:00,16:00,17:00,18:00,19:00,20:00,21:00,22:00",
                // Дорогая задача (LLM + сеть каждый час). Не включаем сама по
                // себе: пользователь может включить её в настройках.
                enabled = false
            )
        )
    }
}
