package com.pai.android.agent.rag

/**
 * Режет текст на перекрывающиеся фрагменты для локального поиска.
 *
 * Сначала пробуем абзацы и предложения, чтобы не разрывать мысль; слишком
 * длинное предложение режем по словам. Перекрытие сохраняет контекст на
 * стыке фрагментов.
 */
object RagChunker {

    const val DEFAULT_MAX_CHARS = 1200
    const val DEFAULT_OVERLAP_CHARS = 180

    fun chunk(
        text: String,
        maxChars: Int = DEFAULT_MAX_CHARS,
        overlapChars: Int = DEFAULT_OVERLAP_CHARS
    ): List<String> {
        val clean = text.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (clean.isBlank()) return emptyList()

        val limit = maxChars.coerceAtLeast(200)
        val overlap = overlapChars.coerceIn(0, limit / 2)
        val units = splitUnits(clean, limit)
        if (units.isEmpty()) return emptyList()

        val result = mutableListOf<String>()
        var current = StringBuilder()
        for (unit in units) {
            if (current.isNotEmpty() && current.length + 1 + unit.length > limit) {
                val chunk = current.toString().trim()
                if (chunk.isNotBlank()) result.add(chunk)
                // Оставляем только тот хвост, который помещается вместе
                // со следующим юнитом, иначе фрагмент превысит лимит.
                val available = (limit - unit.length - 1).coerceAtLeast(0)
                val keep = minOf(overlap, available)
                current = StringBuilder(
                    if (keep > 0 && chunk.length > keep) tailOf(chunk, keep) else ""
                )
            }
            if (current.isNotEmpty()) current.append('\n')
            current.append(unit)
        }
        val last = current.toString().trim()
        if (last.isNotBlank()) result.add(last)
        return result
    }

    private fun splitUnits(text: String, limit: Int): List<String> {
        val units = mutableListOf<String>()
        text.split(Regex("\\n\\s*\\n"))
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .forEach { paragraph ->
                if (paragraph.length <= limit) {
                    units.add(paragraph)
                } else {
                    paragraph.split(Regex("(?<=[.!?…])\\s+"))
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .forEach { sentence ->
                            if (sentence.length <= limit) {
                                units.add(sentence)
                            } else {
                                units.addAll(splitLong(sentence, limit))
                            }
                        }
                }
            }
        return units
    }

    private fun splitLong(text: String, limit: Int): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        text.split(Regex("\\s+")).forEach { word ->
            if (word.length > limit) {
                if (current.isNotEmpty()) {
                    parts.add(current.toString())
                    current.clear()
                }
                var start = 0
                while (start < word.length) {
                    val end = (start + limit).coerceAtMost(word.length)
                    parts.add(word.substring(start, end))
                    start = end
                }
                return@forEach
            }
            if (current.isNotEmpty() && current.length + 1 + word.length > limit) {
                parts.add(current.toString())
                current.clear()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(word)
        }
        if (current.isNotEmpty()) parts.add(current.toString())
        return parts
    }

    private fun tailOf(text: String, size: Int): String {
        val start = (text.length - size).coerceAtLeast(0)
        val tail = text.substring(start)
        val firstSpace = tail.indexOfFirst { it.isWhitespace() }
        return if (firstSpace in 0 until tail.lastIndex) {
            tail.substring(firstSpace + 1).trim()
        } else {
            tail.trim()
        }
    }
}
