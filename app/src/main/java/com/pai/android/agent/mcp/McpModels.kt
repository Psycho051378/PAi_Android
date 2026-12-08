package com.pai.android.agent.mcp

import java.util.UUID

/**
 * Настройка удалённого MCP-сервера.
 *
 * Токен хранится только в зашифрованном виде ([authValueEncrypted]);
 * расшифровка — через Android Keystore.
 */
data class McpServerConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val url: String = "",
    val enabled: Boolean = true,
    val authHeader: String = "Authorization",
    val authValueEncrypted: String = "",
    /** OAuth 2.1 authorization-code + PKCE for MCP servers. */
    val oauthEnabled: Boolean = false,
    val oauthClientId: String = "",
    val oauthClientSecretEncrypted: String = "",
    val oauthScopes: String = "",
    val oauthIssuer: String = "",
    val oauthAuthorizationEndpoint: String = "",
    val oauthTokenEndpoint: String = "",
    val oauthRegistrationEndpoint: String = "",
    val oauthResource: String = "",
    val oauthAccessTokenEncrypted: String = "",
    val oauthRefreshTokenEncrypted: String = "",
    val oauthExpiresAt: Long = 0L,
    val oauthTokenType: String = "Bearer",
    val disabledTools: List<String>? = null,
    val lastError: String? = null,
    val lastSyncAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val hasAuth: Boolean get() = authValueEncrypted.isNotBlank()
    val hasOAuthSession: Boolean get() =
        oauthAccessTokenEncrypted.isNotBlank() || oauthRefreshTokenEncrypted.isNotBlank()
}

/** Инструмент, обнаруженный на MCP-сервере. */
data class McpToolInfo(
    val serverId: String,
    val serverName: String,
    /** Исходное имя инструмента на сервере. */
    val remoteName: String,
    /** Безопасное имя для ToolRegistry [A-Za-z0-9_-]{1,64}. */
    val name: String,
    val description: String = "",
    val inputSchema: String = """{"type":"object","properties":{}}""",
    /** true — инструмент скрыт от планировщика, но остаётся в кеше. */
    val disabled: Boolean = false,
    val discoveredAt: Long = System.currentTimeMillis()
)

/** Состояние сервера для UI. */
data class McpServerView(
    val config: McpServerConfig,
    val tools: List<McpToolInfo> = emptyList(),
    val busy: Boolean = false
)

class McpConfigException(message: String) : Exception(message)
