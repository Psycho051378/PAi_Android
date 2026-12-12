package com.pai.android.agent.audio

import android.content.Context
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import com.pai.android.agent.Intent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.data.service.RecognitionResult
import com.pai.android.data.service.VoiceRecognitionService
import com.pai.android.data.service.VoskModelStore
import com.pai.android.data.service.VoskTranscriber
import com.pai.android.data.util.LocalFileResolver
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
    private val voiceRecognition: VoiceRecognitionService,
    private val voskTranscriber: VoskTranscriber,
    private val meetingProcessor: MeetingProtocolProcessor,
    private val voiceSession: VoiceSessionCoordinator
) : Skill {

    override val name: String = "audio"
    override val description: String =
        "Record audio, dictate, or transcribe a meeting live. record_start saves an M4A file " +
            "in workspace/audio; record_stop returns its path; record_cancel deletes it. " +
            "transcribe_file(path) transcribes an EXISTING audio file (Android 13+) and saves a " +
            "Markdown transcript; without path it uses the latest recording. transcribe listens " +
            "to the microphone for one utterance and cannot process a saved recording. " +
            "meeting_start/meeting_stop write a timestamped Markdown transcript but do NOT save " +
            "raw audio. Both record and meeting modes show an in-chat banner and an ongoing " +
            "notification with a Stop button. Recording and meeting transcription cannot run " +
            "at the same time (one microphone). Microphone permission is required."

    private data class Meeting(
        val startedAt: Long,
        val language: String,
        val segments: MutableList<MeetingSegment> = CopyOnWriteArrayList(),
        val errors: AtomicInteger = AtomicInteger(),
        val micReleased: java.util.concurrent.atomic.AtomicBoolean =
            java.util.concurrent.atomic.AtomicBoolean(false)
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
        val markdown: String,
        val language: String = "ru-RU"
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
              "enum": ["record_start", "record_stop", "record_cancel", "status", "transcribe", "transcribe_file", "meeting_start", "meeting_stop", "meeting_status", "meeting_process", "list"],
              "description": "record_* works with a saved M4A file; transcribe listens to the microphone; transcribe_file processes an existing audio file; meeting_* is live transcription saved as Markdown; meeting_process builds a protocol with decisions/action items."
            },
            "path": {"type": "string", "description": "Existing audio file for transcribe_file, or a meeting note for meeting_process. If omitted, the latest file is used."},
            "name": {"type": "string", "description": "Recording name or meeting note title."},
            "apply": {"type": "boolean", "description": "meeting_process only: create one-time tasks for action items that have a due date."},
            "create_calendar": {"type": "boolean", "description": "meeting_process only: also create calendar events for action items with a due date. Requires calendar permission."},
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
                "Укажите команду audio: record_start, record_stop, transcribe, transcribe_file, meeting_start, meeting_stop."
            )
        return when (command) {
            "record_start", "start_recording" -> startRecording(params)
            "record_stop", "stop_recording" -> stopRecording()
            "record_cancel", "cancel_recording" -> cancelRecording()
            "status" -> status()
            "transcribe", "transcribe_now" -> transcribe(params)
            "transcribe_file", "file_transcribe", "transcribe_recording" -> transcribeFile(params)
            "meeting_start", "meeting" -> startMeeting(params)
            "meeting_stop" -> stopMeeting(params)
            "meeting_status" -> meetingStatus()
            "meeting_process" -> processMeeting(params)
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
                // Путь намеренно не отдаём как data["path"]: файл только что
                // создан и ещё пуст. Иначе чат показывал вложение «0 Б» со
                // ссылкой, которая никуда не ведёт, пока запись идёт.
                SkillResult.Success(
                    "🎙 Запись началась. Файл будет сохранён в workspace/audio.\n" +
                        "Остановить: audio record_stop (или кнопка «Стоп» в уведомлении)",
                    mapOf(
                        "recording_path" to recording.filePath,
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

    /**
     * Транскрипция уже сохранённого файла. В отличие от [transcribe] не
     * слушает микрофон: файл декодируется в PCM 16 кГц и передаётся
     * системному распознавателю через EXTRA_AUDIO_SOURCE (Android 13+).
     */
    private suspend fun transcribeFile(params: Map<String, Any>): SkillResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return SkillResult.Error(
                "Транскрипция сохранённого файла требует Android 13 или новее.",
                details = "На этой версии системный распознаватель умеет слушать только микрофон. " +
                    "Используйте живую транскрипцию встречи (meeting_start) или обновите Android."
            )
        }
        if (recorder.status() != null) {
            return SkillResult.Error(
                "Идёт запись звука. Сначала остановите её: audio record_stop."
            )
        }
        if (meetingRef.get() != null) {
            return SkillResult.Error(
                "Идёт транскрипция встречи. Сначала остановите её: audio meeting_stop."
            )
        }
        val source = resolveAudioSource(params) ?: return SkillResult.Error(
            "Аудиофайл не найден.",
            details = "Укажите path к файлу в workspace/audio или сначала создайте запись. " +
                "Список файлов: audio command=list."
        )
        val language = params["language"]?.toString()?.trim()
            ?.takeIf { it.isNotBlank() } ?: "ru-RU"
        val cacheDir = File(context.cacheDir, "audio_transcribe").apply { mkdirs() }
        cleanupTranscribeCache(cacheDir)
        val pcm = File(cacheDir, "source-${System.currentTimeMillis()}.pcm")
        val decoded = withContext(Dispatchers.IO) {
            AudioPcmDecoder.decodeTo16kMono(source, pcm)
        }
        if (decoded == null) {
            pcm.delete()
            return SkillResult.Error(
                "Не удалось декодировать аудиофайл.",
                details = "Файл: ${source.absolutePath} · ${formatSize(source.length())}. " +
                    "Поддерживаются M4A/AAC/MP3/OGG с аудиодорожкой."
            )
        }
        if (decoded.durationMs > MAX_TRANSCRIBE_DURATION_MS) {
            pcm.delete()
            return SkillResult.Error(
                "Файл слишком длинный для одной транскрипции: " +
                    AudioNotes.duration(decoded.durationMs) + "."
            )
        }

        val chunks = withContext(Dispatchers.IO) { AudioPcmDecoder.splitPcm(pcm) }
        if (chunks.isEmpty()) {
            pcm.delete()
            return SkillResult.Error("В аудиофайле нет данных для распознавания.")
        }

        val segments = mutableListOf<Pair<Long, String>>()
        val errors = mutableListOf<String>()
        var usedVosk = false
        try {
            chunks.forEachIndexed { index, chunk ->
                val offsetMs = index.toLong() * CHUNK_SECONDS * 1000L
                val result = withTimeoutOrNull(CHUNK_TIMEOUT_MS) {
                    listenFileOnce(chunk, language)
                }
                when (result) {
                    is RecognitionResult.Success -> {
                        val text = result.text.trim()
                        if (text.isNotBlank()) {
                            segments += offsetMs to text
                        } else {
                            errors += "фрагмент ${index + 1}: пустой результат"
                        }
                    }
                    is RecognitionResult.Error -> {
                        errors += "фрагмент ${index + 1}: ${result.message}"
                    }
                    null -> errors += "фрагмент ${index + 1}: таймаут"
                    else -> Unit
                }
            }
            // Системный распознаватель на части устройств (в том числе на
            // эмуляторе) не принимает EXTRA_AUDIO_SOURCE. Vosk — офлайн-
            // запасной путь по тому же PCM, без отправки звука в облако.
            if (segments.isEmpty() && VoskModelStore.modelName(language) != null) {
                when (val offline = voskTranscriber.transcribe(pcm, language)) {
                    is com.pai.android.data.service.VoskTranscriber.Result.Success -> {
                        segments += 0L to offline.text
                        usedVosk = true
                    }
                    is com.pai.android.data.service.VoskTranscriber.Result.Failure -> {
                        errors += "офлайн Vosk: ${offline.reason}"
                    }
                }
            }
        } finally {
            withContext(Dispatchers.IO) {
                AudioPcmDecoder.deleteChunks(chunks)
                pcm.delete()
            }
        }

        if (segments.isEmpty()) {
            val reason = errors.distinct().take(3).joinToString("; ")
            return SkillResult.Error(
                "Речь в файле не распознана.",
                details = buildString {
                    appendLine(
                        "Файл: ${source.absolutePath} · ${formatSize(source.length())} · " +
                            AudioNotes.duration(decoded.durationMs)
                    )
                    if (reason.isNotBlank()) appendLine("Ответ распознавателя: $reason")
                    append(
                        "Системный распознаватель не принял файл, и офлайн-модель Vosk " +
                            "тоже не распознала речь. Проверьте, что в записи есть речь, " +
                            "и повторите; живая транскрипция встречи (meeting_start) " +
                            "работает через микрофон."
                    )
                }
            )
        }

        val transcript = segments.joinToString("\n\n") { (offset, text) ->
            "[${AudioNotes.timestamp(offset)}] $text"
        }
        val saved = saveTranscript(source, segments, decoded.durationMs, language)
        val message = buildString {
            if (saved != null) {
                appendLine("📝 Транскрипция готова: ${saved.absolutePath}")
            } else {
                appendLine("📝 Транскрипция готова, но файл заметки сохранить не удалось.")
            }
            appendLine(
                "Источник: ${source.name} · ${AudioNotes.duration(decoded.durationMs)} · " +
                    "фрагментов: ${segments.size}" +
                    if (errors.isNotEmpty()) " · ошибок: ${errors.size}" else ""
            )
            if (usedVosk) {
                appendLine("Движок: офлайн Vosk (системный распознаватель не принял файл)")
            }
            appendLine()
            append(transcript.take(6_000))
        }.trim()
        return SkillResult.Success(
            message,
            buildMap {
                saved?.let { put("path", it.absolutePath) }
                put("source", source.absolutePath)
                put("text", transcript)
                put("segments", segments.size)
                put("errors", errors.size)
                put("duration_ms", decoded.durationMs)
                put("language", language)
                put("engine", if (usedVosk) "vosk" else "system")
            },
            ResponseType.TEXT
        )
    }

    private suspend fun listenFileOnce(file: File, language: String): RecognitionResult =
        withContext(Dispatchers.Main) {
            voiceRecognition.startListeningFromFile(file, language).first {
                it is RecognitionResult.Success || it is RecognitionResult.Error
            }
        }

    private fun resolveAudioSource(params: Map<String, Any>): File? {
        val raw = sequenceOf("path", "file", "file_path", "source")
            .mapNotNull { params[it]?.toString()?.trim() }
            .firstOrNull { it.isNotBlank() }
        val candidates = mutableListOf<File>()
        if (raw != null) {
            LocalFileResolver.resolve(context, raw)?.let { candidates += it }
            val name = raw.substringAfterLast('/').substringAfterLast('\\')
            if (name.isNotBlank()) {
                recorder.audioDir().walkTopDown()
                    .firstOrNull { it.isFile && it.name.equals(name, ignoreCase = true) }
                    ?.let { candidates += it }
            }
        } else {
            recorder.audioDir().walkTopDown()
                .filter { it.isFile && it.extension.lowercase() in AUDIO_EXTENSIONS }
                .maxByOrNull { it.lastModified() }
                ?.let { candidates += it }
        }
        return candidates.firstOrNull {
            it.isFile && it.length() > 0 && isInsideAppStorage(it)
        }
    }

    private fun isInsideAppStorage(file: File): Boolean = runCatching {
        val path = file.canonicalPath
        val roots = listOfNotNull(
            context.filesDir,
            context.cacheDir,
            context.getExternalFilesDir(null)
        )
        roots.any { root ->
            val rootPath = root.canonicalPath
            path == rootPath || path.startsWith(rootPath + File.separator)
        }
    }.getOrDefault(false)

    private fun cleanupTranscribeCache(dir: File) {
        val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        dir.listFiles()?.forEach { file ->
            if (file.lastModified() < cutoff) {
                runCatching { file.deleteRecursively() }
            }
        }
    }

    private fun saveTranscript(
        source: File,
        segments: List<Pair<Long, String>>,
        durationMs: Long,
        language: String
    ): File? {
        val dir = File(recorder.audioDir(), "transcripts").apply { mkdirs() }
        val base = source.nameWithoutExtension.take(80).ifBlank { "audio" }
        val file = File(
            dir,
            "transcript-$base-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT)
                .format(Date()) + ".md"
        )
        val markdown = buildString {
            appendLine("# Транскрипция: $base")
            appendLine()
            appendLine("- Исходный файл: `${source.absolutePath}`")
            appendLine("- Длительность: ${AudioNotes.duration(durationMs)}")
            appendLine("- Язык: $language")
            appendLine("- Фрагментов: ${segments.size}")
            appendLine()
            segments.forEach { (offset, text) ->
                appendLine("**[${AudioNotes.timestamp(offset)}]** $text")
                appendLine()
            }
        }
        return runCatching {
            file.writeText(markdown, Charsets.UTF_8)
            file
        }.onFailure {
            android.util.Log.e("AudioSkill", "saveTranscript failed: ${file.absolutePath}", it)
        }.getOrNull()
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
        if (!AudioNotifications.ensureMeetingChannel(context)) {
            return SkillResult.Error(
                "Канал уведомлений «Транскрипция встречи» заблокирован. " +
                    "Разрешите его в настройках приложения."
            )
        }
        val language = params["language"]?.toString()?.trim()
            ?.takeIf { it.isNotBlank() } ?: "ru-RU"
        val meeting = Meeting(System.currentTimeMillis(), language)
        voiceSession.acquire("meeting")
        meetingRef.set(meeting)
        publishMeetingUi(meeting)
        postMeetingNotification(meeting)
        AudioSessionService.startMeeting(context, language, meeting.startedAt)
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
                    AudioSessionService.stop(context)
                    releaseMeetingMic(meeting)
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

    private fun releaseMeetingMic(meeting: Meeting) {
        if (meeting.micReleased.compareAndSet(false, true)) {
            voiceSession.release("meeting")
        }
    }

    private fun publishMeetingUi(meeting: Meeting) {
        _meetingUi.value = MeetingUi(
            startedAt = meeting.startedAt,
            language = meeting.language,
            segments = meeting.segments.size,
            errors = meeting.errors.get()
        )
    }

    private suspend fun stopMeeting(params: Map<String, Any>): SkillResult {
        val title = params["name"]?.toString()?.trim()?.takeIf { it.isNotBlank() }
        val finish = finishMeeting(title)
            ?: return SkillResult.Error("Транскрипция встречи не идёт")
        val enriched = meetingProcessor.enrichFile(finish.path, finish.language)
        val markdown = enriched ?: finish.markdown
        return SkillResult.Success(
            "📝 Заметки встречи сохранены: ${finish.path}\n" +
                "Фрагментов: ${finish.segments} · ${AudioNotes.duration(finish.durationMs)}\n" +
                (if (enriched != null) "Протокол добавлен в заметку.\n\n" else "\n") +
                markdown.take(6_000),
            mapOf(
                "path" to finish.path,
                "segments" to finish.segments,
                "duration_ms" to finish.durationMs,
                "protocol" to (enriched != null)
            ),
            ResponseType.TEXT
        )
    }

    /** Остановка из кнопки в чате или из уведомления. */
    fun stopMeetingFromUi(): MeetingFinish? = finishMeeting(null)

    /** Обогащает сохранённую заметку протоколом; используется UI-кнопкой. */
    suspend fun enrichMeetingNote(path: String, language: String = "ru-RU"): String? =
        meetingProcessor.enrichFile(path, language)

    private suspend fun processMeeting(params: Map<String, Any>): SkillResult {
        val note = resolveMeetingNote(params) ?: return SkillResult.Error(
            "Заметка встречи не найдена.",
            details = "Укажите path к .md в workspace/audio/meetings или сначала завершите встречу."
        )
        val language = params["language"]?.toString()?.trim()
            ?.takeIf { it.isNotBlank() } ?: "ru-RU"
        val raw = runCatching { note.readText(Charsets.UTF_8) }.getOrNull()
            ?: return SkillResult.Error("Не удалось прочитать заметку: ${note.absolutePath}")
        val protocol = meetingProcessor.extract(raw, language) ?: return SkillResult.Error(
            "Не удалось построить протокол: AI недоступен или ответ не разобран.",
            details = "Заметка сохранена без изменений: ${note.absolutePath}"
        )
        var markdown = meetingProcessor.appendToMarkdown(raw, protocol, language)
        val alreadyApplied = raw.contains("pai-meeting-applied")
        val applied = if (parseBoolean(params["apply"]) && !alreadyApplied) {
            meetingProcessor.apply(
                protocol = protocol,
                notePath = note.absolutePath,
                createCalendar = parseBoolean(params["create_calendar"]),
                language = language
            )
        } else {
            null
        }
        if (applied != null) {
            markdown = markdown.trimEnd() + "\n\n" +
                "<!-- pai-meeting-applied -->\n"
        }
        runCatching { note.writeText(markdown, Charsets.UTF_8) }
        val message = buildString {
            appendLine("📝 Протокол встречи: ${note.absolutePath}")
            if (protocol.summary.isNotBlank()) appendLine("Итог: ${protocol.summary}")
            if (protocol.decisions.isNotEmpty()) {
                appendLine("Решения: ${protocol.decisions.size}")
                protocol.decisions.take(8).forEach { appendLine("• $it") }
            }
            if (protocol.actions.isNotEmpty()) {
                appendLine("Задачи: ${protocol.actions.size}")
                protocol.actions.take(10).forEach { item ->
                    appendLine(
                        "• ${item.task}" +
                            item.owner.takeIf { it.isNotBlank() }?.let { " — $it" }.orEmpty() +
                            item.due.takeIf { it.isNotBlank() }?.let { " — до $it" }.orEmpty()
                    )
                }
            }
            applied?.let {
                appendLine()
                appendLine(meetingProcessor.formatApplied(it, language))
            }
        }.trim()
        return SkillResult.Success(
            message,
            buildMap {
                put("path", note.absolutePath)
                put("summary", protocol.summary)
                put("decisions", protocol.decisions)
                put("actions", protocol.actions.map { it.task })
                put("applied", applied != null)
                applied?.let {
                    put("created_tasks", it.createdTasks)
                    put("created_events", it.createdEvents)
                    put("skipped", it.skipped)
                }
            },
            ResponseType.TEXT
        )
    }

    private fun resolveMeetingNote(params: Map<String, Any>): File? {
        val raw = sequenceOf("path", "file", "file_path")
            .mapNotNull { params[it]?.toString()?.trim() }
            .firstOrNull { it.isNotBlank() }
        if (raw != null) {
            val resolved = LocalFileResolver.resolve(context, raw)
            if (resolved != null && resolved.isFile && isInsideAppStorage(resolved)) {
                return resolved
            }
        }
        val dir = File(recorder.audioDir(), "meetings")
        return dir.listFiles()
            ?.filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            ?.maxByOrNull { it.lastModified() }
    }

    private fun parseBoolean(raw: Any?): Boolean = when (raw) {
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        else -> raw?.toString()?.trim()?.lowercase() in setOf("true", "1", "yes", "on")
    }

    private fun finishMeeting(title: String?): MeetingFinish? {
        val meeting = meetingRef.getAndSet(null) ?: return null
        meetingJob?.cancel()
        meetingJob = null
        _meetingUi.value = null
        cancelMeetingNotification()
        AudioSessionService.stop(context)
        releaseMeetingMic(meeting)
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
            markdown = markdown,
            language = meeting.language
        )
    }

    private fun postMeetingNotification(meeting: Meeting) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        AudioNotifications.ensureMeetingChannel(context)
        runCatching {
            NotificationManagerCompat.from(context).notify(
                AudioNotifications.MEETING_NOTIFICATION_ID,
                AudioNotifications.meeting(context, meeting.language, meeting.startedAt)
            )
        }
    }

    private fun cancelMeetingNotification() {
        runCatching {
            NotificationManagerCompat.from(context)
                .cancel(AudioNotifications.MEETING_NOTIFICATION_ID)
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
        private const val CHUNK_SECONDS = 45
        private const val CHUNK_TIMEOUT_MS = 75_000L
        private const val MAX_TRANSCRIBE_DURATION_MS = 10L * 60 * 1000

        private val AUDIO_EXTENSIONS = setOf(
            "m4a", "mp3", "wav", "aac", "ogg", "3gp", "flac", "opus"
        )

        private val COMMANDS = setOf(
            "record_start", "start_recording", "record_stop", "stop_recording",
            "record_cancel", "cancel_recording", "status", "transcribe", "transcribe_now",
            "transcribe_file", "file_transcribe", "transcribe_recording",
            "meeting_start", "meeting", "meeting_stop", "meeting_status",
            "meeting_process", "list"
        )
    }
}
