package com.pai.android.agent.rag

import kotlin.math.ln
import java.util.Locale

/** Фрагмент, участвующий в лексическом ранжировании. */
data class RagSearchChunk(
    val chunkId: String,
    val documentId: String,
    val documentTitle: String,
    val sourceKey: String,
    val chunkIndex: Int,
    val text: String,
    val tokens: List<String>
)

data class RagRankedChunk(
    val chunk: RagSearchChunk,
    val score: Double
)

/**
 * BM25 без внешних зависимостей. Достаточно для личного корпуса документов
 * и заметок; индекс хранится локально.
 */
object RagRanker {

    private const val K1 = 1.5
    private const val B = 0.75

    fun rank(
        query: String,
        chunks: List<RagSearchChunk>,
        limit: Int = 5
    ): List<RagRankedChunk> {
        if (chunks.isEmpty()) return emptyList()
        val queryTerms = RagTokenizer.queryTerms(query)
        if (queryTerms.isEmpty()) return emptyList()

        val tokenCounts = chunks.map { chunk ->
            chunk.tokens.groupingBy { it }.eachCount()
        }
        val totalChunks = chunks.size.toDouble()
        val avgLength = chunks.sumOf { it.tokens.size }.toDouble() / totalChunks
        val idfByTerm = queryTerms.associateWith { term ->
            val df = tokenCounts.count { counts ->
                counts.keys.any { token -> RagTokenizer.matches(term, token) }
            }.toDouble()
            ln(1.0 + (totalChunks - df + 0.5) / (df + 0.5))
        }
        val idfSum = idfByTerm.values.sum()
        val normalizedQuery = query.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()

        val ranked = chunks.mapIndexed { index, chunk ->
            val counts = tokenCounts[index]
            val length = chunk.tokens.size.toDouble()
            var score = 0.0
            for (term in queryTerms) {
                var tf = 0
                for ((token, count) in counts) {
                    if (RagTokenizer.matches(term, token)) tf += count
                }
                if (tf == 0) continue
                val idf = idfByTerm[term] ?: 0.0
                val denominator = tf + K1 * (1 - B + B * (length / avgLength.coerceAtLeast(1.0)))
                score += idf * (tf * (K1 + 1) / denominator)
            }
            if (score > 0.0 && normalizedQuery.length >= 3) {
                val text = chunk.text.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
                if (text.contains(normalizedQuery)) score += idfSum * 0.5
            }
            RagRankedChunk(chunk, score)
        }

        return ranked
            .filter { it.score > 0.0 }
            .sortedWith(
                compareByDescending<RagRankedChunk> { it.score }
                    .thenByDescending { it.chunk.chunkIndex }
            )
            .take(limit.coerceAtLeast(1))
    }
}
