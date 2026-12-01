package com.pai.android.data.memory

import com.pai.android.data.detector.SignificanceDetector
import com.pai.android.data.graph.GraphAttributeInput
import com.pai.android.data.graph.GraphEntityInput
import com.pai.android.data.graph.GraphRelationInput
import com.pai.android.data.graph.MemoryGraphRepository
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
    private val memoryGraphRepository: MemoryGraphRepository,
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
                if (json != null) {
                    memoryGraphRepository.applyExtraction(
                        entities = parseGraphEntities(json),
                        relations = parseGraphRelations(json),
                        attributes = parseGraphAttributes(json),
                        sourceChatId = jobs.firstOrNull()?.chatId,
                        sourceMessageId = jobs.firstOrNull()?.userMessageId
                    )
                }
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

            Also build a small knowledge graph for people and relationships.
            Use "self" for the user. Relation types: spouse, partner, mother, father,
            parent, son, daughter, child, stepchild, stepmother, stepfather, brother,
            sister, sibling, grandmother, grandfather, grandchild, mother_in_law,
            father_in_law, son_in_law, daughter_in_law, friend, colleague, pet, other.
            Attributes: name, address, phone, email, birth_date, age, profession.
            If the user says "жена", "свекровь", "падчерица" etc., create the entity,
            the relation from self and name/address attributes. Do not invent relations.
            For "свекровь"/"тёща" use mother_in_law from self (or spouse → mother).
            For "падчерица"/"пасынок" use stepchild from self (or spouse → daughter/son).
            For "мама жены" use spouse → mother.

            Return ONLY JSON:
            {
              "facts":[{"source":1,"category":"personal_info|preferences|contacts|ai_info|global","key":"...","value":"...","confidence":0.9,"tags":"..."}],
              "entities":[{"ref":"e1","type":"person","name":"Анна","aliases":["жена"],"confidence":0.95,"gender":"female"}],
              "relations":[{"from":"self","type":"spouse","to":"e1","confidence":0.95}],
              "attributes":[{"entity":"e1","key":"name","value":"Анна","confidence":0.95}]
            }

            $dialogues
        """.trimIndent()
    }

    private fun parseGraphEntities(json: JSONObject): List<GraphEntityInput> {
        val array = json.optJSONArray("entities") ?: return emptyList()
        val result = mutableListOf<GraphEntityInput>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val name = obj.optString("name", "").trim()
            if (name.isBlank()) continue
            val aliases = mutableListOf<String>()
            val aliasesArray = obj.optJSONArray("aliases")
            if (aliasesArray != null) {
                for (j in 0 until aliasesArray.length()) {
                    aliasesArray.optString(j).takeIf { it.isNotBlank() }?.let { aliases.add(it) }
                }
            } else {
                obj.optString("aliases", "").split(',')
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .forEach { aliases.add(it) }
            }
            result.add(
                GraphEntityInput(
                    ref = obj.optString("ref", name).ifBlank { name },
                    type = obj.optString("type", "person"),
                    name = name,
                    aliases = aliases,
                    confidence = obj.optDouble("confidence", 0.8).toFloat(),
                    gender = obj.optString("gender", "").takeIf { it.isNotBlank() }
                )
            )
        }
        return result
    }

    private fun parseGraphRelations(json: JSONObject): List<GraphRelationInput> {
        val array = json.optJSONArray("relations") ?: return emptyList()
        val result = mutableListOf<GraphRelationInput>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val from = obj.optString("from", "self")
            val to = obj.optString("to", "")
            val type = obj.optString("type", "")
            if (to.isBlank() || type.isBlank()) continue
            result.add(
                GraphRelationInput(
                    fromRef = from,
                    type = type,
                    toRef = to,
                    confidence = obj.optDouble("confidence", 0.8).toFloat()
                )
            )
        }
        return result
    }

    private fun parseGraphAttributes(json: JSONObject): List<GraphAttributeInput> {
        val array = json.optJSONArray("attributes") ?: return emptyList()
        val result = mutableListOf<GraphAttributeInput>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val entity = obj.optString("entity", "")
            val key = obj.optString("key", "")
            val value = obj.optString("value", "")
            if (entity.isBlank() || key.isBlank() || value.isBlank()) continue
            result.add(
                GraphAttributeInput(
                    entityRef = entity,
                    key = key,
                    value = value,
                    confidence = obj.optDouble("confidence", 0.8).toFloat()
                )
            )
        }
        return result
    }

    private fun extractJson(text: String): JSONObject? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(text.substring(start, end + 1)) }.getOrNull()
    }
}
