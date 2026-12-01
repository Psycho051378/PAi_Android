package com.pai.android.data.graph

import com.pai.android.data.model.GraphEntity
import java.util.Locale

/**
 * Контролируемый словарь связей. Новые термины родства добавляются сюда
 * как тип связи, а не как отдельный key/value факт.
 */
object MemoryRelationTypes {
    const val SPOUSE = "spouse"
    const val PARTNER = "partner"
    const val MOTHER = "mother"
    const val FATHER = "father"
    const val PARENT = "parent"
    const val SON = "son"
    const val DAUGHTER = "daughter"
    const val CHILD = "child"
    const val STEPCHILD = "stepchild"
    const val STEPMOTHER = "stepmother"
    const val STEPFATHER = "stepfather"
    const val BROTHER = "brother"
    const val SISTER = "sister"
    const val SIBLING = "sibling"
    const val GRANDMOTHER = "grandmother"
    const val GRANDFATHER = "grandfather"
    const val GRANDCHILD = "grandchild"
    const val MOTHER_IN_LAW = "mother_in_law"
    const val FATHER_IN_LAW = "father_in_law"
    const val SON_IN_LAW = "son_in_law"
    const val DAUGHTER_IN_LAW = "daughter_in_law"
    const val FRIEND = "friend"
    const val COLLEAGUE = "colleague"
    const val PET = "pet"
    const val OTHER = "other"

    val ALL = setOf(
        SPOUSE, PARTNER, MOTHER, FATHER, PARENT, SON, DAUGHTER, CHILD,
        STEPCHILD, STEPMOTHER, STEPFATHER, BROTHER, SISTER, SIBLING,
        GRANDMOTHER, GRANDFATHER, GRANDCHILD, MOTHER_IN_LAW, FATHER_IN_LAW,
        SON_IN_LAW, DAUGHTER_IN_LAW, FRIEND, COLLEAGUE, PET, OTHER
    )

    fun normalize(raw: String): String {
        val value = raw.trim().lowercase(Locale.ROOT)
            .replace('-', '_')
            .replace(' ', '_')
            .replace("ё", "е")
        return when (value) {
            "wife", "husband", "spouse", "супруг", "супруга", "жена", "муж" -> SPOUSE
            "partner", "партнер", "партнерша" -> PARTNER
            "mom", "mum", "mother", "мама", "мать" -> MOTHER
            "dad", "father", "папа", "отец" -> FATHER
            "parent", "родитель" -> PARENT
            "son", "сын" -> SON
            "daughter", "дочь" -> DAUGHTER
            "child", "ребенок", "ребёнок" -> CHILD
            "stepchild", "step_child", "stepdaughter", "stepson",
            "step_daughter", "step_son", "падчерица", "пасынок" -> STEPCHILD
            "stepmother", "step_mother", "мачеха" -> STEPMOTHER
            "stepfather", "step_father", "отчим" -> STEPFATHER
            "brother", "брат" -> BROTHER
            "sister", "сестра" -> SISTER
            "sibling", "брат_или_сестра" -> SIBLING
            "grandmother", "grandma", "бабушка" -> GRANDMOTHER
            "grandfather", "grandpa", "дедушка" -> GRANDFATHER
            "grandchild", "внук", "внучка" -> GRANDCHILD
            "motherinlaw", "mother_in_law", "теща", "свекровь" -> MOTHER_IN_LAW
            "fatherinlaw", "father_in_law", "тесть", "свекор", "свёкор" -> FATHER_IN_LAW
            "soninlaw", "son_in_law", "зять" -> SON_IN_LAW
            "daughterinlaw", "daughter_in_law", "невестка", "сноха" -> DAUGHTER_IN_LAW
            "friend", "друг", "подруга" -> FRIEND
            "colleague", "коллега", "сослуживец" -> COLLEAGUE
            "pet", "dog", "cat", "собака", "кот", "кошка", "питомец" -> PET
            else -> value
        }
    }

    /** Типы, по которым можно пройти ребро в обратную сторону. */
    fun inverseTypes(type: String): List<String> = when (type) {
        SPOUSE -> listOf(SPOUSE)
        PARTNER -> listOf(PARTNER)
        MOTHER, FATHER, PARENT -> listOf(CHILD, SON, DAUGHTER)
        SON, DAUGHTER, CHILD -> listOf(PARENT, MOTHER, FATHER)
        BROTHER, SISTER -> listOf(SIBLING)
        SIBLING -> listOf(BROTHER, SISTER)
        GRANDMOTHER, GRANDFATHER -> listOf(GRANDCHILD)
        GRANDCHILD -> listOf(GRANDMOTHER, GRANDFATHER)
        FRIEND, COLLEAGUE, PET -> listOf(type)
        else -> emptyList()
    }

