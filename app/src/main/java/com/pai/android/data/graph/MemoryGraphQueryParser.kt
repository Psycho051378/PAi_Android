package com.pai.android.data.graph

import com.pai.android.data.model.GraphQueryPlan
import java.util.Locale

/**
 * Детерминированный разбор родственных запросов. Не требует AI и
 * используется как первый, бесплатный уровень query planner'а.
 */
object MemoryGraphQueryParser {

    private data class RelationTerm(
        val words: Set<String>,
        val paths: List<List<String>>
    )

    private val terms: List<RelationTerm> = listOf(
        term(MemoryRelationTypes.SPOUSE, listOf("spouse"),
            "жена", "жену", "жены", "жене", "женой", "женою", "жен",
            "муж", "мужа", "мужу", "мужем", "муже",
            "супруг", "супруга", "супругу", "супруги", "супругой",
            "wife", "husband", "spouse"),
        term(MemoryRelationTypes.PARTNER, listOf("partner"),
            "партнер", "партнерша", "partner"),
        term(MemoryRelationTypes.MOTHER, listOf("mother"),
            "мама", "мамы", "маме", "маму", "мамой", "мать", "матери",
            "матерью", "mother", "mom", "mum"),
        term(MemoryRelationTypes.FATHER, listOf("father"),
            "папа", "папы", "папе", "папу", "папой", "отец", "отца",
            "отцу", "отцом", "father", "dad"),
        term(MemoryRelationTypes.SON, listOf("son"),
            "сын", "сына", "сыну", "сыном", "сыне", "son"),
        term(MemoryRelationTypes.DAUGHTER, listOf("daughter"),
            "дочь", "дочери", "дочерью", "дочка", "дочки", "дочке",
            "дочку", "дочкой", "daughter"),
        term(MemoryRelationTypes.CHILD, listOf("child"),
            "ребенок", "ребенка", "ребенку", "ребенком", "дети", "детей",
            "child"),
        term(MemoryRelationTypes.STEPCHILD, listOf("stepchild"),
            "падчерица", "падчерицы", "падчерице", "падчерицу", "падчерицей",
            "пасынок", "пасынка", "пасынку", "пасынком",
            "stepchild", "stepdaughter", "stepson"),
        term(MemoryRelationTypes.STEPMOTHER, listOf("stepmother"),
            "мачеха", "мачехи", "мачехе", "мачеху", "мачехой", "stepmother"),
        term(MemoryRelationTypes.STEPFATHER, listOf("stepfather"),
            "отчим", "отчима", "отчиму", "отчимом", "stepfather"),
        term(MemoryRelationTypes.BROTHER, listOf("brother"),
            "брат", "брата", "брату", "братом", "брате", "братья",
            "братьев", "brother"),
        term(MemoryRelationTypes.SISTER, listOf("sister"),
            "сестра", "сестры", "сестре", "сестру", "сестрой", "sister"),
        term(MemoryRelationTypes.GRANDMOTHER, listOf("grandmother"),
            "бабушка", "бабушки", "бабушке", "бабушку", "бабушкой",
            "grandmother", "grandma"),
        term(MemoryRelationTypes.GRANDFATHER, listOf("grandfather"),
            "дедушка", "дедушки", "дедушке", "дедушку", "дедушкой",
            "grandfather", "grandpa"),
        term(MemoryRelationTypes.GRANDCHILD, listOf("grandchild"),
            "внук", "внука", "внуку", "внуком", "внучка", "внучки",
            "внучке", "внучку", "grandchild"),
        termPaths(
            MemoryRelationTypes.MOTHER_IN_LAW,
            listOf(listOf("mother_in_law"), listOf("spouse", "mother")),
            "свекровь", "свекрови", "свекровью", "теща", "тещи", "теще",
            "тещу", "тещей", "mother_in_law"
        ),
        termPaths(
            MemoryRelationTypes.FATHER_IN_LAW,
            listOf(listOf("father_in_law"), listOf("spouse", "father")),
            "свекор", "свекра", "свекру", "свекром", "тесть", "тестя",
            "тестю", "тестем", "father_in_law"
        ),
        termPaths(
            MemoryRelationTypes.SON_IN_LAW,
            listOf(listOf("son_in_law"), listOf("daughter", "spouse")),
            "зять", "зятя", "зятю", "зятем", "son_in_law"
        ),
        termPaths(
            MemoryRelationTypes.DAUGHTER_IN_LAW,
            listOf(listOf("daughter_in_law"), listOf("son", "spouse")),
            "невестка", "невестки", "невестке", "невестку", "невесткой",
            "сноха", "снохи", "снохе", "сноху", "daughter_in_law"
        ),
        term(MemoryRelationTypes.FRIEND, listOf("friend"),
            "друг", "друга", "другу", "другом", "подруга", "подруги",
            "подруге", "подругу", "friend"),
        term(MemoryRelationTypes.COLLEAGUE, listOf("colleague"),
            "коллега", "коллеги", "коллеге", "коллегу", "коллегой",
            "сослуживец", "начальник", "начальника", "colleague", "boss"),
        term(MemoryRelationTypes.PET, listOf("pet"),
            "собака", "собаки", "собаке", "собаку", "собакой",
            "кот", "кота", "коту", "котом", "кошка", "кошки", "кошке",
            "кошку", "кошкой", "питомец", "питомца", "dog", "cat", "pet")
    )

