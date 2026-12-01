package com.pai.android.data.memory

import com.pai.android.data.detector.SignificanceDetector
import com.pai.android.data.local.MemorySupportDao
import com.pai.android.data.model.FactExtractionJobEntity
import com.pai.android.data.model.Message
import com.pai.android.data.repository.AiRepository
import com.pai.android.data.repository.MemoryRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Фоновое извлечение фактов: очередь в Room, батч из нескольких диалогов,
 * один LLM-вызов на батч, запись через conflict-aware upsert.
 *
 * Шум/короткие реплики не ставятся в очередь; явное «запомни» — ставится.
 */
@Singleton
class FactExtractionService @Inject constructor(
    private val supportDao: MemorySupportDao,
    private val aiRepository: AiRepository,
    private val memoryRepository: MemoryRepository,
    private val significanceDetector: SignificanceDetector,
    private val defaultDispatcher: CoroutineDispatcher
) {

    private val scope = CoroutineScope(SupervisorJob() + defaultDispatcher)
    private val mutex = Mutex()
    private var scheduledJob: Job? = null

    @Volatile
    private var didResetStaleJobs = false

    suspend fun enqueue(chatId: String, userMessage: Message?, assistantMessage: Message) {
        if (userMessage == null || !shouldQueue(userMessage)) return
        val job = FactExtractionJobEntity(
            chatId = chatId,
            userMessageId = userMessage.id,
            assistantMessageId = assistantMessage.id,
            userText = userMessage.content.take(4000),
            assistantText = assistantMessage.content.take(4000)
        )
        supportDao.insertJob(job)
        scheduleProcessing()
    }

    /** Немедленная обработка (старт приложения, WorkManager, ручная команда). */
    suspend fun processPending(batchLimit: Int = 5): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!didResetStaleJobs) {
                supportDao.resetProcessingJobs()
                didResetStaleJobs = true
            }
            val jobs = supportDao.getPendingJobs(batchLimit)
            if (jobs.isEmpty()) return@withContext 0

            jobs.forEach { job ->
                supportDao.setJobState(
                    id = job.id,
                    status = FactExtractionJobEntity.STATUS_PROCESSING,
                    attempts = job.attempts,
                    error = null
                )
            }

            try {
                val prompt = buildBatchPrompt(jobs)
                val response = aiRepository.sendMessage(
                    messages = listOf(Message.createUserMessage("fact_batch", prompt)),
                    systemPrompt = "You extract facts. Return ONLY valid JSON.",
                    memoryContext = ""
                )
                val text = response.getOrThrow().text
                val json = extractJson(text)
                val factsArray = json?.optJSONArray("facts")
                if (factsArray != null) {
                    for (i in 0 until factsArray.length()) {
                        val obj = factsArray.optJSONObject(i) ?: continue
                        val sourceIndex = (obj.optInt("source", 1) - 1).coerceIn(0, jobs.lastIndex)
                        val job = jobs[sourceIndex]
                        val category = obj.optString("category", "global").lowercase()
                        val key = obj.optString("key", "").lowercase()
                        val value = obj.optString("value", "")
                        val confidence = obj.optDouble("confidence", 0.8).toFloat()
                        if (key.isBlank() || value.isBlank()) continue
                        memoryRepository.upsertExtractedFact(
                            category = category,
                            key = key,
                            value = value,
                            confidence = confidence,
                            scope = when (category) {
                                "ai_info" -> "ai"
                                "global" -> "global"
                                else -> "user"
                            },
                            tags = obj.optString("tags", "").takeIf { it.isNotBlank() },
                            sourceChatId = job.chatId,
                            sourceMessageId = job.userMessageId,
                            extractorVersion = "llm-batch-v2"
                        )
                    }
                }
                jobs.forEach { job ->
                    supportDao.setJobState(
                        id = job.id,
                        status = FactExtractionJobEntity.STATUS_DONE,
                        attempts = job.attempts + 1,
                        error = null
                    )
                }
                jobs.size
            } catch (e: Exception) {
                println("⚠️ Fact extraction batch failed: ${e.message}")
                jobs.forEach { job ->
                    val attempts = job.attempts + 1
                    val retry = attempts < 3
                    supportDao.setJobState(
                        id = job.id,
                        status = if (retry) FactExtractionJobEntity.STATUS_PENDING else FactExtractionJobEntity.STATUS_FAILED,
                        attempts = attempts,
                        error = e.message?.take(300)
                    )
                }
                0
            }
        }
    }

    private fun scheduleProcessing() {
        scheduledJob?.cancel()
        scheduledJob = scope.launch {
            // Небольшой debounce: несколько сообщений подряд уйдут одним батчем.
            delay(10_000L)
            runCatching { processPending() }
        }
    }

    private fun shouldQueue(message: Message): Boolean {
        val text = message.content.trim()
        if (text.length < 8) return false
        // Секреты не отправляем в LLM и не сохраняем автоматически.
        if (MemorySafety.looksLikeSecret(text)) return false
        if (significanceDetector.isNoiseMessage(message)) return false
        if (text.contains("запомни", true) || text.contains("remember", true)) return true
        if (significanceDetector.isCriticalMessage(message)) return true
        if (significanceDetector.isHighSignificanceMessage(message)) return true
        if (significanceDetector.isMediumSignificanceMessage(message)) return true
        // Содержательная реплика без ключевых слов тоже может содержать факт.
        return text.length >= 40
    }

    private fun buildBatchPrompt(jobs: List<FactExtractionJobEntity>): String {
        val dialogues = jobs.mapIndexed { index, job ->
            """
            Dialogue ${index + 1}
            User: ${job.userText}
            Assistant: ${job.assistantText}
            """.trimIndent()
        }.joinToString("\n\n---\n\n")

        return """
            Extract durable facts about the user, the assistant, their preferences and projects.
            Ignore small talk, weather, transient states and assistant guesses.
            Do not extract passwords, passports, bank cards or other secrets.
            Use English snake_case keys; values in the original language.
            For information the user states explicitly about themselves or family
            (names, addresses, contacts), use confidence 0.95-1.0.
            Confidence: 1.0 explicit, 0.9 clear, 0.7 assumed, below 0.9 goes to user review.

            Return ONLY JSON:
            {"facts":[{"source":1,"category":"personal_info|preferences|contacts|ai_info|global","key":"...","value":"...","confidence":0.9,"tags":"..."}]}

            $dialogues
        """.trimIndent()
    }

    private fun extractJson(text: String): JSONObject? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(text.substring(start, end + 1)) }.getOrNull()
    }
}
