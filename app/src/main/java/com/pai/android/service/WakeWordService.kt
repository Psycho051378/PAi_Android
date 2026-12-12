package com.pai.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.IBinder
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Log
import androidx.core.app.NotificationCompat
import com.pai.android.data.service.WakeWordDetector
import com.pai.android.agent.DecisionEngine
import com.pai.android.PaiApplication
import com.pai.android.agent.runtime.AgentRunRequest
import com.pai.android.agent.runtime.AgentTaskRunner
import com.pai.android.agent.runtime.AgentTaskSnapshot
import com.pai.android.agent.runtime.AgentTaskStatus
import com.pai.android.agent.runtime.AgentStepStatus
import com.pai.android.data.model.Message
import com.pai.android.data.repository.AiRepository
import com.pai.android.data.repository.ChatRepository
import com.pai.android.data.repository.MemoryRepository
import com.pai.android.data.repository.VoiceSettingsRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.util.Locale
import javax.inject.Inject

/**
 * Фоновый сервис для голосового управления.
 *
 * Режимы работы:
 * 1. SLEEP — слушает wake word (Vosk)
 * 2. LISTEN — активное распознавание речи (SpeechRecognizer с Service Context)
 * 3. RESPOND — AI обрабатывает и отвечает (TTS)
 */
@AndroidEntryPoint
class WakeWordService : Service() {

    companion object {
        private const val TAG = "WakeWordService"
        private const val CHANNEL_ID = "wake_word_service"
        private const val NOTIFICATION_ID = 1003

        const val ACTION_START = "com.pai.android.action.WAKE_WORD_START"
        const val ACTION_STOP = "com.pai.android.action.WAKE_WORD_STOP"
        const val ACTION_CANCEL = "com.pai.android.action.WAKE_WORD_CANCEL"
        const val ACTION_MANUAL_LISTEN = "com.pai.android.action.MANUAL_LISTEN"
        const val ACTION_PAUSE = "com.pai.android.action.WAKE_WORD_PAUSE"
        const val ACTION_RESUME = "com.pai.android.action.WAKE_WORD_RESUME"

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    @Inject
    lateinit var wakeWordDetector: WakeWordDetector

    @Inject
    lateinit var agentTaskRunner: AgentTaskRunner

    @Inject
    lateinit var aiRepository: AiRepository

    @Inject
    lateinit var voiceSettingsRepository: VoiceSettingsRepository

    @Inject
    lateinit var chatRepository: ChatRepository

    @Inject
    lateinit var memoryRepository: MemoryRepository

    @Inject
    lateinit var voiceSession: com.pai.android.agent.audio.VoiceSessionCoordinator

    @Inject
    lateinit var voskCommand: com.pai.android.data.service.VoskCommandRecognizer

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var paused = false
    @Volatile private var processing = false
    @Volatile private var speaking = false
    @Volatile private var followUpEnabled = true
    private var textToSpeech: TextToSpeech? = null
    private var isTtsReady = false

    // SpeechRecognizer создаётся с Service Context (не ApplicationContext!)
    private var speechRecognizer: SpeechRecognizer? = null
    @Volatile private var currentLanguage: String = Locale.getDefault().toLanguageTag()
    /** Имя голоса системного TTS; пусто — голос по умолчанию. */
    @Volatile private var currentTtsVoice: String = ""

    // ======================= Lifecycle =======================

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannel()
        initTts()
        Log.i(TAG, "WakeWordService created")
    }

    /**
     * Отменяет текущую обработку: останавливает TTS, прерывает AI, возвращает к wake word.
     */
    private var currentProcessJob: Job? = null
    /** Не запускать follow-up после «стоп»: пользователь явно завершил диалог. */
    @Volatile private var suppressFollowUp = false
    /** Пока агент работает, детектор временно слушает стоп-слова. */
    @Volatile private var stopWatchActive = false
    private var stopWatchSavedWord: String? = null

