package com.pai.android.agent.audio

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MeetingSegment(
    val offsetMs: Long,
    val text: String
)

/** Чистое форматирование заметок встречи, покрыто unit-тестами. */
object AudioNotes {

    fun markdown(
        title: String,
        startedAt: Long,
        durationMs: Long,
        segments: List<MeetingSegment>
    ): String = buildString {
        appendLine("# ${title.ifBlank { "Заметки встречи" }}")
        appendLine()
        appendLine("Дата: ${date(startedAt)}")
        appendLine("Длительность: ${duration(durationMs)}")
        appendLine("Фрагментов: ${segments.size}")
        appendLine()
        if (segments.isEmpty()) {
            appendLine("_Речь не распознана._")
        } else {
            appendLine("## Транскрипт")
            appendLine()
            segments.sortedBy { it.offsetMs }.forEach { segment ->
                appendLine("**[${timestamp(segment.offsetMs)}]** ${segment.text.trim()}")
                appendLine()
            }
        }
    }.trimEnd()

    fun duration(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0) / 1000)
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            "%d:%02d:%02d".format(Locale.ROOT, hours, minutes, seconds)
        } else {
            "%d:%02d".format(Locale.ROOT, minutes, seconds)
        }
    }

    fun timestamp(offsetMs: Long): String {
        val totalSeconds = (offsetMs.coerceAtLeast(0) / 1000)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "%02d:%02d".format(Locale.ROOT, minutes, seconds)
    }

    private fun date(timestamp: Long): String =
        SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(timestamp))
}
