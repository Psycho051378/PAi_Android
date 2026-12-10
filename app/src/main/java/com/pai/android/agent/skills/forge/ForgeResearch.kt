package com.pai.android.agent.skills.forge

import com.pai.android.agent.ToolResult
import com.pai.android.agent.tools.WebFetchTool
import com.pai.android.agent.tools.WebSearchTool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class ForgeResearchResult(
    val summary: String,
    val sources: List<String> = emptyList(),
    val error: String? = null
)

/**
 * Ищет официальный источник данных до генерации кода. Evidence попадает и в
 * генератор, и в ревьюера, чтобы модель не подменяла запрошенный источник
 * другим провайдером или прокси.
 */
interface ForgeResearch {
    suspend fun research(goal: String): ForgeResearchResult
}

class WebForgeResearch @Inject constructor(
    private val webSearchTool: WebSearchTool,
    private val webFetchTool: WebFetchTool
) : ForgeResearch {

    override suspend fun research(goal: String): ForgeResearchResult = withContext(Dispatchers.IO) {
        val queries = listOf(
            "$goal official API documentation data source",
            "$goal official data license subscription API key"
        )
        val outputs = mutableListOf<String>()
        val errors = mutableListOf<String>()
        for (query in queries) {
            when (val result = runCatching {
                webSearchTool.execute(mapOf("query" to query))
            }.getOrElse { ToolResult.Error(it.message ?: "search failed") }) {
                is ToolResult.Success -> if (result.output.isNotBlank()) outputs.add(result.output)
                is ToolResult.Error -> errors.add(result.error)
                is ToolResult.ConfirmationRequired -> errors.add("research requires confirmation")
            }
        }
        val sources = Regex("https?://\\S+")
            .findAll(outputs.joinToString("\n"))
            .map { it.value.trimEnd('.', ',', ')', ']', '"', '\'') }
            .distinct()
            .take(8)
            .toList()
        val goalTokens = goal.lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 }
            .toSet()
        val official = sources.firstOrNull { url ->
            goalTokens.any { token -> url.contains(token, ignoreCase = true) }
        } ?: sources.firstOrNull()
        if (official != null) {
            when (val page = runCatching {
                webFetchTool.execute(mapOf("url" to official))
            }.getOrElse { ToolResult.Error(it.message ?: "fetch failed") }) {
                is ToolResult.Success -> if (page.output.isNotBlank()) {
                    outputs.add("Прочитано с $official:\n" + page.output.take(3_000))
                }
                is ToolResult.Error -> errors.add(page.error)
                is ToolResult.ConfirmationRequired -> errors.add("fetch requires confirmation")
            }
        }
        val summary = buildString {
            appendLine(outputs.joinToString("\n\n").take(6_000))
            if (sources.isNotEmpty()) {
                appendLine()
                appendLine("Sources:")
                sources.forEach { appendLine("- $it") }
            }
            if (outputs.isEmpty() && errors.isNotEmpty()) {
                appendLine("Research failed: ${errors.first().take(300)}")
            }
        }.trim()
        ForgeResearchResult(
            summary = summary,
            sources = sources,
            error = if (outputs.isEmpty()) errors.firstOrNull() else null
        )
    }
}