    private val toneGenerator: ToneGenerator by lazy {
        ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)
    }
    private val audioManager by lazy {
        getSystemService(AUDIO_SERVICE) as AudioManager
    }
    private var focusRequest: AudioFocusRequest? = null

    private fun playStartTone() {
        try { toneGenerator.startTone(ToneGenerator.TONE_PROP_PROMPT, 200) } catch (_: Exception) { }
    }

    private fun playStopTone() {
        try { toneGenerator.startTone(ToneGenerator.TONE_PROP_NACK, 200) } catch (_: Exception) { }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                paused = false
                startWakeWordDetection()
            }
            ACTION_STOP -> stopSelf()
            ACTION_CANCEL -> cancelCurrentOperation()
            ACTION_MANUAL_LISTEN -> startVoiceRecognition()
            ACTION_PAUSE -> {
                paused = true
                stopWakeWordDetection()
                updateNotification("⏸ Голосовое управление на паузе")
            }
            ACTION_RESUME -> {
                paused = false
                if (!processing && !speaking && !voiceSession.isHeld()) {
                    resumeWakeWord()
                }
            }
            null -> {
                // START_STICKY после смерти процесса: снова становимся
                // foreground и проверяем настройку, иначе система убьёт сервис.
                startForeground(NOTIFICATION_ID, buildNotification("🎤 PAI слушает..."))
                scope.launch {
                    val settings = voiceSettingsRepository.get()
                    if (settings.enabled) {
                        paused = false
                        startWakeWordDetection()
                    } else {
                        stopSelf()
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun cancelCurrentOperation() {
        Log.i(TAG, "⏹️ Cancel requested")
        suppressFollowUp = true
        stopStopWordWatch()
        stopSpeaking()
        currentProcessJob?.cancel()
        currentProcessJob = null
        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
        speechRecognizer = null
        updateNotification("⏹️ Прервано")
        scope.launch {
            delay(500)
            resumeWakeWord()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        stopWakeWordDetection()
        abandonAudioFocus()
        speechRecognizer?.destroy()
        speechRecognizer = null
        textToSpeech?.shutdown()
        scope.cancel()
        try { toneGenerator.release() } catch (_: Exception) { }
        Log.i(TAG, "WakeWordService destroyed")
        super.onDestroy()
    }

    // ======================= Wake Word Detection =======================

    private fun startWakeWordDetection() {
        startForeground(NOTIFICATION_ID, buildNotification("🎤 PAI слушает..."))
        if (paused || voiceSession.isHeld()) {
            updateNotification("⏸ Микрофон занят другим режимом")
            return
        }

        scope.launch {
            // Загружаем сохранённое ключевое слово
            val savedSettings = try {
                voiceSettingsRepository.settings.first()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load wake word settings", e)
                null
            }
            savedSettings?.let {
                wakeWordDetector.wakeWord = it.wakeWord
                currentLanguage = it.effectiveLanguage()
                currentTtsVoice = it.ttsVoice
                followUpEnabled = it.followUpEnabled
                Log.i(
                    TAG,
                    "Wake word loaded: '${it.wakeWord}', language=$currentLanguage"
                )
            }

            updateNotification("⏳ Проверка модели Vosk...")
            val ready = wakeWordDetector.initialize(currentLanguage)
            if (!ready) {
                updateNotification("❌ Модель не найдена")
                Log.e(TAG, "Vosk model not available. Download failed.")
                return@launch
            }

            bindWakeWordCallbacks()

            wakeWordDetector.start()
            Log.i(TAG, "Wake word detection started with Vosk")
        }
    }

    /**
     * На время выполнения длинной задачи детектор слушает не wake word,
     * а короткие стоп-слова. Это единственный способ прервать работу,
     * не доставая телефон: экран может быть выключен.
     */
    private fun startStopWordWatch() {
        if (paused || speaking || !processing || stopWatchActive) return
        stopWatchSavedWord = wakeWordDetector.wakeWord
        stopWatchActive = true
        val phrases = stopPhrases(wakeWordDetector.language)
        wakeWordDetector.wakeWord = phrases.joinToString(",")
        wakeWordDetector.onWakeWordDetected = {
            if (stopWatchActive) {
                Log.i(TAG, "🛑 Stop word detected")
                onVoiceStopRequested()
            }
        }
        wakeWordDetector.onError = { error -> Log.w(TAG, "Stop word error: $error") }
        wakeWordDetector.start()
        Log.i(TAG, "Stop-word watch started: ${phrases.joinToString("/")}")
    }

    private fun stopStopWordWatch() {
        if (!stopWatchActive && stopWatchSavedWord == null) return
        stopWatchActive = false
        wakeWordDetector.stop()
        stopWatchSavedWord?.let { wakeWordDetector.wakeWord = it }
        stopWatchSavedWord = null
        bindWakeWordCallbacks()
    }

    private fun onVoiceStopRequested() {
        suppressFollowUp = true
        stopStopWordWatch()
        cancelCurrentOperation()
    }

    private fun bindWakeWordCallbacks() {
        wakeWordDetector.onWakeWordDetected = {
            if (paused || voiceSession.isHeld() || stopWatchActive) {
                Log.d(TAG, "Wake word ignored: paused or microphone busy")
            } else {
                Log.i(TAG, "🎤 Wake word detected!")
                stopSpeaking()
                updateNotification("🎧 Слушаю...")
                startVoiceRecognition()
            }
        }
        wakeWordDetector.onError = { error -> Log.w(TAG, "WakeWord error: $error") }
    }

    private fun stopPhrases(language: String): List<String> =
        if (language.lowercase().startsWith("en")) {
            listOf("stop", "cancel")
        } else {
            listOf("стоп", "отмена", "хватит")
        }

    private fun stopWakeWordDetection() {
        wakeWordDetector.stop()
        wakeWordDetector.onWakeWordDetected = null
        wakeWordDetector.onError = null
    }

    // ======================= Voice Recognition =======================

    private fun startVoiceRecognition(followUp: Boolean = false) {
        suppressFollowUp = false
        stopStopWordWatch()
        wakeWordDetector.stop()
        updateNotification(if (followUp) "🎧 Слушаю продолжение..." else "🎧 Распознаю речь...")

        // Ждём 300мс, чтобы микрофон полностью освободился от Vosk
        // SpeechRecognizer обязательно должен работать на main thread!
        scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            delay(300)
            val language = withContext(Dispatchers.IO) {
                runCatching { voiceSettingsRepository.get().effectiveLanguage() }
                    .getOrDefault(currentLanguage)
            }
            currentLanguage = language
            launchRecognizer(language, followUp)
        }
    }

    private fun startOfflineRecognition(language: String) {
        updateNotification("🎧 Офлайн-распознавание...")
        currentProcessJob = scope.launch {
            val text = voskCommand.listen(language)
            if (text.isNullOrBlank()) {
                speakResponse("Не расслышал. Попробуйте ещё раз.")
                delay(2000)
                resumeWakeWord()
            } else {
                Log.i(TAG, "✅ Vosk command: $text")
                updateNotification("💬 $text")
                processWithAI(text)
            }
        }
    }

    private fun launchRecognizer(language: String, followUp: Boolean) {
        try {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                Log.w(TAG, "SpeechRecognizer not available, using Vosk")
                startOfflineRecognition(language)
                return
            }

            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this@WakeWordService)

            speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    Log.d(TAG, "SpeechRecognizer ready")
                    playStartTone()
                    updateNotification(if (followUp) "🎧 Слушаю продолжение..." else "🎧 Слушаю...")
                }
                override fun onBeginningOfSpeech() {
                    updateNotification("🎤 Говорите...")
                }
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    playStopTone()
                    updateNotification("⏳ Обрабатываю...")
                }
                override fun onError(error: Int) {
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH -> "no match"
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "timeout"
                        SpeechRecognizer.ERROR_NETWORK -> "network"
                        SpeechRecognizer.ERROR_CLIENT -> "client"
                        else -> "code $error"
                    }
                    playStopTone()
                    Log.w(TAG, "SpeechRecognizer error: $msg")
                    speechRecognizer?.destroy()
                    speechRecognizer = null
                    if (followUp) {
                        // Тишина после ответа — просто возвращаемся к wake word.
                        scope.launch { resumeWakeWord() }
                    } else if (error == SpeechRecognizer.ERROR_NETWORK ||
                        error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                        error == SpeechRecognizer.ERROR_SERVER
                    ) {
                        // Сеть недоступна — просим повторить офлайн-распознавание.
                        speakResponse("Нет сети. Повторите команду.")
                        scope.launch {
                            delay(800)
                            startOfflineRecognition(language)
                        }
                    } else {
                        speakResponse("Не расслышал. Попробуйте ещё раз.")
                        scope.launch { delay(2000); resumeWakeWord() }
                    }
                }
                override fun onResults(results: Bundle?) {
                    playStopTone()
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                    if (text != null) {
                        Log.i(TAG, "✅ Recognized: $text")
                        updateNotification("💬 $text")
                        speechRecognizer?.destroy()
                        speechRecognizer = null
                        currentProcessJob = scope.launch { processWithAI(text) }
                    } else {
                        Log.w(TAG, "Empty recognition result")
                        speechRecognizer?.destroy()
                        speechRecognizer = null
                        resumeWakeWord()
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Говорите...")
                if (followUp) {
                    putExtra(
                        RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                        1_200L
                    )
                    putExtra(
                        RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                        900L
                    )
                    putExtra(
                        RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS,
                        500L
                    )
                }
            }

            speechRecognizer?.startListening(intent)

        } catch (e: Exception) {
            Log.e(TAG, "Voice recognition failed", e)
            speechRecognizer?.destroy()
            speechRecognizer = null
            speakResponse("Произошла ошибка при распознавании.")
            scope.launch { delay(2000); resumeWakeWord() }
        }
    }

    // ======================= AI Processing =======================

    private suspend fun processWithAI(text: String) {
        processing = true
        suppressFollowUp = false
        updateNotification("🤖 Думаю...")
        DecisionEngine.isProcessingVoice = true

        val progressJob = startProgressObserver()
        // Стоп-слово слушаем только на время длинной задачи: короткий ответ
        // не должен лишний раз дёргать микрофон.
        val stopWatchJob = scope.launch {
            delay(1_200)
            if (processing && !speaking) startStopWordWatch()
        }

        try {
            // Получаем контекст последних сообщений из чата
            val chatContext = buildVoiceContext()

            // Голос идёт через тот же supervised runtime, что и текст.
            // В фоне interactiveApproval=false: внешнее действие не будет
            // ждать 5 минут без UI, а сразу вернёт ошибку.
            val chatId = DecisionEngine.lastChatId ?: "voice"
            val run = agentTaskRunner.run(
                AgentRunRequest(
                    query = text,
                    context = chatContext,
                    chatId = chatId,
                    interactiveApproval = PaiApplication.isForeground
                )
            )
            // Перед озвучкой освобождаем микрофон: иначе TTS попадёт
            // в детектор стоп-слов и оборвёт сам себя.
            stopStopWordWatch()

            if (run.success) {
                val rawAnswer = run.answer
                Log.i(TAG, "🤖 AI raw response (${rawAnswer.length} chars)")

                // Отправляем полный ответ в чат
                if (DecisionEngine.lastChatId != null) {
                    DecisionEngine.Companion.pendingNotificationResult = "🎤 **$text**\n\n$rawAnswer"
                }

                // Проверяем настройку TTS
                val currentSettings = voiceSettingsRepository.settings.first()
                currentLanguage = currentSettings.effectiveLanguage()
                currentTtsVoice = currentSettings.ttsVoice
                followUpEnabled = currentSettings.followUpEnabled
                if (currentSettings.ttsEnabled) {
                    val cleanAnswer = cleanForTts(rawAnswer)
                    Log.i(TAG, "🗣️ Clean for TTS: ${cleanAnswer.take(100)}...")
                    speakResponse(cleanAnswer)
                } else {
                    Log.i(TAG, "🔇 TTS disabled, skipping voice")
                    if (followUpEnabled && !suppressFollowUp) startVoiceRecognition(followUp = true)
                    else resumeWakeWord()
                }
            } else {
                val error = run.error ?: "Не удалось выполнить голосовую задачу"
                Log.w(TAG, "AI error: $error")
                speakResponse("Произошла ошибка: ${error.take(100)}")
                delay(2000)
                resumeWakeWord()
            }
        } catch (e: CancellationException) {
            // Пользователь сказал «стоп» или нажал кнопку в уведомлении.
            Log.i(TAG, "Voice task cancelled")
            stopStopWordWatch()
            suppressFollowUp = true
            processing = false
            DecisionEngine.isProcessingVoice = false
            updateNotification("⏹️ Остановлено")
            speakResponse("Остановлено.")
            throw e
        } catch (e: Exception) {
            stopStopWordWatch()
            Log.e(TAG, "AI processing error", e)
            speakResponse("Произошла ошибка. Попробуйте ещё раз.")
            delay(2000)
            resumeWakeWord()
        } finally {
            stopWatchJob.cancel()
            stopStopWordWatch()
            progressJob.cancel()
            processing = false
            DecisionEngine.isProcessingVoice = false
        }
    }

    /** Показывает в уведомлении текущий шаг агента, а не статичное «Думаю». */
    private fun startProgressObserver(): Job = scope.launch {
        agentTaskRunner.activeTask
            .collect { snapshot ->
                if (!processing || speaking || snapshot == null) return@collect
                if (snapshot.status in setOf(
                        AgentTaskStatus.COMPLETED,
                        AgentTaskStatus.FAILED,
                        AgentTaskStatus.CANCELLED
                    )
                ) {
                    return@collect
                }
                updateNotification(progressText(snapshot))
            }
    }

    private fun progressText(snapshot: AgentTaskSnapshot): String {
        val running = snapshot.steps.firstOrNull { it.status == AgentStepStatus.RUNNING }
        return when (snapshot.status) {
            AgentTaskStatus.PLANNING -> "🤖 Планирую…"
            AgentTaskStatus.RUNNING -> running?.let { "🤖 ${it.title}" } ?: "🤖 Выполняю…"
            AgentTaskStatus.VERIFYING -> "🔎 Проверяю результат…"
            AgentTaskStatus.AWAITING_APPROVAL -> "⚠️ Подтвердите действие на экране"
            else -> "🤖 Думаю…"
        }
    }

    /**
     * Adapts AI response for natural TTS output.
     * LLM rewrites numbers as words, removes code/logs, formats for speech.
     * Prompt is English, output in user's language.
     */
    private suspend fun cleanForTts(rawText: String): String {
        if (rawText.length < 200) return stripFormatting(rawText)

        return try {
            val resp = aiRepository.sendMessage(
                messages = listOf(Message.createUserMessage("tts_clean",
                    """Adapt this AI response for text-to-speech output.

RULES:
- Remove: code blocks, execution logs, improvement suggestions, technical details, duplicates
- Convert ALL numbers to words (25 → "twenty-five", 2026 → "two thousand twenty-six")
- Expand abbreviations: "°C" → "degrees", "%" → "percent", "m/s" → "meters per second", "km/h" → "kilometers per hour"
- Remove emojis, markdown, brackets, special characters — plain text only
- Keep 2-3 short sentences max, one paragraph
- Output ONLY the cleaned text, no explanations

Source text (reply in the SAME LANGUAGE as this source text):
$rawText""".trimIndent())),
                systemPrompt = "You are a TTS text editor. Output ONLY cleaned spoken text. Numbers as words, no symbols, no formatting. Reply in the SAME LANGUAGE as the source text below.",
                memoryContext = ""
            )
            val cleaned = if (resp.isSuccess) resp.getOrThrow().text.trim() else rawText
            stripFormatting(cleaned).ifBlank { stripFormatting(rawText) }
        } catch (e: Exception) {
            Log.w(TAG, "cleanForTts failed: ${e.message}")
            stripFormatting(rawText)
        }
    }

    // ======================= TTS =======================

    private fun initTts() {
        textToSpeech = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                isTtsReady = true
                Log.i(TAG, "TTS initialized")
            }
        }
    }

    /** Переключает TTS на язык настройки; при отсутствии — безопасный fallback. */
    private fun applyTtsLanguage() {
        val tts = textToSpeech ?: return
        val requested = Locale.forLanguageTag(currentLanguage)
        val result = tts.setLanguage(requested)
        val effective: Locale
        if (result == TextToSpeech.LANG_MISSING_DATA ||
            result == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            val fallback = if (currentLanguage.startsWith("ru")) {
                Locale("ru", "RU")
            } else {
                Locale.US
            }
            val fallbackResult = tts.setLanguage(fallback)
            effective = fallback
            isTtsReady = fallbackResult == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
                fallbackResult == TextToSpeech.LANG_AVAILABLE
            Log.w(TAG, "TTS language $currentLanguage unavailable, fallback=$fallback")
        } else {
            effective = requested
            isTtsReady = true
        }
        applyTtsVoice(tts, effective)
    }

    /** Применяет выбранный в настройках голос, если он есть и подходит по языку. */
    private fun applyTtsVoice(tts: TextToSpeech, locale: Locale) {
        val name = currentTtsVoice
        if (name.isBlank()) return
        val voice = runCatching {
            tts.voices?.firstOrNull { it.name == name }
        }.getOrNull()
        if (voice == null) {
            Log.w(TAG, "TTS voice '$name' not found in engine, using default")
            return
        }
        if (!voice.locale.language.equals(locale.language, ignoreCase = true)) {
            Log.w(TAG, "TTS voice '$name' locale ${voice.locale} does not match $locale")
            return
        }
        val result = runCatching { tts.setVoice(voice) }.getOrDefault(TextToSpeech.ERROR)
        Log.i(TAG, "TTS voice applied: $name (result=$result)")
    }

    /**
     * Формирует полный контекст для голосового запроса (как в текстовом чате).
     * Включает: последние 5 сообщений, дневную память, факты, суммаризации.
     */
    private suspend fun buildVoiceContext(): String {
        val lastChatId = DecisionEngine.lastChatId ?: return ""
        val contextBuilder = StringBuilder()

        try {
            // 1. Последние 5 сообщений из чата
            val messages = chatRepository.getMessages(lastChatId)
            val recentMessages = messages.takeLast(5)
            if (recentMessages.isNotEmpty()) {
                contextBuilder.appendLine("💬 **Last messages in chat:**")
                recentMessages.forEach { msg ->
                    val role = if (msg.role == com.pai.android.data.model.MessageRole.USER) "👤 User" else "🤖 Assistant"
                    contextBuilder.appendLine("$role: ${msg.content.take(500)}")
                }
                contextBuilder.appendLine()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Context chat history error: ${e.message}")
        }

        try {
            // 2. Поиск в дневной памяти (по последнему запросу)
            val lastMsg = chatRepository.getMessages(lastChatId).lastOrNull()
            val query = lastMsg?.content?.take(100) ?: ""
            val temporalMemory = memoryRepository.searchTemporalMemory(query)
            if (temporalMemory.isNotBlank()) {
                contextBuilder.appendLine("📅 **Daily memory:**")
                contextBuilder.appendLine(temporalMemory)
                contextBuilder.appendLine()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Context temporal memory error: ${e.message}")
        }

        try {
            // 3. Факты из постоянной памяти
            val factsText = memoryRepository.formatFactsForPrompt("")
            if (factsText.isNotBlank()) {
                contextBuilder.appendLine(factsText)
                contextBuilder.appendLine()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Context facts error: ${e.message}")
        }

        return contextBuilder.toString()
    }

    /**
     * Прерывает текущее озвучивание.
     * Вызывается при обнаружении wake word во время TTS.
     */
    private fun stopSpeaking() {
        speaking = false
        textToSpeech?.stop()
        abandonAudioFocus()
        Log.d(TAG, "TTS stopped")
    }

    private fun speakResponse(text: String) {
        if (!isTtsReady) {
            Log.w(TAG, "TTS not ready")
            resumeWakeWord()
            return
        }
        applyTtsLanguage()
        val shortText = if (text.length > 2000) text.take(2000) + "..." else text
        speaking = true
        updateNotification("🔊 $shortText")
        requestAudioFocus()

        val chunks = splitForSpeech(shortText)
        if (chunks.isEmpty()) {
            speaking = false
            abandonAudioFocus()
            resumeWakeWord()
            return
        }
        val base = "tts_${System.currentTimeMillis()}"
        val lastId = "${base}_${chunks.lastIndex}"
        textToSpeech?.setOnUtteranceProgressListener(
            object : android.speech.tts.UtteranceProgressListener() {
                override fun onDone(utteranceId: String?) {
                    if (utteranceId != null && utteranceId != lastId) return
                    speaking = false
                    abandonAudioFocus()
                    Log.d(TAG, "TTS completed, resuming in 500ms")
                    val allowFollowUp = followUpEnabled && !suppressFollowUp
                    suppressFollowUp = false
                    scope.launch {
                        delay(if (allowFollowUp) 700 else 500)
                        if (allowFollowUp && !paused && !voiceSession.isHeld()) {
                            startVoiceRecognition(followUp = true)
                        } else {
                            resumeWakeWord()
                        }
                    }
                }

                override fun onError(utteranceId: String?) {
                    speaking = false
                    abandonAudioFocus()
                    Log.w(TAG, "TTS error")
                    scope.launch { resumeWakeWord() }
                }

                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    if (utteranceId != null && utteranceId != lastId) return
                    speaking = false
                    abandonAudioFocus()
                    Log.d(TAG, "TTS stopped (interrupted=$interrupted)")
                    scope.launch {
                        delay(300)
                        resumeWakeWord()
                    }
                }

                override fun onStart(utteranceId: String?) {
                    Log.d(TAG, "TTS started")
                }
            }
        )

        chunks.forEachIndexed { index, chunk ->
            val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            textToSpeech?.speak(chunk, mode, null, "${base}_$index")
        }
    }

    private fun splitForSpeech(text: String): List<String> {
        val clean = text.trim()
        if (clean.isBlank()) return emptyList()
        val sentences = clean.split(Regex("(?<=[.!?])\\s+"))
        val chunks = mutableListOf<String>()
        var current = StringBuilder()
        for (sentence in sentences) {
            if (current.isNotEmpty() && current.length + sentence.length > 320) {
                chunks += current.toString()
                current = StringBuilder()
            }
            if (sentence.length > 500) {
                sentence.chunked(500).forEach { part ->
                    if (current.isNotEmpty()) {
                        chunks += current.toString()
                        current = StringBuilder()
                    }
                    chunks += part
                }
            } else {
                if (current.isNotEmpty()) current.append(' ')
                current.append(sentence)
            }
        }
        if (current.isNotEmpty()) chunks += current.toString()
        return chunks.filter { it.isNotBlank() }.take(20)
    }

    private fun requestAudioFocus() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val request = AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
                    .setAudioAttributes(attributes)
                    .setOnAudioFocusChangeListener { }
                    .build()
                focusRequest = request
                audioManager.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        }
    }

    private fun abandonAudioFocus() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                focusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null)
            }
        }
    }

    // ======================= Helpers =======================

    /**
     * Удаляет markdown-разметку и эмодзи для TTS.
     * Оставляет только текст, базовую пунктуацию и пробелы.
     */
    private fun stripFormatting(text: String): String {
        return text
            // Markdown: **bold**, *italic*, __underline__, ~~strikethrough~~, `code`, ```block```
            .replace(Regex("""[*_~`#]{1,3}"""), "")
            // Ссылки [text](url) → text
            .replace(Regex("""\[([^]]+)]\([^)]+\)"""), "$1")
            // URL bare
            .replace(Regex("""https?://\S+"""), "")
            // Всё кроме букв, цифр, пробелов и . , ! ? - : ; '
            .filter { c ->
                c.isLetterOrDigit() || c.isWhitespace() ||
                c in ".!?,-:;'\"()"
            }
            // Множественные пробелы → один
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
    }

    private fun resumeWakeWord() {
        if (paused || processing || speaking || voiceSession.isHeld() || stopWatchActive) {
            updateNotification("⏸ Микрофон занят другим режимом")
            return
        }
        updateNotification("🎤 PAI слушает...")
        bindWakeWordCallbacks()
        wakeWordDetector.start()
    }

    private fun updateNotification(text: String) {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "PAI Voice Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Фоновый сервис голосового управления"
                setShowBadge(false)
            }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        // PendingIntent для кнопки отмены
        val cancelIntent = android.app.PendingIntent.getService(
            this,
            0,
            Intent(this, WakeWordService::class.java).apply { action = ACTION_CANCEL },
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("PAI Voice")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .addAction(
                android.R.drawable.ic_media_pause,
                "⏹ Стоп",
                cancelIntent
            )
            .build()
    }
}