    private val wordsToTerms: Map<String, RelationTerm> =
        terms.flatMap { term -> term.words.map { it to term } }.toMap()

    private val word = Regex("[\\p{L}\\p{N}_]+")

    fun plan(query: String): GraphQueryPlan? {
        val lower = query.lowercase(Locale.ROOT).replace('ё', 'е')
        val isQuestion = lower.contains("?") ||
            hasAny(lower, "как зовут", "где жив", "где живет", "кто ", "чей ",
                "чья ", "сколько", "какой", "какая", "адрес", "телефон")
        if (!isQuestion) return null
        val matched = word.findAll(lower)
            .mapNotNull { match -> wordsToTerms[match.value]?.let { match.range.first to it } }
            .sortedBy { it.first }
            .map { it.second }
            .distinct()
            .toList()

        val attribute = detectAttribute(lower)
        if (matched.isEmpty()) {
            if (attribute == MemoryAttributeKeys.NAME &&
                Regex("\\b(меня|мне|мое|моё|my)\\b").containsMatchIn(lower)
            ) {
                return GraphQueryPlan(
                    paths = listOf(emptyList()),
                    attribute = attribute,
                    confidence = 0.8f,
                    source = "deterministic-self"
                )
            }
            return null
        }

        if (matched.size > 2) return null

        val paths = if (matched.size == 1) {
            matched.first().paths
        } else {
            // «мама жены» = жена → мама; «жена брата» = брат → жена.
            val first = matched[0]
            val second = matched[1]
            second.paths.flatMap { secondPath ->
                first.paths.map { firstPath -> secondPath + firstPath }
            }.distinct()
        }
        if (paths.isEmpty()) return null
        val withCanonicalAlternatives = (paths + paths.mapNotNull { directAlternative(it) })
            .distinct()
        return GraphQueryPlan(
            paths = withCanonicalAlternatives.take(6),
            attribute = attribute,
            confidence = if (matched.size == 1) 0.9f else 0.85f,
            source = "deterministic"
        )
    }

    /** «мама жены» может храниться и как прямой тип mother_in_law. */
    private fun directAlternative(path: List<String>): List<String>? = when (path) {
        listOf("spouse", "mother") -> listOf("mother_in_law")
        listOf("spouse", "father") -> listOf("father_in_law")
        listOf("daughter", "spouse") -> listOf("son_in_law")
        listOf("son", "spouse") -> listOf("daughter_in_law")
        listOf("spouse", "daughter"), listOf("spouse", "son") -> listOf("stepchild")
        else -> null
    }

    fun isGraphQuestion(query: String): Boolean {
        val lower = query.lowercase(Locale.ROOT).replace('ё', 'е')
        val possessive = hasAny(lower, "моя", "мой", "моего", "моей", "мою", "наш", "наша", "нашего", "нашей")
        val question = lower.contains("?") ||
            hasAny(lower, "кто", "как", "где", "чей", "чья", "сколько", "какой", "какая")
        val identityQuestion = hasAny(
            lower, "как зовут", "где жив", "какой адрес", "какой телефон", "чей", "чья"
        )
        return ((possessive && question) || identityQuestion) && query.length >= 8
    }

    fun detectAttribute(query: String): String? {
        val lower = query.lowercase(Locale.ROOT).replace('ё', 'е')
        return when {
            hasAny(lower, "как зовут", "как его зовут", "как ее зовут", "имя", "name") ->
                MemoryAttributeKeys.NAME
            hasAny(lower, "где жив", "живет", "прожива", "адрес", "address", "location") ->
                MemoryAttributeKeys.ADDRESS
            hasAny(lower, "телефон", "номер", "phone", "mobile") ->
                MemoryAttributeKeys.PHONE
            hasAny(lower, "почта", "почты", "email", "mail", "мейл") ->
                MemoryAttributeKeys.EMAIL
            hasAny(lower, "родил", "день рожд", "birthday", "дата рожд") ->
                MemoryAttributeKeys.BIRTH_DATE
            hasAny(lower, "сколько лет", "возраст", "age") ->
                MemoryAttributeKeys.AGE
            else -> null
        }
    }

    private fun hasAny(text: String, vararg markers: String): Boolean =
        markers.any { text.contains(it) }

    private fun term(type: String, path: List<String>, vararg words: String): RelationTerm =
        RelationTerm(words.toSet(), listOf(path))

    private fun termPaths(type: String, paths: List<List<String>>, vararg words: String): RelationTerm =
        RelationTerm(words.toSet(), paths)
}
