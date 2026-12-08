package com.pai.android.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Решение по опасному шагу агента. Хранится локально и только в обезличенном
 * виде: значения параметров с секретами и содержимым писем не записываются.
 */
enum class AuditDecision {
    /** Политика задачи не требовала подтверждения. */
    AUTO_APPROVED_POLICY,

    /** Сработала глобальная настройка автоподтверждения. */
    AUTO_APPROVED_GLOBAL,

    /** Разрешено явным правилом области прав. */
    AUTO_APPROVED_SCOPE,

    /** Шаг ждёт решения пользователя в фоновом уведомлении. */
    APPROVAL_QUEUED,

    /** Пользователь явно разрешил шаг. */
    USER_APPROVED,

    /** Пользователь отклонил шаг. */
    USER_REJECTED,

    /** Подтверждение не получено за отведённое время. */
    EXPIRED,

    /** Фоновый шаг требовал подтверждения, но показать уведомление было нельзя. */
    BLOCKED
}

@Entity(
    tableName = "action_audit",
    indices = [
        Index(value = ["createdAt"]),
        Index(value = ["taskId"]),
        Index(value = ["decision"])
    ]
)
data class ActionAuditEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val taskId: String,
    val taskName: String = "",
    val stepId: String? = null,
    val stepTitle: String = "",
    val skill: String = "",
    val effect: String = "",
    val risk: String = "",
    val group: String = "",
    val decision: String,
    val reason: String = "",
    val paramsPreview: String = ""
)