    fun label(type: String): String = when (type) {
        SPOUSE -> "супруг(а)"
        PARTNER -> "партнёр"
        MOTHER -> "мать"
        FATHER -> "отец"
        PARENT -> "родитель"
        SON -> "сын"
        DAUGHTER -> "дочь"
        CHILD -> "ребёнок"
        STEPCHILD -> "падчерица/пасынок"
        STEPMOTHER -> "мачеха"
        STEPFATHER -> "отчим"
        BROTHER -> "брат"
        SISTER -> "сестра"
        SIBLING -> "брат/сестра"
        GRANDMOTHER -> "бабушка"
        GRANDFATHER -> "дедушка"
        GRANDCHILD -> "внук/внучка"
        MOTHER_IN_LAW -> "свекровь/тёща"
        FATHER_IN_LAW -> "свёкор/тесть"
        SON_IN_LAW -> "зять"
        DAUGHTER_IN_LAW -> "невестка"
        FRIEND -> "друг"
        COLLEAGUE -> "коллега"
        PET -> "питомец"
        else -> type
    }
}

object MemoryAttributeKeys {
    const val NAME = "name"
    const val ADDRESS = "address"
    const val LOCATION = "location"
    const val PHONE = "phone"
    const val EMAIL = "email"
    const val BIRTH_DATE = "birth_date"
    const val AGE = "age"
    const val PROFESSION = "profession"
    const val OTHER = "other"

    val ALL = setOf(NAME, ADDRESS, LOCATION, PHONE, EMAIL, BIRTH_DATE, AGE, PROFESSION, OTHER)

    fun normalize(raw: String): String {
        val value = raw.trim().lowercase(Locale.ROOT)
            .replace('-', '_')
            .replace(' ', '_')
            .replace("ё", "е")
        return when (value) {
            "name", "имя", "full_name", "first_name", "фио" -> NAME
            "address", "адрес", "location", "город", "city", "место_жительства" -> ADDRESS
            "phone", "телефон", "mobile", "номер_телефона" -> PHONE
            "email", "почта", "mail", "e_mail" -> EMAIL
            "birth_date", "birthday", "birth", "др", "дата_рождения",
            "родился", "родилась" -> BIRTH_DATE
            "age", "возраст", "сколько_лет" -> AGE
            "profession", "работа", "work", "job", "профессия" -> PROFESSION
            else -> value
        }
    }

    fun label(key: String): String = when (key) {
        NAME -> "имя"
        ADDRESS -> "адрес"
        LOCATION -> "местоположение"
        PHONE -> "телефон"
        EMAIL -> "почта"
        BIRTH_DATE -> "дата рождения"
        AGE -> "возраст"
        PROFESSION -> "работа"
        else -> key
    }
}

/**
 * Разбор плоского ключа в сущность + атрибут. Нужен для обратной
 * совместимости с уже сохранёнными `wife_name`, `wife_address` и т.п.
 */
data class FlatFactGraphHint(
    val relationType: String?,
    val attributeKey: String,
    val aliases: List<String>,
    val placeholderName: String?,
    val gender: String?,
    val selfAttribute: Boolean = false
)

object FlatFactGraphMapper {

    private data class Prefix(
        val prefix: String,
        val relationType: String?,
        val aliases: List<String>,
        val placeholderName: String?,
        val gender: String? = null,
        val selfAttribute: Boolean = false
    )

