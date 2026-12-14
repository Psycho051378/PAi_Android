package com.pai.android.agent.tools

import com.pai.android.agent.AgentTool
import com.pai.android.agent.BaseAgentTool
import com.pai.android.agent.ToolResult
import com.pai.android.data.repository.MemoryRepository
import com.pai.android.data.repository.AiRepository
import com.pai.android.data.model.PermanentMemory
import com.pai.android.data.model.PermanentMemory.Companion.Scopes
import com.pai.android.data.model.Message
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Инструмент для работы с памятью (фактами и дневными записями).
 * Умеет парсить естественно-языковое содержимое на отдельные факты через AI.
 */
class MemoryTool constructor(
    private val memoryRepository: MemoryRepository,
    private val aiRepository: AiRepository? = null
) : BaseAgentTool() {
    
    override val name: String = "memory"
    
    override val description: String = """
        Assistant memory operations.
        Search facts, save or update information, delete facts, analyze daily records.
        A broad "what do you know about me" must return all user/global facts,
        including candidates marked as unconfirmed.
        Facts stored in three scopes: user, ai, global.
    """.trimIndent()
    
    override val parametersSchema: String = """
        {
            "type": "object",
            "properties": {
                "command": {
                    "type": "string",
                    "enum": ["search_facts", "save_fact", "update_fact", "delete_fact", "get_fact", "search_daily", "summarize_period", "explain_fact", "history_fact", "restore_fact"],
                    "description": "Команда для выполнения"
                },
                "query": {
                    "type": "string",
                    "description": "Поисковый запрос (для search_facts, search_daily)"
                },
                "scope": {
                    "type": "string",
                    "enum": ["user", "ai", "global", "all"],
                    "description": "Область памяти (user - информация о пользователе, ai - об ассистенте, global - общая информация)",
                    "default": "all"
                },
                "category": {
                    "type": "string",
                    "enum": ["personal_info", "ai_info", "preferences", "contacts", "locations", "projects", "context", "tasks"],
                    "description": "Категория факта (для save_fact, get_fact). personal_info — о пользователе, ai_info — об ассистенте, preferences — предпочтения пользователя"
                },
                "key": {
                    "type": "string",
                    "description": "Ключ факта (для save_fact, get_fact)"
                },
                "value": {
                    "type": "string",
                    "description": "Значение факта (для save_fact)"
                },
                "confidence": {
                    "type": "number",
                    "minimum": 0,
                    "maximum": 1,
                    "description": "Уверенность в факте (0-1, для save_fact)",
                    "default": 0.9
                },
                "tags": {
                    "type": "string",
                    "description": "Теги через запятую (для save_fact/update_fact)"
                },
                "id": {
                    "type": "string",
                    "description": "ID факта (для update_fact/delete_fact; альтернатива category+key)"
                },
                "new_key": {
                    "type": "string",
                    "description": "Новый ключ факта (для update_fact)"
                },
                "limit": {
                    "type": "integer",
                    "minimum": 1,
                    "maximum": 100,
                    "description": "Лимит результатов",
                    "default": 10
                },
                "start_date": {
                    "type": "string",
                    "description": "Начальная дата в формате YYYY-MM-DD (для summarize_period)"
                },
                "end_date": {
                    "type": "string",
                    "description": "Конечная дата в формате YYYY-MM-DD (для summarize_period)"
                }
            },
            "required": ["command"]
        }
    """.trimIndent()
    
    override val requiresConfirmation: Boolean = false

    override fun requiresConfirmationFor(params: Map<String, Any>): Boolean {
        val command = (params["command"] ?: params["action"]).toString().lowercase()
        return command in setOf("delete_fact", "delete", "forget", "remove")
    }

    override suspend fun execute(params: Map<String, Any>): ToolResult {
        return try {
            // Маппинг: LocalReAct описывает memory(action, text, query), а MemoryTool ждёт command
            val command = if (params.containsKey("command")) {
                getStringParam(params, "command")
            } else {
                when (getStringParam(params, "action")) {
                    "search" -> "search_facts"
                    "save" -> "save_fact"
                    "recall" -> "get_fact"
                    else -> null
                }
            } ?: return ToolResult.Error("Параметр 'command' не найден или имеет неверный тип")
            
            when (command) {
                "search_facts", "search", "find", "recall" -> executeSearchFacts(params)
                "save_fact", "save", "remember", "store" -> executeSaveFact(params)
                "update_fact", "update", "edit" -> executeUpdateFact(params)
                "delete_fact", "forget", "remove" -> executeDeleteFact(params)
                "get_fact", "get", "lookup" -> executeGetFact(params)
                "explain_fact", "explain" -> executeExplainFact(params)
                "history_fact", "history" -> executeHistoryFact(params)
                "restore_fact", "restore" -> executeRestoreFact(params)
                "search_daily" -> executeSearchDaily(params)
                "summarize_period" -> executeSummarizePeriod(params)
                else -> ToolResult.Error("Неизвестная команда: $command")
            }
        } catch (e: Exception) {
            ToolResult.Error("Ошибка выполнения: ${e.message}")
        }
    }
    
    private suspend fun executeSearchFacts(params: Map<String, Any>): ToolResult {
        val query = getStringParam(params, "query")
        val scope = params["scope"] as? String ?: "all"
        val limit = params["limit"] as? Int ?: 10
        
        val scopeFilter = scope.takeIf { it != "all" }
        var facts = memoryRepository.searchActiveFacts(
            query = query,
            scope = scopeFilter,
            limit = limit
        )

        // Токен-поиск не нашёл конкретных совпадений — это может быть
        // широкий вопрос («что ты знаешь обо мне»). Отдаём профиль,
        // не проверяя формулировку по списку фраз.
        if (facts.isEmpty()) {
            facts = memoryRepository.getProfileFacts(
                scope = scopeFilter,
                limit = maxOf(limit, 24)
            )
        }
        
        return if (facts.isNotEmpty()) {
            val output = StringBuilder()
            output.append("Найдено фактов: ${facts.size}\n\n")
            
            facts.groupBy { it.scope }.forEach { (scopeGroup, scopeFacts) ->
                output.append("${getScopeEmoji(scopeGroup)} $scopeGroup:\n")
                scopeFacts.forEach { fact ->
                    output.append("- ${fact.key}: ${fact.value}")
                    if (fact.status == PermanentMemory.STATUS_CANDIDATE) {
                        output.append(" (кандидат, уверенность: ${String.format("%.1f", fact.confidence)}, ждёт подтверждения)")
                    } else if (fact.confidence < 1.0f) {
                        output.append(" (уверенность: ${String.format("%.1f", fact.confidence)})")
                    }
                    if (!fact.tags.isNullOrEmpty()) {
                        output.append(" [${fact.tags}]")
                    }
                    output.append("\n")
                }
                output.append("\n")
            }
            
            ToolResult.Success(
                output = output.toString(),
                data = mapOf(
                    "query" to query,
                    "scope" to scope,
                    "total_facts" to facts.size,
                    "facts" to facts.map { it.toMap() },
                    "goal_achieved" to true
                )
            )
        } else {
            ToolResult.Success(
                output = "По запросу \"$query\" фактов не найдено",
                data = mapOf("query" to query, "scope" to scope, "total_facts" to 0, "goal_achieved" to true)
            )
        }
    }
    
    private suspend fun executeSaveFact(params: Map<String, Any>): ToolResult {
        // LocalReAct передаёт text (содержимое) и query (поиск/описание) — маппим
        // Категория без явного указания: не предполагаем personal_info — AI сам разберёт
        val category = if (params.containsKey("category")) getStringParam(params, "category") else ""
        val key = if (params.containsKey("key")) getStringParam(params, "key") else params["query"]?.toString()?.take(80) ?: ""
        val value = if (params.containsKey("value")) getStringParam(params, "value") else params["text"]?.toString() ?: ""
        val confidence = (params["confidence"] as? Number)?.toFloat() ?: 0.9f
        val tags = params["tags"] as? String
        
        // Если категория не указана — выводим её из ключа, чтобы личные
        // факты не оседали в global и не терялись в общем досье.
        val effectiveCategory = category.ifBlank { inferCategory(key) }
        
        // Если value содержит несколько фактов (длинный текст) — пробуем распарсить через AI
        if (value.length > 30 && aiRepository != null && (key.isBlank() || key.length > 40 || key == value.take(50))) {
            val parsedFacts = parseFactsWithAI(value, effectiveCategory)
            if (parsedFacts.isNotEmpty()) {
                var savedCount = 0
                for ((cat, k, v, conf, sc, tg) in parsedFacts) {
                    val resolvedScope = sc ?: when {
                        cat.contains("personal", ignoreCase = true) -> "user"
                        cat.contains("ai", ignoreCase = true) -> "ai"
                        else -> "user"
                    }
                    val resolvedTags = if (tg.isNullOrBlank()) tags else tg
                    val resolvedConf = if (conf != null) conf else confidence
                    memoryRepository.upsertExtractedFact(
                        category = cat,
                        key = k,
                        value = v,
                        confidence = resolvedConf,
                        scope = resolvedScope,
                        tags = resolvedTags,
                        extractorVersion = "agent",
                        explicitUser = true
                    )
                    savedCount++
                }
                return ToolResult.Success(
                    output = "Сохранено $savedCount фактов из текста:\n" +
                        parsedFacts.joinToString("\n") { (cat, k, v, conf, _, _) ->
                            "  [$cat] $k = $v (${ String.format("%.0f", (conf ?: 0.9f) * 100f) }%)"
                        },
                    data = mapOf("saved_count" to savedCount, "goal_achieved" to true)
                )
            }
        }
        
        // Определяем scope: сначала из params (если это не просто 'global' по умолчанию), потом по категории
        val explicitScope = params["scope"] as? String
        val scope = if (explicitScope != null && explicitScope != "global") {
            explicitScope  // LLM явно указала user/ai — уважаем
        } else {
            // LLM не указала scope или сказала 'global' — определяем по категории
            when {
                effectiveCategory.contains("personal", ignoreCase = true) -> "user"
                effectiveCategory.contains("preferences", ignoreCase = true) -> "user"
                effectiveCategory.contains("contacts", ignoreCase = true) -> "user"
                effectiveCategory.contains("ai", ignoreCase = true) -> "ai"
                effectiveCategory.contains("locations", ignoreCase = true) -> "user"
                else -> explicitScope ?: "global"
            }
        }
        
        val scopeForDisplay = getScopeEmoji(scope)
        val saved = memoryRepository.upsertExtractedFact(
            category = effectiveCategory,
            key = key,
            value = value,
            confidence = confidence,
            scope = scope,
            tags = tags,
            extractorVersion = "agent",
            explicitUser = true
        )
        val statusNote = if (saved?.status == PermanentMemory.STATUS_CANDIDATE) {
            " — кандидат, нужно подтверждение"
        } else ""

        return ToolResult.Success(
            output = "$scopeForDisplay Факт сохранён: [$effectiveCategory] $key = $value (${String.format("%.0f", confidence * 100f)}%)$statusNote",
            data = mapOf(
                "category" to effectiveCategory, "key" to key, "value" to value,
                "scope" to scope, "goal_achieved" to true
            )
        )
    }
    
    private fun inferCategory(key: String): String {
        val lower = key.lowercase()
        val personal = listOf(
            "name", "full_name", "birth", "address", "location", "phone",
            "email", "profession", "wife", "husband", "spouse", "mother",
            "father", "son", "daughter", "child", "family", "contact"
        )
        return when {
            lower.startsWith("ai_") || lower in setOf("role", "instructions", "personality", "behavior") ->
                "ai_info"
            personal.any { lower.contains(it) } -> "personal_info"
            else -> "global"
        }
    }

    /**
     * Парсит естественно-языковой текст на отдельные факты через AI.
     */
    private suspend fun parseFactsWithAI(content: String, defaultCategory: String): List<FactCandidate> {
        val ai = aiRepository ?: return emptyList()
        return try {
            val prompt = """
                Extract individual facts from user text.
                Each fact: category, key (snake_case, English), value (in user language).
                
                Categories:
                - personal_info: info about the HUMAN user (name, date, birth place, location)
                - ai_info: info about the AI assistant itself (name, role, personality)
                - preferences: user likes/dislikes (food, hobbies)
                - contacts: phone, email
                - global: projects, skills, context
                
                Analyze the text contextually — if it mentions the AI assistant's own info, use ai_info.
                
                Text: "$content"
                
                Reply strictly with JSON array:
                [{"category":"...", "key":"...", "value":"...", "confidence":0.9, "tags":"personal"}]
                
                Example:
                "My name is John Smith, born January 15 1985 in Chicago, living in New York"
                → [
                  {"category":"personal_info", "key":"name", "value":"John Smith", "confidence":1.0, "tags":"personal,name"},
                  {"category":"personal_info", "key":"birth_date", "value":"1985-01-15", "confidence":0.9, "tags":"personal"},
                  {"category":"personal_info", "key":"birth_place", "value":"Chicago", "confidence":0.9, "tags":"personal"},
                  {"category":"personal_info", "key":"location", "value":"New York", "confidence":0.9, "tags":"personal,location"}
                ]
            """.trimIndent()
            
            val response = ai.sendMessage(
                messages = listOf(Message.createUserMessage("memory_parse", prompt)),
                systemPrompt = "You are a fact extraction system. Reply with JSON only.",
                memoryContext = ""
            )
            val text = response.getOrThrow().text
            val jsonStart = text.indexOf('[')
            val jsonEnd = text.lastIndexOf(']') + 1
            if (jsonStart < 0 || jsonEnd <= jsonStart) return emptyList()
            
            val json = org.json.JSONArray(text.substring(jsonStart, jsonEnd))
            val facts = mutableListOf<FactCandidate>()
            for (i in 0 until json.length()) {
                val obj = json.getJSONObject(i)
                val cat = obj.optString("category", defaultCategory)
                val k = obj.optString("key", "")
                val v = obj.optString("value", "")
                if (k.isNotBlank() && v.isNotBlank()) {
                    val c = obj.optDouble("confidence", 0.8).toFloat()
                    val t = obj.optString("tags", "")
                    val sc = when {
                        cat.contains("personal") || cat.contains("contact") || cat.contains("prefer") -> "user"
                        cat.contains("ai") -> "ai"
                        else -> "global"
                    }
                    facts.add(FactCandidate(cat, k, v, c, sc, t.ifBlank { null }))
                }
            }
            facts
        } catch (e: Exception) {
            println("⚠️ MemoryTool: AI fact parsing failed: ${e.message}")
            emptyList()
        }
    }
    
    private data class FactCandidate(
        val category: String, val key: String, val value: String,
        val confidence: Float?, val scope: String?, val tags: String?
    )
    
    /**
     * Изменяет существующий факт. Ищем по id либо по category+key;
     * значение по умолчанию становится подтверждённым, потому что это
     * явная правка пользователя/агента, а не догадка экстрактора.
     */
    private suspend fun executeUpdateFact(params: Map<String, Any>): ToolResult {
        val id = params["id"]?.toString()?.takeIf { it.isNotBlank() }
        val category = getStringParam(params, "category").lowercase()
        val key = getStringParam(params, "key").lowercase()
        val fact = if (id != null) {
            memoryRepository.getPermanentFact(id)
        } else {
            if (category.isBlank() || key.isBlank()) {
                return ToolResult.Error("Для update_fact нужен id или category+key")
            }
            memoryRepository.findFactForEdit(
                category = category,
                key = key,
                scope = params["scope"]?.toString()?.takeIf { it in Scopes.ALL }
            )
        } ?: return ToolResult.Error("Факт не найден: id=$id category=$category key=$key")

        val newValue = (params["value"] ?: params["new_value"])?.toString()
            ?.trim()?.takeIf { it.isNotBlank() } ?: fact.value
        val newKey = params["new_key"]?.toString()?.trim()?.lowercase()
            ?.takeIf { it.isNotBlank() } ?: fact.key
        val newScope = params["scope"]?.toString()?.takeIf { it in Scopes.ALL } ?: fact.scope
        val newTags = params["tags"]?.toString() ?: fact.tags
        val newConfidence = (params["confidence"] as? Number)?.toFloat() ?: 1.0f
        memoryRepository.updatePermanentFact(
            id = fact.id,
            key = newKey,
            value = newValue,
            confidence = newConfidence,
            scope = newScope,
            tags = newTags,
            status = PermanentMemory.STATUS_CONFIRMED
        )
        return ToolResult.Success(
            output = "✏️ Факт обновлён: [${fact.category}] $newKey = $newValue",
            data = mapOf(
                "id" to fact.id,
                "category" to fact.category,
                "key" to newKey,
                "value" to newValue,
                "scope" to newScope,
                "goal_achieved" to true
            )
        )
    }

    /** Удаляет факт. Approvals выполняет AgentActionPolicy, не сам инструмент. */
    private suspend fun executeDeleteFact(params: Map<String, Any>): ToolResult {
        val id = params["id"]?.toString()?.takeIf { it.isNotBlank() }
        val category = getStringParam(params, "category").lowercase()
        val key = getStringParam(params, "key").lowercase()
        val fact = if (id != null) {
            memoryRepository.getPermanentFact(id)
        } else {
            if (category.isBlank() || key.isBlank()) {
                return ToolResult.Error("Для delete_fact нужен id или category+key")
            }
            memoryRepository.findFactForEdit(
                category = category,
                key = key,
                scope = params["scope"]?.toString()?.takeIf { it in Scopes.ALL }
            )
        } ?: return ToolResult.Error("Факт не найден: id=$id category=$category key=$key")

        memoryRepository.deletePermanentFact(fact.id)
        return ToolResult.Success(
            output = "🗑️ Факт удалён: [${fact.category}] ${fact.key}",
            data = mapOf(
                "id" to fact.id,
                "category" to fact.category,
                "key" to fact.key,
                "goal_achieved" to true
            )
        )
    }

    private suspend fun executeGetFact(params: Map<String, Any>): ToolResult {
        val category = getStringParam(params, "category")
        val key = getStringParam(params, "key")
        
        val fact = memoryRepository.getFactByCategoryAndKey(category, key)
        
        return if (fact != null) {
            ToolResult.Success(
                output = "Найден факт:\nКатегория: ${fact.category}\nКлюч: ${fact.key}\nЗначение: ${fact.value}\nScope: ${fact.scope}\nУверенность: ${fact.confidence}${if (!fact.tags.isNullOrEmpty()) "\nТеги: ${fact.tags}" else ""}",
                data = fact.toMap() + mapOf("goal_achieved" to true)
            )
        } else {
            ToolResult.Success(
                output = "Факт не найден: категория=$category, ключ=$key",
                data = mapOf("found" to false, "category" to category, "key" to key, "goal_achieved" to true)
            )
        }
    }
    
    /** Прозрачность памяти: откуда факт, когда изменён, что было раньше. */
    private suspend fun executeExplainFact(params: Map<String, Any>): ToolResult {
        val fact = resolveFact(params)
            ?: return ToolResult.Error("Факт не найден. Укажите id или category+key.")
        val history = memoryRepository.getFactHistory(fact.category, fact.key, fact.scope)
        val output = buildString {
            appendLine("🧠 ${fact.key} = ${fact.value}")
            appendLine("Категория: ${fact.category} · scope: ${fact.scope}")
            appendLine("Статус: ${memoryStatusLabel(fact.status)} · уверенность: ${fact.confidence}")
            appendLine("Создан: ${memoryDate(fact.createdAt)} · обновлён: ${memoryDate(fact.updatedAt)}")
            if (fact.validUntil != null) {
                appendLine("Действует до: ${memoryDate(fact.validUntil)}")
            }
            if (!fact.sourceChatId.isNullOrBlank()) {
                appendLine("Источник: чат ${fact.sourceChatId}" +
                    fact.sourceMessageId?.takeIf { it.isNotBlank() }?.let { ", сообщение $it" }.orEmpty())
            }
            if (!fact.extractorVersion.isNullOrBlank()) {
                appendLine("Извлечено: ${fact.extractorVersion}")
            }
            if (!fact.supersedesId.isNullOrBlank()) {
                appendLine("Заменяет версию: ${fact.supersedesId}")
            }
            appendLine("Версий в истории: ${history.size}")
        }.trim()
        return ToolResult.Success(
            output = output,
            data = fact.toMap() + mapOf(
                "history_count" to history.size,
                "goal_achieved" to true
            )
        )
    }

    private suspend fun executeHistoryFact(params: Map<String, Any>): ToolResult {
        val category = getStringParam(params, "category")
        val key = getStringParam(params, "key")
        if (category.isBlank() || key.isBlank()) {
            return ToolResult.Error("Для history_fact нужны category и key")
        }
        val scope = getStringParam(params, "scope").takeIf { it != "all" }
        val history = memoryRepository.getFactHistory(category, key, scope)
        if (history.isEmpty()) {
            return ToolResult.Success(
                output = "История факта пуста: $category/$key",
                data = mapOf("count" to 0, "goal_achieved" to true)
            )
        }
        val active = history.filter {
            it.status == PermanentMemory.STATUS_CONFIRMED ||
                it.status == PermanentMemory.STATUS_CANDIDATE
        }.map { it.id }.toSet()
        val output = buildString {
            appendLine("🕘 История $category/$key — ${history.size} версий:")
            history.forEach { fact ->
                appendLine(
                    "• [${if (fact.id in active) "АКТИВНА" else memoryStatusLabel(fact.status)}] " +
                        "${memoryDate(fact.createdAt)} · ${fact.value.take(300)}"
                )
                appendLine(
                    "  id=${fact.id} · ${fact.scope} · уверенность ${fact.confidence}" +
                        fact.sourceChatId?.takeIf { it.isNotBlank() }?.let { " · чат $it" }.orEmpty()
                )
            }
            append("Восстановить версию: restore_fact id=<id>")
        }.trim()
        return ToolResult.Success(
            output = output,
            data = mapOf(
                "count" to history.size,
                "versions" to history.map { it.toMap() },
                "goal_achieved" to true
            )
        )
    }

    private suspend fun executeRestoreFact(params: Map<String, Any>): ToolResult {
        val id = getStringParam(params, "id")
        if (id.isBlank()) return ToolResult.Error("Для restore_fact нужен id версии")
        val restored = memoryRepository.restoreFactVersion(id)
            ?: return ToolResult.Error("Версия факта не найдена: $id")
        return ToolResult.Success(
            output = "↩️ Восстановлена версия ${restored.id}: " +
                "${restored.key} = ${restored.value}\n" +
                "Другие активные версии этого ключа помечены как superseded.",
            data = restored.toMap() + mapOf("goal_achieved" to true)
        )
    }

    private suspend fun resolveFact(params: Map<String, Any>): PermanentMemory? {
        val id = getStringParam(params, "id")
        if (id.isNotBlank()) {
            return memoryRepository.getPermanentFact(id)
        }
        val category = getStringParam(params, "category")
        val key = getStringParam(params, "key")
        if (category.isBlank() || key.isBlank()) return null
        val scope = getStringParam(params, "scope").takeIf { it != "all" }
        return memoryRepository.findFactForEdit(category, key, scope)
            ?: memoryRepository.getFactHistory(category, key, scope).firstOrNull()
    }

    private fun memoryStatusLabel(status: String): String = when (status) {
        PermanentMemory.STATUS_CONFIRMED -> "подтверждён"
        PermanentMemory.STATUS_CANDIDATE -> "кандидат"
        PermanentMemory.STATUS_REJECTED -> "отклонён"
        PermanentMemory.STATUS_SUPERSEDED -> "заменён"
        PermanentMemory.STATUS_EXPIRED -> "истёк"
        else -> status
    }

    private fun memoryDate(timestamp: Long?): String =
        timestamp?.takeIf { it > 0 }?.let {
            SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(it))
        } ?: "неизвестно"

    private suspend fun executeSearchDaily(params: Map<String, Any>): ToolResult {
        val query = getStringParam(params, "query")
        val limit = params["limit"] as? Int ?: 10
        
        val entries = memoryRepository.searchDailyEntries(query, limit)
        
        return if (entries.isNotEmpty()) {
            val output = StringBuilder()
            output.append("Найдено дневных записей: ${entries.size}\n\n")
            
            entries.forEach { entry ->
                output.append("📅 ${entry.date}:\n")
                val preview = if (entry.content.length > 200) entry.content.take(200) + "..." else entry.content
                output.append("$preview\n")
                if (!entry.tags.isNullOrEmpty()) {
                    output.append("Теги: ${entry.tags}\n")
                }
                output.append("---\n")
            }
            
            ToolResult.Success(
                output = output.toString(),
                data = mapOf(
                    "query" to query,
                    "total_entries" to entries.size,
                    "entries" to entries.map { it.toMap() },
                    "goal_achieved" to true
                )
            )
        } else {
            ToolResult.Success(
                output = "По запросу \"$query\" дневных записей не найдено",
                data = mapOf("query" to query, "total_entries" to 0, "goal_achieved" to true)
            )
        }
    }
    
    private suspend fun executeSummarizePeriod(params: Map<String, Any>): ToolResult {
        val startDate = params["start_date"] as? String
        val endDate = params["end_date"] as? String
        val entries = memoryRepository.getRecentDailyMemory(1000)
            .filter { entry ->
                (startDate.isNullOrBlank() || entry.date >= startDate) &&
                    (endDate.isNullOrBlank() || entry.date <= endDate)
            }
            .sortedBy { it.date }
        if (entries.isEmpty()) {
            return ToolResult.Success(
                output = "За период ${startDate ?: "начало"} — ${endDate ?: "сейчас"} дневных записей нет.",
                data = mapOf(
                    "start_date" to (startDate ?: ""),
                    "end_date" to (endDate ?: ""),
                    "total_entries" to 0,
                    "goal_achieved" to true
                )
            )
        }
        val output = buildString {
            appendLine("📊 Сводка дневной памяти за период ${entries.first().date} — ${entries.last().date}")
            appendLine("Записей: ${entries.size}")
            appendLine()
            entries.forEach { entry ->
                appendLine("📅 ${entry.date}:")
                appendLine(entry.content.take(300))
                if (entry.content.length > 300) appendLine("…")
                if (!entry.tags.isNullOrBlank()) appendLine("Теги: ${entry.tags}")
                appendLine("---")
            }
        }
        return ToolResult.Success(
            output = output.trimEnd(),
            data = mapOf(
                "start_date" to (startDate ?: ""),
                "end_date" to (endDate ?: ""),
                "total_entries" to entries.size,
                "entries" to entries.map { it.toMap() },
                "goal_achieved" to true
            )
        )
    }
    
    private fun getScopeEmoji(scope: String): String {
        return when (scope) {
            "user" -> "👤"
            "ai" -> "🤖"
            "global" -> "🌍"
            else -> "❓"
        }
    }
}

// Расширение для преобразования PermanentMemory в Map
private fun PermanentMemory.toMap(): Map<String, Any> {
    return mapOf<String, Any>(
        "id" to id,
        "category" to category,
        "key" to key,
        "value" to value,
        "confidence" to confidence,
        "scope" to scope,
        "tags" to (tags ?: ""),
        "created_at" to createdAt
    )
}

// Расширение для преобразования DailyMemory в Map
private fun com.pai.android.data.model.DailyMemory.toMap(): Map<String, Any> {
    return mapOf(
        "id" to id,
        "date" to date,
        "content" to content,
        "tags" to tags,
        "created_at" to createdAt
    )
}