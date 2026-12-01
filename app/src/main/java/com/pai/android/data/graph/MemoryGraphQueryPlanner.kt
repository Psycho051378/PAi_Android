package com.pai.android.data.graph

import com.google.gson.Gson
import com.pai.android.data.local.MemoryGraphDao
import com.pai.android.data.model.GraphQueryPlan
import com.pai.android.data.model.GraphQueryPlanCache
import com.pai.android.data.model.Message
import com.pai.android.data.repository.AiRepository
import com.pai.android.data.util.MemoryTokenizer
import org.json.JSONObject
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Превращает вопрос на естественном языке в путь по графу.
 *
 * Сначала работает дешёвый детерминированный словарь родства; если термин
 * неизвестен, подключается LLM и результат кэшируется в Room. Поэтому
 * «свояченица» или новая формулировка не требуют правки кода.
 */
@Singleton
class MemoryGraphQueryPlanner @Inject constructor(
    private val graphDao: MemoryGraphDao,
    private val aiRepository: AiRepository
) {

    private val gson = Gson()
    private val cacheTtlMs = 30L * 24 * 60 * 60 * 1000

    suspend fun plan(query: String): GraphQueryPlan? {
        val text = query.trim()
        if (text.isBlank()) return null

        MemoryGraphQueryParser.plan(text)?.let { return it }

        val cacheKey = MemoryTokenizer.normalizeQuery(text).ifBlank { text.lowercase(Locale.ROOT) }
        graphDao.getQueryPlan(cacheKey)?.let { cached ->
            if (System.currentTimeMillis() - cached.lastUsedAt <= cacheTtlMs) {
                runCatching { gson.fromJson(cached.planJson, GraphQueryPlan::class.java) }
                    .getOrNull()
                    ?.let { plan ->
                        graphDao.touchQueryPlan(cacheKey)
                        return plan.copy(source = "llm-cache")
                    }
            }
        }

        if (!MemoryGraphQueryParser.isGraphQuestion(text)) return null

        val llmPlan = askLlm(text) ?: return null
        graphDao.saveQueryPlan(
            GraphQueryPlanCache(
                query = cacheKey,
                planJson = gson.toJson(llmPlan),
                confidence = llmPlan.confidence
            )
        )
        return llmPlan
    }

    private suspend fun askLlm(query: String): GraphQueryPlan? {
        val prompt = """
            Ты превращаешь вопрос пользователя о семье/контактах в путь по графу памяти.
            Пользователь — это "self". Путь идёт от self наружу по типам связей.
            Разрешённые типы: ${MemoryRelationTypes.ALL.joinToString(", ")}.
            Атрибуты: ${MemoryAttributeKeys.ALL.joinToString(", ")}.

            Примеры:
            "Как зовут жену?" -> {"paths":[["spouse"]],"attribute":"name","confidence":0.95}
            "Где живёт жена?" -> {"paths":[["spouse"]],"attribute":"address","confidence":0.95}
            "Как зовут свекровь?" -> {"paths":[["mother_in_law"],["spouse","mother"]],"attribute":"name","confidence":0.9}
            "Как зовут падчерицу?" -> {"paths":[["stepchild"],["spouse","daughter"]],"attribute":"name","confidence":0.9}
            "Кто моя свояченица?" -> {"paths":[["spouse","sister"]],"attribute":null,"confidence":0.8}

            Верни ТОЛЬКО JSON:
            {"paths":[[...]],"attribute":"name|address|phone|email|birth_date|age|null","confidence":0.0-1.0}

            Вопрос: "$query"
        """.trimIndent()
        return try {
            val result = aiRepository.sendMessage(
                messages = listOf(Message.createUserMessage("memory_graph_plan", prompt)),
                systemPrompt = "Return only valid JSON for a graph query plan.",
                memoryContext = ""
            )
            val text = result.getOrNull()?.text ?: return null
            val json = extractJson(text) ?: return null
            val pathsJson = json.optJSONArray("paths") ?: return null
            val paths = mutableListOf<List<String>>()
            for (i in 0 until pathsJson.length()) {
                val pathJson = pathsJson.optJSONArray(i) ?: continue
                val path = mutableListOf<String>()
                for (j in 0 until pathJson.length()) {
                    val type = MemoryRelationTypes.normalize(pathJson.optString(j))
                    if (type.isNotBlank() && type.length <= 40) path.add(type)
                }
                if (path.size <= 4) paths.add(path)
            }
            if (paths.isEmpty()) return null
            val rawAttribute = json.optString("attribute", "")
            val attribute = if (rawAttribute.isBlank() || rawAttribute == "null") {
                null
            } else {
                MemoryAttributeKeys.normalize(rawAttribute)
            }
            GraphQueryPlan(
                paths = paths.distinct().take(6),
                attribute = attribute,
                confidence = json.optDouble("confidence", 0.75).toFloat().coerceIn(0f, 1f),
                source = "llm"
            )
        } catch (e: Exception) {
            println("⚠️ Memory graph planner error: ${e.message}")
            null
        }
    }

    private fun extractJson(text: String): JSONObject? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(text.substring(start, end + 1)) }.getOrNull()
    }
}