    private val prefixes = listOf(
        Prefix("mother_in_law", MemoryRelationTypes.MOTHER_IN_LAW,
            listOf("свекровь", "тёща", "мать жены", "мать мужа", "mother_in_law"), "Свекровь", GraphEntity.GENDER_FEMALE),
        Prefix("father_in_law", MemoryRelationTypes.FATHER_IN_LAW,
            listOf("свёкор", "тесть", "отец жены", "отец мужа", "father_in_law"), "Свёкор", GraphEntity.GENDER_MALE),
        Prefix("son_in_law", MemoryRelationTypes.SON_IN_LAW,
            listOf("зять", "муж дочери", "son_in_law"), "Зять", GraphEntity.GENDER_MALE),
        Prefix("daughter_in_law", MemoryRelationTypes.DAUGHTER_IN_LAW,
            listOf("невестка", "жена сына", "daughter_in_law"), "Невестка", GraphEntity.GENDER_FEMALE),
        Prefix("stepdaughter", MemoryRelationTypes.STEPCHILD,
            listOf("падчерица", "stepdaughter"), "Падчерица", GraphEntity.GENDER_FEMALE),
        Prefix("stepson", MemoryRelationTypes.STEPCHILD,
            listOf("пасынок", "stepson"), "Пасынок", GraphEntity.GENDER_MALE),
        Prefix("stepmother", MemoryRelationTypes.STEPMOTHER,
            listOf("мачеха", "stepmother"), "Мачеха", GraphEntity.GENDER_FEMALE),
        Prefix("stepfather", MemoryRelationTypes.STEPFATHER,
            listOf("отчим", "stepfather"), "Отчим", GraphEntity.GENDER_MALE),
        Prefix("wife", MemoryRelationTypes.SPOUSE,
            listOf("жена", "супруга", "wife"), "Жена", GraphEntity.GENDER_FEMALE),
        Prefix("husband", MemoryRelationTypes.SPOUSE,
            listOf("муж", "супруг", "husband"), "Муж", GraphEntity.GENDER_MALE),
        Prefix("spouse", MemoryRelationTypes.SPOUSE,
            listOf("супруг", "супруга", "spouse"), "Супруг(а)"),
        Prefix("partner", MemoryRelationTypes.PARTNER,
            listOf("партнёр", "partner"), "Партнёр"),
        Prefix("mother", MemoryRelationTypes.MOTHER,
            listOf("мама", "мать", "mother"), "Мама", GraphEntity.GENDER_FEMALE),
        Prefix("father", MemoryRelationTypes.FATHER,
            listOf("папа", "отец", "father"), "Папа", GraphEntity.GENDER_MALE),
        Prefix("daughter", MemoryRelationTypes.DAUGHTER,
            listOf("дочь", "daughter"), "Дочь", GraphEntity.GENDER_FEMALE),
        Prefix("son", MemoryRelationTypes.SON,
            listOf("сын", "son"), "Сын", GraphEntity.GENDER_MALE),
        Prefix("child", MemoryRelationTypes.CHILD,
            listOf("ребёнок", "ребенок", "child"), "Ребёнок"),
        Prefix("brother", MemoryRelationTypes.BROTHER,
            listOf("брат", "brother"), "Брат", GraphEntity.GENDER_MALE),
        Prefix("sister", MemoryRelationTypes.SISTER,
            listOf("сестра", "sister"), "Сестра", GraphEntity.GENDER_FEMALE),
        Prefix("grandmother", MemoryRelationTypes.GRANDMOTHER,
            listOf("бабушка", "grandmother"), "Бабушка", GraphEntity.GENDER_FEMALE),
        Prefix("grandfather", MemoryRelationTypes.GRANDFATHER,
            listOf("дедушка", "grandfather"), "Дедушка", GraphEntity.GENDER_MALE),
        Prefix("grandchild", MemoryRelationTypes.GRANDCHILD,
            listOf("внук", "внучка", "grandchild"), "Внук/внучка"),
        Prefix("pet", MemoryRelationTypes.PET,
            listOf("питомец", "pet"), "Питомец"),
        Prefix("dog", MemoryRelationTypes.PET,
            listOf("собака", "dog"), "Собака"),
        Prefix("cat", MemoryRelationTypes.PET,
            listOf("кот", "кошка", "cat"), "Кот"),
        Prefix("friend", MemoryRelationTypes.FRIEND,
            listOf("друг", "подруга", "friend"), "Друг"),
        Prefix("boss", MemoryRelationTypes.COLLEAGUE,
            listOf("начальник", "boss"), "Начальник"),
        Prefix("colleague", MemoryRelationTypes.COLLEAGUE,
            listOf("коллега", "colleague"), "Коллега"),
        Prefix("user", null, emptyList(), null, selfAttribute = true),
        Prefix("my", null, emptyList(), null, selfAttribute = true),
        Prefix("self", null, emptyList(), null, selfAttribute = true)
    ).sortedByDescending { it.prefix.length }

    private val selfKeys = setOf(
        "name", "full_name", "birth_date", "birthday", "location",
        "address", "phone", "email", "profession"
    )

    fun parse(key: String, scope: String = "user"): FlatFactGraphHint? {
        val normalized = key.trim()
            .replace(Regex("([a-zа-я0-9])([A-ZА-Я])"), "$1_$2")
            .lowercase(Locale.ROOT)
            .replace('-', '_')
            .replace(' ', '_')
            .replace("ё", "е")
        if (normalized.isBlank()) return null

        for (prefix in prefixes) {
            if (normalized == prefix.prefix || normalized.startsWith(prefix.prefix + "_")) {
                val rest = normalized.removePrefix(prefix.prefix).trim('_')
                val attribute = if (rest.isBlank()) MemoryAttributeKeys.NAME
                else MemoryAttributeKeys.normalize(rest)
                return FlatFactGraphHint(
                    relationType = prefix.relationType,
                    attributeKey = attribute,
                    aliases = prefix.aliases,
                    placeholderName = prefix.placeholderName,
                    gender = prefix.gender,
                    selfAttribute = prefix.selfAttribute
                )
            }
        }

        if (scope == "user" && normalized in selfKeys) {
            return FlatFactGraphHint(
                relationType = null,
                attributeKey = MemoryAttributeKeys.normalize(normalized),
                aliases = emptyList(),
                placeholderName = null,
                gender = null,
                selfAttribute = true
            )
        }
        return null
    }
}
