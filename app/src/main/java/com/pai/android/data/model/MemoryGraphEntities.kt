package com.pai.android.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * Узел памяти: человек, место, организация, питомец или сам пользователь.
 * Атрибуты и связи хранятся отдельно, поэтому один человек может иметь
 * имя, адрес, телефон и несколько родственных связей.
 */
@Entity(
    tableName = "memory_entities",
    indices = [
        Index(value = ["type"]),
        Index(value = ["normalizedName"]),
        Index(value = ["status"])
    ]
)
data class GraphEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val type: String = TYPE_PERSON,
    val canonicalName: String,
    val normalizedName: String,
    val gender: String? = null,
    val status: String = PermanentMemory.STATUS_CONFIRMED,
    val confidence: Float = 0.8f,
    val sourceChatId: String? = null,
    val sourceMessageId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val TYPE_SELF = "self"
        const val TYPE_PERSON = "person"
        const val TYPE_PLACE = "place"
        const val TYPE_ORGANIZATION = "organization"
        const val TYPE_PET = "pet"
        const val TYPE_OTHER = "other"

        const val GENDER_MALE = "male"
        const val GENDER_FEMALE = "female"

        const val STATUS_MERGED = "merged"

        val TYPES = listOf(TYPE_SELF, TYPE_PERSON, TYPE_PLACE, TYPE_ORGANIZATION, TYPE_PET, TYPE_OTHER)
        val GENDERS = listOf(GENDER_MALE, GENDER_FEMALE)
    }
}

/**
 * Альтернативное имя/термин сущности: «жена», «супруга», «Аня».
 * Нормализованная форма используется для entity resolution.
 */
@Entity(
    tableName = "memory_aliases",
    primaryKeys = ["entityId", "normalizedAlias"],
    indices = [Index(value = ["normalizedAlias"])]
)
data class GraphAlias(
    val entityId: String,
    val alias: String,
    val normalizedAlias: String,
    val language: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Типизированное ребро графа: self --spouse--> wife,
 * wife --mother--> motherInLaw и т.п.
 */
@Entity(
    tableName = "memory_relations",
    indices = [
        Index(value = ["fromEntityId"]),
        Index(value = ["toEntityId"]),
        Index(value = ["relationType"]),
        Index(value = ["status"]),
        Index(value = ["sourceFactId"])
    ]
)
data class GraphRelation(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val fromEntityId: String,
    val relationType: String,
    val toEntityId: String,
    val status: String = PermanentMemory.STATUS_CONFIRMED,
    val confidence: Float = 0.8f,
    val qualifiers: String? = null,
    val sourceFactId: String? = null,
    val sourceChatId: String? = null,
    val sourceMessageId: String? = null,
    val supersedesId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * Атрибут сущности: имя, адрес, телефон, дата рождения.
 * sourceFactId связывает атрибут с плоским фактом для синхронизации статусов.
 */
@Entity(
    tableName = "memory_attributes",
    indices = [
        Index(value = ["entityId"]),
        Index(value = ["key"]),
        Index(value = ["status"]),
        Index(value = ["sourceFactId"])
    ]
)
data class GraphAttribute(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val entityId: String,
    val key: String,
    val value: String,
    val confidence: Float = 0.8f,
    val status: String = PermanentMemory.STATUS_CONFIRMED,
    val sourceFactId: String? = null,
    val sourceChatId: String? = null,
    val sourceMessageId: String? = null,
    val extractorVersion: String? = null,
    val supersedesId: String? = null,
    val validUntil: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

/** Кэш разобранного запроса к графу, чтобы не звать LLM повторно. */
@Entity(tableName = "memory_query_plans")
data class GraphQueryPlanCache(
    @PrimaryKey
    val query: String,
    val planJson: String,
    val confidence: Float,
    val createdAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long = System.currentTimeMillis()
)

/** Разобранный запрос: путь по связям и нужный атрибут. */
data class GraphQueryPlan(
    val paths: List<List<String>>,
    val attribute: String? = null,
    val confidence: Float = 0.8f,
    val source: String = "deterministic"
)
