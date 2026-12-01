package com.pai.android.data.model

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Долговечная задача агента. Хранится в Room, чтобы переживать смерть процесса
 * и позволять продолжить выполнение с журнала шагов.
 */
@Entity(
    tableName = "agent_tasks",
    indices = [
        Index(value = ["chatId"]),
        Index(value = ["status"])
    ]
)
data class AgentTaskEntity(
    @PrimaryKey
    val id: String,
    val chatId: String,
    val goal: String,
    val query: String,
    val context: String = "",
    val status: String = "CREATED",
    val planJson: String? = null,
    val answer: String? = null,
    val error: String? = null,
    val idempotencyKey: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * Один шаг задачи. Append-only по смыслу: статус обновляется, но запись не удаляется.
 */
@Entity(
    tableName = "agent_steps",
    foreignKeys = [
        ForeignKey(
            entity = AgentTaskEntity::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["taskId"])]
)
data class AgentStepEntity(
    @PrimaryKey
    val id: String,
    val taskId: String,
    val stepIndex: Int,
    val title: String,
    val skill: String,
    val paramsJson: String,
    val effect: String,
    val risk: String,
    val status: String,
    val attempts: Int = 0,
    val expectation: String = "",
    val verificationJson: String? = null,
    val observation: String? = null,
    val evidenceJson: String? = null,
    val error: String? = null,
    val startedAt: Long? = null,
    val finishedAt: Long? = null
)
