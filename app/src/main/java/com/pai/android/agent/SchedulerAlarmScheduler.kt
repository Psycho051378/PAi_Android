package com.pai.android.agent

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.pai.android.service.SchedulerAlarmReceiver
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Точное пробуждение для ближайшей задачи. WorkManager даёт только окно
 * ~15 минут, поэтому он остаётся страховкой, а не основным механизмом.
 */
@Singleton
class SchedulerAlarmScheduler @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val REQUEST_CODE = 4101
    }

    fun reschedule(tasks: List<ScheduledTask>, now: Long = System.currentTimeMillis()) {
        val next = tasks.asSequence()
            .filter { it.enabled }
            .mapNotNull { ScheduleCalculator.nextRunAt(it, now) }
            .minOrNull()

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pending = pendingIntent()
        if (next == null) {
            alarmManager.cancel(pending)
            return
        }

        val triggerAt = if (next <= now) now + 1_000L else next
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                !alarmManager.canScheduleExactAlarms()
            ) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            }
            println("SchedulerAlarm: next wakeup in ${(triggerAt - now) / 1000}s")
        } catch (e: SecurityException) {
            // Android 12+ может запретить exact alarm — остаётся WorkManager.
            println("SchedulerAlarm: exact alarm denied: ${e.message}")
        }
    }

    fun cancel() {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(pendingIntent())
    }

    private fun pendingIntent(): PendingIntent {
        val intent = Intent(context, SchedulerAlarmReceiver::class.java)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
