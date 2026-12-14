package com.pai.android.agent.permissions

import java.util.UUID

/**
 * Решение по области прав.
 *
 * ALLOW — выполнять без диалога.
 * ASK — спрашивать, даже если глобальный режим разрешает.
 * DENY — не выполнять.
 */
enum class PermissionEffect {
    ALLOW,
    ASK,
    DENY
}

enum class PermissionPreset(val id: String, val title: String) {
    CUSTOM("custom", "Свои правила"),
    SAFE("safe", "Безопасный"),
    BALANCED("balanced", "Сбалансированный"),
    TRUSTED_HOME("trusted_home", "Доверенный дом"),
    DEVELOPER("developer", "Разработчик")
}

/**
 * Одно правило области.
 *
 * pattern — glob по ресурсу: `room:living`, `projects/...`, `mcp_deepwiki_...`.
 * actions пустой = любое действие домена.
 */
data class PermissionRule(
    val id: String = UUID.randomUUID().toString(),
    val domain: String,
    val resourcePattern: String = "*",
    val actions: Set<String> = emptySet(),
    val effect: PermissionEffect = PermissionEffect.ASK,
    val label: String = "",
    val source: String = "user",
    val priority: Int = 0,
    val expiresAt: Long? = null,
    val taskId: String? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun isActive(now: Long = System.currentTimeMillis()): Boolean =
        expiresAt == null || now < expiresAt
}

data class PermissionTarget(
    val domain: String,
    val resource: String,
    val action: String
)

data class PermissionRequest(
    val skill: String,
    val params: Map<String, Any> = emptyMap(),
    val scheduledTaskId: String? = null
)

data class PermissionDecision(
    val effect: PermissionEffect,
    val rule: PermissionRule?,
    val target: PermissionTarget,
    val reason: String
)

/**
 * Готовая область, которую можно предложить в диалоге подтверждения:
 * «Всегда разрешать для гостиной», «Всегда для Projects/», «Всегда для MCP».
 */
data class PermissionSuggestion(
    val domain: String,
    val resourcePattern: String,
    val actions: Set<String>,
    val label: String,
    val defaultExpiryMs: Long? = 30L * 24 * 60 * 60 * 1000,
    val taskId: String? = null
)
