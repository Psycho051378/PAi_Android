package com.pai.android.agent.research

import java.util.Locale

/**
 * Универсальный профиль темы: сущности, синонимы, анти-термины и единицы.
 * Строится из вопроса и подвопросов, без доменных сценариев в коде.
 */
object ResearchTopicProfiler {

    fun heuristic(
        question: String,
        questionTexts: List<String> = emptyList()
    ): ResearchTopicProfile {
        val topic = ResearchPromptCleaner.distill(question)
        val texts = listOf(question) + questionTexts
        val terms = buildList {
            addAll(ResearchPromptCleaner.searchTerms(question))
            questionTexts.forEach { addAll(ResearchPromptCleaner.searchTerms(it)) }
            addAll(acronyms(question))
            questionTexts.forEach { addAll(acronyms(it)) }
        }
            .map { it.lowercase(Locale.getDefault()).trim() }
            .filter { it.length >= 2 }
            .distinct()
        val frequency = terms.associateWith { term ->
            texts.count { it.contains(term, ignoreCase = true) }
        }
        val ordered = terms.sortedWith(
            compareByDescending<String> { frequency[it] ?: 0 }
                .thenByDescending { term -> term.any { it in 'a'..'z' } }
                .thenByDescending { it.length }
        )
        return ResearchTopicProfile(
            topic = topic,
            entities = ordered.take(30)
        )
    }

    fun terms(
        profile: ResearchTopicProfile?,
        fallbackQuestion: String
    ): List<String> {
        if (profile == null) {
            return ResearchPromptCleaner.searchTerms(fallbackQuestion)
        }
        val terms = buildList {
            addAll(profile.entities)
            profile.synonyms.forEach { (key, values) ->
                add(key)
                addAll(values)
            }
        }
            .map { it.lowercase(Locale.getDefault()).trim() }
            .filter { it.length >= 2 }
            .distinct()
        return terms.ifEmpty {
            ResearchPromptCleaner.searchTerms(fallbackQuestion)
        }
    }

    fun matches(
        text: String,
        profile: ResearchTopicProfile?,
        fallbackQuestion: String,
        minHits: Int = 1
    ): Boolean {
        val positives = terms(profile, fallbackQuestion)
        if (positives.isEmpty()) return true
        val negativeHit = profile?.negativeTerms.orEmpty().any { term ->
            term.isNotBlank() && containsTerm(text, term)
        }
        val hits = positives.count { containsTerm(text, it) }
        if (negativeHit && hits == 0) return false
        return hits >= minHits
    }

    /** Совпадение термина с учётом границ для коротких аббревиатур (AI, EV, SK). */
    fun containsTerm(text: String, term: String): Boolean {
        val value = term.trim()
        if (value.isEmpty()) return false
        val lower = text.lowercase(Locale.getDefault())
        val needle = value.lowercase(Locale.getDefault())
        return if (needle.length <= 3 && needle.all(Char::isLetter)) {
            Regex(
                "(?<![\\p{L}\\p{N}])" + Regex.escape(needle) +
                    "(?![\\p{L}\\p{N}])"
            ).containsMatchIn(lower)
        } else {
            lower.contains(needle)
        }
    }

    fun lastTermIndex(text: String, term: String): Int {
        val value = term.trim()
        if (value.isEmpty()) return -1
        val lower = text.lowercase(Locale.getDefault())
        val needle = value.lowercase(Locale.getDefault())
        return if (needle.length <= 3 && needle.all(Char::isLetter)) {
            Regex(
                "(?<![\\p{L}\\p{N}])" + Regex.escape(needle) +
                    "(?![\\p{L}\\p{N}])"
            ).findAll(lower).lastOrNull()?.range?.first ?: -1
        } else {
            lower.lastIndexOf(needle)
        }
    }

