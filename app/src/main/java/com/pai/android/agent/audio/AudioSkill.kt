package com.pai.android.agent.audio

import com.pai.android.agent.Intent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.data.service.RecognitionResult
import com.pai.android.data.service.VoiceRecognitionService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Аудио-навык: запись звука в файл, разовая диктовка и живая транскрипция
 * встречи с сохранением заметок в workspace.
 *
 * Запись и распознавание используют микрофон по очереди — одновременно
 * SpeechRecognizer и MediaRecorder один микрофон не делят. Сырое аудио
 * встречи не сохраняется: сохраняется только транскрипт.
 */
@Singleton
class AudioSkill @Inject constructor(
    private val recorder: AudioRecorder,
    private val voiceRecognition: VoiceRecognitionService
) : Skill {

    override val name: String = "audio"
    override val description: String =
        "Record audio, dictate, or transcribe a meeting live. record_start saves an M4A file " +
            "in workspace/audio (an ongoing notification has a Stop button); record_stop returns " +
            "its path; record_cancel deletes it. transcribe listens to one utterance and returns " +
            "text. meeting_start/meeting_stop keep a timestamped transcript and write a Markdown " +
            "meeting note. Recording and meeting transcription cannot run at the same time. " +
            "Microphone permission is required."

    private data class Meeting(
        val startedAt: Long,
        val language: String,
        val segments: MutableList<MeetingSegment> = CopyOnWriteArrayList(),
        val errors: AtomicInteger = AtomicInteger()
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val meetingRef = AtomicReference<Meeting?>(null)
    @Volatile
    private var meetingJob: Job? = null

    override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean {
        val command = (params["command"] ?: params["action"])?.toString()?.lowercase()
        return command == name || command in COMMANDS
    }

    override fun getToolSchema(): String = """
        {
          "type": "object",
          "properties": {
            "command": {
              "enum": ["record_start", "record_stop", "record_cancel", "status", "transcribe", "meeting_start", "meeting_stop", "meeting_status", "list"],
              "description": "record_* works with a saved M4A file; transcribe is one utterance; meeting_* is live transcription saved as Markdown."
            },
            "name": {"type": "string", "description": "Recording name or meeting note title."},
            "language": {"type": "string", "description": "Recognition language, default ru-RU."},
            "timeout_ms": {"type": "integer", "description": "One-shot transcription timeout, default 45000 ms."}
          },
          "required": ["command"]
        }
    """.trimIndent()

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val command = (params["command"] ?: params["action"])
            ?.toString()?.trim()?.lowercase()
            ?: return SkillResult.Error(
                "Укажите команду audio: record_start, record_stop, transcribe, meeting_start, meeting_stop."
            )
        return when (command) {
            "record_start", "start_recording" -> startRecording(params)
            "record_stop", "stop_recording" -> stopRecording()
            "record_cancel", "cancel_recording" -> cancelRecording()
            "status" -> status()
            "transcribe", "transcribe_now" -> transcribe(params)
            "meeting_start", "meeting" -> startMeeting(params)
            "meeting_stop" -> stopMeeting(params)
            "meeting_status" -> meetingStatus()
            "list" -> listAudio()
            else -> SkillResult.Error("Неизвестная аудио-команда: $command")
        }
    }

    private fun startRecording(params: Map<String, Any>): SkillResult {
        if (meetingRef.get() != null) {
            return SkillResult.Error(
                "Идёт транскрипция встречи — сначала остановите её (meeting_stop)."
            )
        }
        if (!recorder.hasPermission()) {
            return permissionError()
        }
        val result = recorder.start(params["name"]?.toString())
        return result.fold(
            onSuccess = { recording ->
                SkillResult.Success(
                    "🎙 Запись началась\n📄 ${recording.filePath}\n" +
                        "Остановить: audio record_stop (или кнопка «Стоп» в уведомлении)",
                    mapOf(
                        "path" to recording.filePath,
                        "started_at" to recording.startedAt,
                        "recording" to true
                    ),
                    ResponseType.TEXT
                )
            },
            onFailure = { error ->
                SkillResult.Error(
                    "Не удалось начать запись: ${error.message ?: error.javaClass.simpleName}"
                )
            }
        )
    }

    private fun stopRecording(): SkillResult {
        val recording = recorder.stop()
            ?: return SkillResult.Error("Запись не идёт")
        val file = File(recording.filePath)
        val duration = System.currentTimeMillis() - recording.startedAt
        if (!file.isFile) {
            return SkillResult.Error("Файл записи не найден: ${recording.filePath}")
        }
        return SkillResult.Success(
            "⏹ Запись остановлена\n📄 ${file.absolutePath}\n" +
                "⏱ ${AudioNotes.duration(duration)} · ${formatSize(file.length())}",
            mapOf(
                "path" to file.absolutePath,
                "duration_ms" to duration,
                "size" to file.length()
            ),
            ResponseType.TEXT
        )
    }

    private fun cancelRecording(): SkillResult =
        if (recorder.cancel()) {
            SkillResult.Success("Запись отменена, файл удалён", responseType = ResponseType.TEXT)
        } else {
            SkillResult.Error("Запись не идёт")
        }

    private suspend fun transcribe(params: Map<String, Any>): SkillResult {
        if (meetingRef.get() != null) {
            return SkillResult.Error("Идёт транскрипция встречи; остановите её перед transcribe.")
        }
        if (!recorder.hasPermission()) return permissionError()
        if (recorder.status() != null) {
            return SkillResult.Error(
                "Идёт запись звука. Остановите запись: одновременно микрофон недоступен."
            )
        }
        val language = params["language"]?.toString()?.trim()
            ?.takeIf { it.isNotBlank() } ?: "ru-RU"
        val timeout = ((params["timeout_ms"] as? Number)?.toLong()
            ?: params["timeout_ms"]?.toString()?.toLongOrNull()
            ?: 45_000L).coerceIn(5_000L, 120_000L)
        val result = withTimeoutOrNull(timeout) {
            listenOnce(language)
        }
        return when (result) {
            is RecognitionResult.Success -> {
                if (result.text.isBlank()) {
                    SkillResult.Error("Речь не распознана")
                } else {
                    SkillResult.Success(
                        result.text,
                        mapOf("text" to result.text, "language" to language),
                        ResponseType.TEXT
                    )
                }
            }
            is RecognitionResult.Error -> SkillResult.Error(
                "Ошибка распознавания: ${result.message}"
            )
            else -> SkillResult.Error("Речь не распознана за ${timeout / 1000} с")
        }
    }

    private fun startMeeting(params: Map<String, Any>): SkillResult {
        if (!recorder.hasPermission()) return permissionError()
        if (recorder.status() != null) {
            return SkillResult.Error(
                "Идёт запись звука. Остановите её перед транскрипцией встречи."
            )
        }
        if (meetingRef.get() != null) {
            return SkillResult.Error("Транскрипция встречи уже идёт")
        }
        val language = params["language"]?.toString()?.trim()
            ?.takeIf { it.isNotBlank() } ?: "ru-RU"
        val meeting = Meeting(System.currentTimeMillis(), language)
        meetingRef.set(meeting)
        meetingJob = scope.launch {
            try {
                while (currentCoroutineContext().isActive) {
                    val result = withTimeoutOrNull(70_000) {
                        listenOnce(meeting.language)
                    }
                    if (result is RecognitionResult.Success &&
                        result.text.isNotBlank()
                    ) {
                        val text = result.text.trim()
                        val last = meeting.segments.lastOrNull()?.text
                        if (!text.equals(last, ignoreCase = true)) {
                            meeting.segments.add(
                                MeetingSegment(
                                    offsetMs = System.currentTimeMillis() - meeting.startedAt,
                                    text = text
                                )
                            )
                        }
                    } else if (result is RecognitionResult.Error) {
                        meeting.errors.incrementAndGet()
                        if (result.message.contains("разреш", ignoreCase = true)) {
                            break
                        }
                    }
                    delay(350)
                }
            } catch (_: CancellationException) {
                // meeting_stop отменяет цикл.
            }
        }
        return SkillResult.Success(
            "🎧 Транскрипция встречи началась ($language).\n" +
                "Остановить и сохранить: audio meeting_stop",
            mapOf("meeting" to true, "language" to language),
            ResponseType.TEXT
        )
    }

    private fun stopMeeting(params: Map<String, Any>): SkillResult {
        val meeting = meetingRef.getAndSet(null)
            ?: return SkillResult.Error("Транскрипция встречи не идёт")
        meetingJob?.cancel()
        meetingJob = null
        val duration = System.currentTimeMillis() - meeting.startedAt
        val title = params["name"]?.toString()?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: "Встреча " + SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
                .format(Date(meeting.startedAt))
        val markdown = AudioNotes.markdown(
            title = title,
            startedAt = meeting.startedAt,
            durationMs = duration,
            segments = meeting.segments.toList()
        )
        val dir = File(recorder.audioDir(), "meetings").apply { mkdirs() }
        val file = File(
            dir,
            "meeting-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT)
                .format(Date(meeting.startedAt)) + ".md"
        )
        return runCatching {
            file.writeText(markdown, Charsets.UTF_8)
            SkillResult.Success(
                "📝 Заметки встречи сохранены: ${file.absolutePath}\n" +
                    "Фрагментов: ${meeting.segments.size} · ${AudioNotes.duration(duration)}\n\n" +
                    markdown.take(6_000),
                mapOf(
                    "path" to file.absolutePath,
                    "segments" to meeting.segments.size,
                    "duration_ms" to duration
                ),
                ResponseType.TEXT
            )
        }.getOrElse {
            SkillResult.Error("Не удалось сохранить заметки: ${it.message}")
        }
    }

    private fun meetingStatus(): SkillResult {
        val meeting = meetingRef.get()
            ?: return SkillResult.Success(
                "Транскрипция встречи не идёт",
                mapOf("meeting" to false),
                ResponseType.TEXT
            )
        val elapsed = System.currentTimeMillis() - meeting.startedAt
        val preview = meeting.segments.takeLast(5)
            .joinToString("\n") { "[${AudioNotes.timestamp(it.offsetMs)}] ${it.text}" }
        return SkillResult.Success(
            "🎧 Транскрипция встречи идёт · ${AudioNotes.duration(elapsed)}\n" +
                "Фрагментов: ${meeting.segments.size}, ошибок распознавания: ${meeting.errors.get()}" +
                if (preview.isNotBlank()) "\n\n$preview" else "",
            mapOf(
                "meeting" to true,
                "segments" to meeting.segments.size,
                "errors" to meeting.errors.get(),
                "duration_ms" to elapsed
            ),
            ResponseType.TEXT
        )
    }

    private fun status(): SkillResult {
        val recording = recorder.status()
        val meeting = meetingRef.get()
        val message = buildString {
            appendLine(
                if (recording != null) {
                    "🎙 Запись: ${recording.filePath} · " +
                        AudioNotes.duration(System.currentTimeMillis() - recording.startedAt)
                } else {
                    "🎙 Запись не идёт"
                }
            )
            append(
                if (meeting != null) {
                    "🎧 Встреча: ${meeting.segments.size} фрагментов · " +
                        AudioNotes.duration(System.currentTimeMillis() - meeting.startedAt)
                } else {
                    "🎧 Транскрипция встречи не идёт"
                }
            )
            appendLine()
            append("Микрофон: " + if (recorder.hasPermission()) "разрешён" else "нет разрешения")
        }
        return SkillResult.Success(
            message,
            mapOf(
                "recording" to (recording != null),
                "meeting" to (meeting != null),
                "microphone" to recorder.hasPermission()
            ),
            ResponseType.TEXT
        )
    }

    private fun listAudio(): SkillResult {
        val root = recorder.audioDir()
        val files = root.walkTopDown()
            .filter { it.isFile }
            .sortedByDescending { it.lastModified() }
            .take(60)
            .toList()
        if (files.isEmpty()) {
            return SkillResult.Success(
                "🎧 Аудиофайлов и заметок пока нет",
                data = mapOf("count" to 0),
                responseType = ResponseType.TEXT
            )
        }
        val message = buildString {
            appendLine("🎧 Аудио и заметки (${files.size}):")
            files.forEach { file ->
                val relative = file.relativeTo(root).path
                appendLine("• $relative · ${formatSize(file.length())}")
            }
        }.trim()
        return SkillResult.Success(
            message,
            mapOf(
                "count" to files.size,
                "files" to files.map { it.absolutePath }
            ),
            ResponseType.TEXT
        )
    }

    private suspend fun listenOnce(language: String): RecognitionResult =
        withContext(Dispatchers.Main) {
            voiceRecognition.startListening(language).first {
                it is RecognitionResult.Success || it is RecognitionResult.Error
            }
        }

    private fun permissionError(): SkillResult = SkillResult.Error(
        "Нет разрешения на микрофон. Разрешите запись звука в настройках приложения.",
        details = "Android: Настройки → Приложения → PAI → Разрешения → Микрофон."
    )

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes Б"
        bytes < 1024 * 1024 -> "${bytes / 1024} КБ"
        else -> String.format(Locale.ROOT, "%.1f МБ", bytes / 1024.0 / 1024.0)
    }

    companion object {
        private val COMMANDS = setOf(
            "record_start", "start_recording", "record_stop", "stop_recording",
            "record_cancel", "cancel_recording", "status", "transcribe", "transcribe_now",
            "meeting_start", "meeting", "meeting_stop", "meeting_status", "list"
        )
    }
}
