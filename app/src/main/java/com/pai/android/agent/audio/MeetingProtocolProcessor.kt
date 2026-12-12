package com.pai.android.agent.audio

import com.pai.android.agent.audio.MeetingProtocolProcessor.ActionItem
import com.pai.android.agent.audio.MeetingProtocolProcessor.Applied
import com.pai.android.agent.audio.MeetingProtocolProcessor.Protocol
import com.pai.android.agent.ScheduledTask
import com.pai.android.agent.TaskScheduler
import com.pai.android.agent.tools.CalendarTool
import com.pai.android.data.model.Message
import com.pai.android.data.repository.AiRepository
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Превращает сырой транскрипт встречи в короткий протокол:
 * итог, решения и action items. При явной команде умеет создавать
 * одноразовые задачи и события календаря по срокам.
 *
 * Автоматически применяются только заметки; создание задач/событий
 * требует явного apply=true, чтобы встреча не плодила записи без спроса.
 */
interface MeetingProtocolProcessor {

    data class ActionItem(
        val task: String,
        val owner: String = "",
        val due: String = "",
        val priority: String = ""
    )

    data class Protocol(
        val summary: String,
        val decisions: List<String>,
        val actions: List<ActionItem>
    )

    data class Applied(
        val createdTasks: List<String> = emptyList(),
        val createdEvents: List<String> = emptyList(),
        val skipped: List<String> = emptyList()
    )

    suspend fun extract(markdown: String, language: String): Protocol?

    fun appendToMarkdown(markdown: String, protocol: Protocol, language: String): String

    suspend fun enrichFile(path: String, language: String = "ru-RU"): String?

    suspend fun apply(
        protocol: Protocol,
        notePath: String,
        createCalendar: Boolean = false,
        language: String = "ru-RU"
    ): Applied

    fun formatApplied(applied: Applied, language: String = "ru-RU"): String

    companion object {
        const val PROTOCOL_MARKER = "<!-- pai-meeting-protocol -->"
    }
}