    /**
     * Первое вхождение термина как отдельного слова. Для кириллицы
     * допускаем падежное окончание до 2 букв, но не целые суффиксы
     * («контракт» не должен совпадать с «контрактные»).
     */
    fun firstTermIndex(text: String, term: String): Int {
        val value = term.trim()
        if (value.isEmpty()) return -1
        val lower = text.lowercase(Locale.getDefault())
        val needle = value.lowercase(Locale.getDefault())
        val cyrillic = needle.any { it in 'а'..'я' || it == 'ё' }
        val pattern = if (cyrillic) {
            "(?<![\\p{L}\\p{N}])" + Regex.escape(needle) +
                "[а-яё]{0,2}(?![\\p{L}\\p{N}])"
        } else {
            "(?<![\\p{L}\\p{N}])" + Regex.escape(needle) +
                "(?![\\p{L}\\p{N}])"
        }
        return Regex(pattern).find(lower)?.range?.first ?: -1
    }

    /**
     * Заголовок раздела из самого вопроса, без фиксированной таксономии.
     * «Какие факторы спроса определяют цену…» → «Факторы спроса».
     */
    fun headingFromQuestion(question: String, language: String): String {
        var value = question.trim()
            .replace(Regex("\\([^)]*\\)"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        value = value.replace(
            Regex(
                "^(какие|какова|каковы|какой|какая|какое|что|как|насколько|чем|" +
                    "кто|где|когда|почему|зачем|what|how|which|who|why|when|where)\\s+",
                RegexOption.IGNORE_CASE
            ),
            ""
        )
        value = value.substringBefore(':')
            .substringBefore(';')
            .trim()
            .trimEnd('?', '.', '!', ',')
        val stopTail = setOf(
            "и", "а", "но", "или", "для", "на", "в", "по", "с", "со", "из",
            "от", "до", "к", "при", "о", "об", "the", "and", "for", "with",
            "in", "on", "of", "to", "by"
        )
        val cutWords = setOf(
            "нужно", "можно", "следует", "необходимо", "требуется",
            "характеризуют", "характеризует", "соотносятся", "соотносится",
            "определяют", "определяет", "влияют", "влияет", "ожидается",
            "ожидаются", "составляет", "составляют", "достигает", "достигают",
            "растет", "растёт", "растут", "вырос", "выросла", "выросли",
            "снизился", "снизилась", "снизились", "показывает", "показывают",
            "является", "являются", "имеет", "имеют", "происходит",
            "происходят", "зафиксировать", "учесть", "понять", "оценить",
            "сравнить", "выбрать", "наиболее", "обоснованы", "распределены",
            "формируются", "формируется", "существуют", "существует",
            "важны", "важно", "важен", "значимы", "значимо", "складываются",
            "определяются", "зависят", "меняются",
            "should", "must", "need", "can", "could", "would", "is", "are"
        )
        var words = value.split(Regex("\\s+"))
            .filter { it.isNotBlank() }
        val cutIndex = words.indexOfFirst {
            it.lowercase(Locale.getDefault()).trim(',', ':', ';', '—', '-') in cutWords
        }
        if (cutIndex == 0) {
            words = words.drop(1)
        } else if (cutIndex > 1) {
            words = words.take(cutIndex)
        }
        val selected = words.take(12).toMutableList()
        while (selected.isNotEmpty() &&
            selected.last().lowercase(Locale.getDefault())
                .trim(',', ':', ';', '—', '-') in stopTail
        ) {
            selected.removeAt(selected.lastIndex)
        }
        var heading = selected.joinToString(" ")
            .trim()
            .trim(',', ':', ';', '—', '-')
        if (heading.length > 70) {
            heading = heading.take(70).substringBeforeLast(' ').trim()
        }
        if (heading.length < 3) {
            return if (language.lowercase().startsWith("en")) {
                "Additional section"
            } else {
                "Дополнительный раздел"
            }
        }
        return heading.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
        }
    }

    private fun acronyms(raw: String): List<String> =
        Regex("\\b[A-ZА-ЯЁ0-9]{2,8}\\b")
            .findAll(raw)
            .map { it.value.lowercase(Locale.getDefault()) }
            .filter { it.any(Char::isLetter) }
            .toList()
}
