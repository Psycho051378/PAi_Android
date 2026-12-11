package com.pai.android.agent.audio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent as AndroidIntent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.pai.android.MainActivity
import com.pai.android.agent.Intent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.data.service.RecognitionResult
import com.pai.android.data.service.VoiceRecognitionService
import dagger.hilt.android.qualifiers.ApplicationContext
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    @ApplicationContext private val context: Context,
    private val recorder: AudioRecorder,
    private val voiceRecognition: VoiceRecognitionService
) : Skill {

    override val name: String = "audio"
    override val description: String =
        "Record audio, dictate, or transcribe a meeting live. record_start saves an M4A file " +
            "in workspace/audio; record_stop returns its path; record_cancel deletes it. " +
            "meeting_start/meeting_stop write a timestamped Markdown transcript but do NOT save " +
            "raw audio. Both modes show an in-chat banner and an ongoing notification with a Stop " +
            "button. transcribe listens to one utterance. Recording and meeting transcription " +
            "cannot run at the same time (one microphone). Microphone permission is required."

    private data class Meeting(
        val startedAt: Long,
        val language: String,
        val segments: MutableList<MeetingSegment> = CopyOnWriteArrayList(),
        val errors: AtomicInteger = AtomicInteger()
    )

    data class MeetingUi(
        val startedAt: Long,
        val language: String,
        val segments: Int,
        val errors: Int
    )

    data class MeetingFinish(
        val path: String,
        val durationMs: Long,
        val segments: Int,
        val markdown: String
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val meetingRef = AtomicReference<Meeting?>(null)

    private val _meetingUi = MutableStateFlow<MeetingUi?>(null)
    val meetingUi: StateFlow<MeetingUi?> = _meetingUi.asStateFlow()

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
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return SkillResult.Error(
                "Включите уведомления приложения, чтобы видеть индикатор и кнопку остановки."
            )
        }
        if (!ensureMeetingChannel()) {
            return SkillResult.Error(
                "Канал уведомлений «Транскрипция встречи» заблокирован. " +
                    "Разрешите его в настройках приложения."
            )
        }
        val language = params["language"]?.toString()?.trim()
            ?.takeIf { it.isNotBlank() } ?: "ru-RU"
        val meeting = Meeting(System.currentTimeMillis(), language)
        meetingRef.set(meeting)
        publishMeetingUi(meeting)
        postMeetingNotification(meeting)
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
                            publishMeetingUi(meeting)
                        }
                    } else if (result is RecognitionResult.Error) {
                        meeting.errors.incrementAndGet()
                        publishMeetingUi(meeting)
                        if (result.message.contains("разреш", ignoreCase = true)) {
                            break
                        }
                    }
                    delay(350)
                }
            } catch (_: CancellationException) {
                // meeting_stop отменяет цикл.
            } finally {
                if (meetingRef.compareAndSet(meeting, null)) {
                    _meetingUi.value = null
                    cancelMeetingNotification()
                }
            }
        }
        return SkillResult.Success(
            "🎧 Транскрипция встречи началась ($language).\n" +
                "Остановить и сохранить: кнопка в чате/уведомлении или audio meeting_stop",
            mapOf("meeting" to true, "language" to language),
            ResponseType.TEXT
        )
    }

    private fun publishMeetingUi(meeting: Meeting) {
        _meetingUi.value = MeetingUi(
            startedAt = meeting.startedAt,
            language = meeting.language,
            segments = meeting.segments.size,
            errors = meeting.errors.get()
        )
    }

    private fun stopMeeting(params: Map<String, Any>): SkillResult {
        val title = params["name"]?.toString()?.trim()?.takeIf { it.isNotBlank() }
        val finish = finishMeeting(title)
            ?: return SkillResult.Error("Транскрипция встречи не идёт")
        return SkillResult.Success(
            "📝 Заметки встречи сохранены: ${finish.path}\n" +
                "Фрагментов: ${finish.segments} · ${AudioNotes.duration(finish.durationMs)}\n\n" +
                finish.markdown.take(6_000),
            mapOf(
                "path" to finish.path,
                "segments" to finish.segments,
                "duration_ms" to finish.durationMs
            ),
            ResponseType.TEXT
        )
    }

    /** Остановка из кнопки в чате или из уведомления. */
    fun stopMeetingFromUi(): MeetingFinish? = finishMeeting(null)

    private fun finishMeeting(title: String?): MeetingFinish? {
        val meeting = meetingRef.getAndSet(null) ?: return null
        meetingJob?.cancel()
        meetingJob = null
        _meetingUi.value = null
        cancelMeetingNotification()
        val duration = System.currentTimeMillis() - meeting.startedAt
        val effectiveTitle = title?.trim()?.takeIf { it.isNotBlank() }
            ?: "Встреча " + SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
                .format(Date(meeting.startedAt))
        val markdown = AudioNotes.markdown(
            title = effectiveTitle,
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
        val written = runCatching {
            file.writeText(markdown, Charsets.UTF_8)
            true
        }.getOrDefault(false)
        if (!written) return null
        return MeetingFinish(
            path = file.absolutePath,
            durationMs = duration,
            segments = meeting.segments.size,
            markdown = markdown
        )
    }

    private fun ensureMeetingChannel(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val existing = manager.getNotificationChannel(MEETING_CHANNEL_ID)
        if (existing != null) {
            return existing.importance != NotificationManager.IMPORTANCE_NONE
        }
        manager.createNotificationChannel(
            NotificationChannel(
                MEETING_CHANNEL_ID,
                "Транскрипция встречи",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Показывает активную транскрипцию встречи и кнопку остановки"
                setShowBadge(true)
                setSound(null, null)
            }
        )
        return true
    }

    private fun postMeetingNotification(meeting: Meeting) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        ensureMeetingChannel()
        val open = PendingIntent.getActivity(
            context,
            MEETING_NOTIFICATION_ID,
            AndroidIntent(context, MainActivity::class.java).apply {
                flags = AndroidIntent.FLAG_ACTIVITY_NEW_TASK or
                    AndroidIntent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getBroadcast(
            context,
            MEETING_NOTIFICATION_ID + 1,
            AndroidIntent(context, AudioStopReceiver::class.java).apply {
                action = AudioStopReceiver.ACTION_MEETING_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, MEETING_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("PAi транскрибирует встречу")
            .setContentText("Язык: ${meeting.language}")
            .setSubText("Нажмите «Стоп», чтобы сохранить заметки")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Транскрипция встречи (${meeting.language}).\n" +
                        "Нажмите «Стоп», чтобы остановить и сохранить заметки."
                )
            )
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setWhen(meeting.startedAt)
            .setUsesChronometer(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_media_pause, "Стоп", stop)
            .build()
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(MEETING_NOTIFICATION_ID, notification)
        }
    }

    private fun cancelMeetingNotification() {
        runCatching {
            NotificationManagerCompat.from(context)
                .cancel(MEETING_NOTIFICATION_ID)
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
        private const val MEETING_CHANNEL_ID = "audio_meeting_v1"
        private const val MEETING_NOTIFICATION_ID = 7202

        private val COMMANDS = setOf(
            "record_start", "start_recording", "record_stop", "stop_recording",
            "record_cancel", "cancel_recording", "status", "transcribe", "transcribe_now",
            "meeting_start", "meeting", "meeting_stop", "meeting_status", "list"
        )
    }
}