@Singleton
class DefaultMeetingProtocolProcessor @Inject constructor(
    private val aiRepository: AiRepository,
    private val taskScheduler: TaskScheduler,
    private val calendarTool: CalendarTool
) : MeetingProtocolProcessor {

    override suspend fun extract(markdown: String, language: String): Protocol? =
        withContext(Dispatchers.IO) {
            if (markdown.isBlank()) return@withContext null
            val prompt = buildPrompt(markdown, language)
            val response = withTimeoutOrNull(60_000) {
                runCatching {
                    aiRepository.sendMessage(
                        messages = listOf(
                            Message.createSystemMessage(
                                "meeting_protocol",
                                "Ты секретарь встречи. Возвращай только валидный JSON."
                            ),
                            Message.createUserMessage("meeting_protocol", prompt)
                        ),
                        systemPrompt = "Ты секретарь встречи. Возвращай только JSON без markdown.",
                        memoryContext = ""
                    )
                }.getOrNull()
            } ?: return@withContext null
            if (!response.isSuccess) return@withContext null
            parseProtocol(response.getOrThrow().text)
        }

    override fun appendToMarkdown(
        markdown: String,
        protocol: Protocol,
        language: String
    ): String {
        if (markdown.contains(MeetingProtocolProcessor.PROTOCOL_MARKER)) return markdown
        val english = language.lowercase().startsWith("en")
        val section = buildString {
            appendLine()
            appendLine(MeetingProtocolProcessor.PROTOCOL_MARKER)
            if (english) {
                appendLine("## Meeting protocol")
                if (protocol.summary.isNotBlank()) {
                    appendLine()
                    appendLine("**Summary:** ${protocol.summary}")
                }
                if (protocol.decisions.isNotEmpty()) {
                    appendLine()
                    appendLine("### Decisions")
                    protocol.decisions.forEach { appendLine("- $it") }
                }
                if (protocol.actions.isNotEmpty()) {
                    appendLine()
                    appendLine("### Action items")
                    protocol.actions.forEach { item ->
                        appendLine(
                            "- [ ] ${item.task}" +
                                item.owner.takeIf { it.isNotBlank() }?.let { " — owner: $it" }.orEmpty() +
                                item.due.takeIf { it.isNotBlank() }?.let { " — due: $it" }.orEmpty()
                        )
                    }
                }
            } else {
                appendLine("## Протокол")
                if (protocol.summary.isNotBlank()) {
                    appendLine()
                    appendLine("**Итог:** ${protocol.summary}")
                }
                if (protocol.decisions.isNotEmpty()) {
                    appendLine()
                    appendLine("### Решения")
                    protocol.decisions.forEach { appendLine("- $it") }
                }
                if (protocol.actions.isNotEmpty()) {
                    appendLine()
                    appendLine("### Задачи")
                    protocol.actions.forEach { item ->
                        appendLine(
                            "- [ ] ${item.task}" +
                                item.owner.takeIf { it.isNotBlank() }?.let { " — ответственный: $it" }.orEmpty() +
                                item.due.takeIf { it.isNotBlank() }?.let { " — срок: $it" }.orEmpty()
                        )
                    }
                }
            }
        }
        return markdown.trimEnd() + "\n" + section
    }

    /**
     * Обогащает файл заметки протоколом. Возвращает новый markdown или null,
     * если AI недоступен/ответ не распознан.
     */
    override suspend fun enrichFile(path: String, language: String): String? =
        withContext(Dispatchers.IO) {
            val file = File(path)
            if (!file.isFile) return@withContext null
            val markdown = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                ?: return@withContext null
            val protocol = extract(markdown, language) ?: return@withContext null
            val enriched = appendToMarkdown(markdown, protocol, language)
            if (enriched != markdown) {
                runCatching { file.writeText(enriched, Charsets.UTF_8) }.getOrNull()
                    ?: return@withContext null
            }
            enriched
        }

    override suspend fun apply(
        protocol: Protocol,
        notePath: String,
        createCalendar: Boolean,
        language: String
    ): Applied = withContext(Dispatchers.IO) {
        val createdTasks = mutableListOf<String>()
        val createdEvents = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        val english = language.lowercase().startsWith("en")
        protocol.actions.forEachIndexed { index, item ->
            val title = item.task.trim()
            if (title.isBlank()) return@forEachIndexed
            val due = parseDue(item.due)
            if (due == null) {
                skipped += if (english) {
                    "$title — no due date"
                } else {
                    "$title — нет срока"
                }
                return@forEachIndexed
            }
            if (due.atMillis <= System.currentTimeMillis()) {
                skipped += if (english) {
                    "$title — due date is in the past"
                } else {
                    "$title — срок уже прошёл"
                }
                return@forEachIndexed
            }
            val task = ScheduledTask(
                id = "meeting_${System.currentTimeMillis()}_$index",
                name = title.take(80),
                prompt = if (english) {
                    "Remind the user about a meeting action item: $title" +
                        item.owner.takeIf { it.isNotBlank() }?.let { " (owner: $it)" }.orEmpty() +
                        "."
                } else {
                    "Напомни пользователю о задаче из встречи: $title" +
                        item.owner.takeIf { it.isNotBlank() }?.let { " (ответственный: $it)" }.orEmpty() +
                        "."
                },
                cronExpression = due.cron,
                approvalMode = "BALANCED"
            )
            runCatching { taskScheduler.addTask(task) }
                .onSuccess {
                    createdTasks += "${task.name} → ${due.human}"
                }
                .onFailure {
                    skipped += "${task.name} — ошибка планировщика"
                }

            if (createCalendar) {
                val result = runCatching {
                    calendarTool.execute(
                        mapOf(
                            "action" to "create",
                            "query" to title,
                            "description" to "Action item из встречи: ${File(notePath).name}",
                            "date" to due.date,
                            "time" to due.time
                        )
                    )
                }.getOrNull()
                if (result is com.pai.android.agent.ToolResult.Success) {
                    createdEvents += "${title} → ${due.human}"
                } else {
                    skipped += "${title} — календарь: " +
                        ((result as? com.pai.android.agent.ToolResult.Error)?.error
                            ?: "нет доступа")
                }
            }
        }
        Applied(
            createdTasks = createdTasks,
            createdEvents = createdEvents,
            skipped = skipped.distinct()
        )
    }

    override fun formatApplied(applied: Applied, language: String): String {
        val english = language.lowercase().startsWith("en")
        return buildString {
            if (applied.createdTasks.isNotEmpty()) {
                appendLine(if (english) "Tasks created: ${applied.createdTasks.size}" else "Создано задач: ${applied.createdTasks.size}")
                applied.createdTasks.forEach { appendLine("• $it") }
            }
            if (applied.createdEvents.isNotEmpty()) {
                appendLine(if (english) "Calendar events created: ${applied.createdEvents.size}" else "Создано событий календаря: ${applied.createdEvents.size}")
                applied.createdEvents.forEach { appendLine("• $it") }
            }
            if (applied.skipped.isNotEmpty()) {
                appendLine(if (english) "Skipped:" else "Пропущено:")
                applied.skipped.forEach { appendLine("• $it") }
            }
        }.trim()
    }

    private fun buildPrompt(markdown: String, language: String): String {
        val english = language.lowercase().startsWith("en")
        return if (english) {
            """
                Read the meeting transcript and return STRICT JSON only:
                {
                  "summary": "2-4 sentences",
                  "decisions": ["decision"],
                  "action_items": [
                    {"task":"what to do","owner":"who or empty","due":"YYYY-MM-DD HH:mm or empty","priority":"high|normal|low"}
                  ]
                }
                Do not invent owners, dates or decisions that are not supported by the transcript.
                If there are no decisions/actions, use empty arrays.

                Transcript:
                ${markdown.take(14_000)}
            """.trimIndent()
        } else {
            """
                Прочитай транскрипт встречи и верни СТРОГО JSON:
                {
                  "summary": "2-4 предложения",
                  "decisions": ["решение"],
                  "action_items": [
                    {"task":"что сделать","owner":"кто или пусто","due":"YYYY-MM-DD HH:mm или пусто","priority":"high|normal|low"}
                  ]
                }
                Не выдумывай ответственных, сроки и решения, которых нет в транскрипте.
                Если решений/задач нет — пустые массивы.

                Транскрипт:
                ${markdown.take(14_000)}
            """.trimIndent()
        }
    }

    private fun parseProtocol(raw: String): Protocol? {
        val json = extractJsonObject(raw) ?: return null
        return runCatching {
            val summary = json.optString("summary").trim()
            val decisions = json.optJSONArray("decisions").strings()
            val actions = mutableListOf<ActionItem>()
            val array = json.optJSONArray("action_items")
            if (array != null) {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val task = item.optString("task").trim()
                    if (task.isBlank()) continue
                    actions += ActionItem(
                        task = task,
                        owner = item.optString("owner").trim(),
                        due = item.optString("due").trim(),
                        priority = item.optString("priority").trim()
                    )
                }
            }
            if (summary.isBlank() && decisions.isEmpty() && actions.isEmpty()) {
                null
            } else {
                Protocol(summary = summary, decisions = decisions, actions = actions)
            }
        }.getOrNull()
    }

    private fun JSONArray?.strings(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (index in 0 until length()) {
                optString(index).trim().takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }
    }

    private fun extractJsonObject(raw: String): JSONObject? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
    }

    private data class Due(val atMillis: Long, val date: String, val time: String, val cron: String, val human: String)

    private fun parseDue(raw: String): Due? {
        val text = raw.trim()
        if (text.isBlank()) return null
        val patterns = listOf(
            "yyyy-MM-dd HH:mm",
            "yyyy-MM-dd'T'HH:mm",
            "dd.MM.yyyy HH:mm",
            "yyyy-MM-dd"
        )
        for (pattern in patterns) {
            val format = SimpleDateFormat(pattern, Locale.ROOT).apply { isLenient = false }
            val parsed = runCatching { format.parse(text) }.getOrNull() ?: continue
            val calendar = java.util.Calendar.getInstance().apply { time = parsed }
            if (pattern == "yyyy-MM-dd") {
                calendar.set(java.util.Calendar.HOUR_OF_DAY, 9)
                calendar.set(java.util.Calendar.MINUTE, 0)
            }
            val date = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(calendar.time)
            val time = SimpleDateFormat("HH:mm", Locale.ROOT).format(calendar.time)
            val cron = "$date $time"
            val human = "$date $time"
            return Due(calendar.timeInMillis, date, time, cron, human)
        }
        return null
    }
}
