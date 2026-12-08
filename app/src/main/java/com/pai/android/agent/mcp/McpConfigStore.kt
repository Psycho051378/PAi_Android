package com.pai.android.agent.mcp

import android.content.Context
import com.google.gson.Gson
import com.pai.android.agent.skills.home.security.SecretCipher
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Конфигурация MCP-серверов и кеш их инструментов.
 * Все секреты шифруются перед записью в SharedPreferences.
 */
@Singleton
class McpConfigStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cipher: SecretCipher
) {
    companion object {
        private const val PREFS = "mcp_servers"
        private const val KEY_SERVERS = "servers"
        private const val KEY_TOOLS = "tools"
    }

    private data class Snapshot(
        val servers: List<McpServerConfig>? = null,
        val tools: List<McpToolInfo>? = null
    )

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val gson = Gson()
    @Volatile
    private var cache: Snapshot? = null

    @Synchronized
    fun servers(): List<McpServerConfig> = load().servers.orEmpty()

    @Synchronized
    fun server(id: String): McpServerConfig? =
        load().servers.orEmpty().firstOrNull { it.id == id }

    @Synchronized
    fun save(
        name: String,
        url: String,
        authHeader: String,
        authValue: String?,
        enabled: Boolean,
        id: String? = null,
        oauthEnabled: Boolean = false,
        oauthScopes: String? = null
    ): McpServerConfig {
        val cleanName = name.trim().ifBlank { "MCP-сервер" }.take(80)
        val cleanUrl = url.trim().trimEnd('/')
        validateUrl(cleanUrl)
        val existing = id?.let { server(it) }
        val encrypted = when {
            authValue == null -> existing?.authValueEncrypted.orEmpty()
            authValue.isBlank() -> ""
            else -> cipher.encrypt(authValue.trim())
                ?: throw McpConfigException("Не удалось зашифровать токен MCP")
        }
        val now = System.currentTimeMillis()
        val config = McpServerConfig(
            id = existing?.id ?: id ?: java.util.UUID.randomUUID().toString(),
            name = cleanName,
            url = cleanUrl,
            enabled = enabled,
            authHeader = authHeader.trim().ifBlank { "Authorization" }.take(80),
            authValueEncrypted = encrypted,
            oauthEnabled = oauthEnabled,
            oauthClientId = existing?.oauthClientId.orEmpty(),
            oauthClientSecretEncrypted = existing?.oauthClientSecretEncrypted.orEmpty(),
            oauthScopes = oauthScopes?.trim() ?: existing?.oauthScopes.orEmpty(),
            oauthIssuer = existing?.oauthIssuer.orEmpty(),
            oauthAuthorizationEndpoint = existing?.oauthAuthorizationEndpoint.orEmpty(),
            oauthTokenEndpoint = existing?.oauthTokenEndpoint.orEmpty(),
            oauthRegistrationEndpoint = existing?.oauthRegistrationEndpoint.orEmpty(),
            oauthResource = existing?.oauthResource.orEmpty(),
            oauthAccessTokenEncrypted = existing?.oauthAccessTokenEncrypted.orEmpty(),
            oauthRefreshTokenEncrypted = existing?.oauthRefreshTokenEncrypted.orEmpty(),
            oauthExpiresAt = existing?.oauthExpiresAt ?: 0L,
            oauthTokenType = existing?.oauthTokenType ?: "Bearer",
            disabledTools = existing?.disabledTools,
            lastError = if (authValue == null && !oauthEnabled) existing?.lastError else null,
            lastSyncAt = if (authValue == null && !oauthEnabled) existing?.lastSyncAt ?: 0L else 0L,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now
        )
        val servers = load().servers.orEmpty().toMutableList()
        val index = servers.indexOfFirst { it.id == config.id }
        if (index >= 0) servers[index] = config else servers.add(config)
        persist(load().copy(servers = servers))
        return config
    }

    @Synchronized
    fun setEnabled(id: String, enabled: Boolean) {
        val servers = load().servers.orEmpty().map {
            if (it.id == id) it.copy(enabled = enabled, updatedAt = System.currentTimeMillis()) else it
        }
        persist(load().copy(servers = servers))
    }

    @Synchronized
    fun setToolEnabled(serverId: String, remoteName: String, enabled: Boolean) {
        val now = System.currentTimeMillis()
        val servers = load().servers.orEmpty().map { config ->
            if (config.id != serverId) config else {
                val disabled = config.disabledTools.orEmpty().toMutableSet()
                if (enabled) disabled.remove(remoteName) else disabled.add(remoteName)
                config.copy(disabledTools = disabled.toList(), updatedAt = now)
            }
        }
        val tools = load().tools.orEmpty().map { tool ->
            if (tool.serverId == serverId && tool.remoteName == remoteName) {
                tool.copy(disabled = !enabled)
            } else {
                tool
            }
        }
        persist(load().copy(servers = servers, tools = tools))
    }

    @Synchronized
    fun delete(id: String) {
        persist(
            load().copy(
                servers = load().servers.orEmpty().filterNot { it.id == id },
                tools = load().tools.orEmpty().filterNot { it.serverId == id }
            )
        )
    }

    @Synchronized
    fun authValue(config: McpServerConfig): String {
        if (config.authValueEncrypted.isBlank()) return ""
        return cipher.decrypt(config.authValueEncrypted)
    }

    @Synchronized
    fun toolsFor(serverId: String): List<McpToolInfo> =
        load().tools.orEmpty().filter { it.serverId == serverId }

    @Synchronized
    fun allTools(): List<McpToolInfo> = load().tools.orEmpty()

    @Synchronized
    fun replaceTools(serverId: String, tools: List<McpToolInfo>) {
        val kept = load().tools.orEmpty().filterNot { it.serverId == serverId }
        persist(load().copy(tools = kept + tools))
    }

    @Synchronized
    fun markResult(serverId: String, error: String?, at: Long = System.currentTimeMillis()) {
        val servers = load().servers.orEmpty().map {
            if (it.id == serverId) it.copy(lastError = error, lastSyncAt = at) else it
        }
        persist(load().copy(servers = servers))
    }

    @Synchronized
    fun saveOAuthClient(
        serverId: String,
        clientId: String,
        clientSecret: String,
        issuer: String,
        authorizationEndpoint: String,
        tokenEndpoint: String,
        registrationEndpoint: String,
        resource: String,
        scopes: String
    ) {
        val encryptedSecret = if (clientSecret.isBlank()) {
            ""
        } else {
            cipher.encrypt(clientSecret)
                ?: throw McpConfigException("Не удалось зашифровать OAuth client secret")
        }
        val servers = load().servers.orEmpty().map {
            if (it.id == serverId) {
                it.copy(
                    oauthEnabled = true,
                    oauthClientId = clientId,
                    oauthClientSecretEncrypted = encryptedSecret,
                    oauthIssuer = issuer,
                    oauthAuthorizationEndpoint = authorizationEndpoint,
                    oauthTokenEndpoint = tokenEndpoint,
                    oauthRegistrationEndpoint = registrationEndpoint,
                    oauthResource = resource,
                    oauthScopes = scopes,
                    updatedAt = System.currentTimeMillis()
                )
            } else it
        }
        persist(load().copy(servers = servers))
    }

    @Synchronized
    fun saveOAuthTokens(serverId: String, tokens: OAuthTokens) {
        val access = cipher.encrypt(tokens.accessToken)
            ?: throw McpConfigException("Не удалось зашифровать OAuth access token")
        val refresh = if (tokens.refreshToken.isBlank()) {
            ""
        } else {
            cipher.encrypt(tokens.refreshToken)
                ?: throw McpConfigException("Не удалось зашифровать OAuth refresh token")
        }
        val servers = load().servers.orEmpty().map {
            if (it.id == serverId) {
                it.copy(
                    oauthAccessTokenEncrypted = access,
                    oauthRefreshTokenEncrypted = refresh,
                    oauthExpiresAt = tokens.expiresAt,
                    oauthTokenType = tokens.tokenType.ifBlank { "Bearer" },
                    oauthScopes = tokens.scope.ifBlank { it.oauthScopes },
                    lastError = null,
                    updatedAt = System.currentTimeMillis()
                )
            } else it
        }
        persist(load().copy(servers = servers))
    }

    @Synchronized
    fun clearOAuthTokens(serverId: String) {
        val servers = load().servers.orEmpty().map {
            if (it.id == serverId) {
                it.copy(
                    oauthAccessTokenEncrypted = "",
                    oauthRefreshTokenEncrypted = "",
                    oauthExpiresAt = 0L,
                    updatedAt = System.currentTimeMillis()
                )
            } else it
        }
        persist(load().copy(servers = servers))
    }

    @Synchronized
    fun oauthAccessToken(config: McpServerConfig): String =
        cipher.decrypt(config.oauthAccessTokenEncrypted)

    @Synchronized
    fun oauthRefreshToken(config: McpServerConfig): String =
        cipher.decrypt(config.oauthRefreshTokenEncrypted)

    @Synchronized
    fun oauthClientSecret(config: McpServerConfig): String =
        cipher.decrypt(config.oauthClientSecretEncrypted)

    @Synchronized
    fun setOAuthEnabled(serverId: String, enabled: Boolean) {
        val servers = load().servers.orEmpty().map {
            if (it.id == serverId) it.copy(oauthEnabled = enabled) else it
        }
        persist(load().copy(servers = servers))
    }

    private fun validateUrl(url: String) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            throw McpConfigException("URL должен начинаться с https:// или http://")
        }
        if (url.length > 2_000) throw McpConfigException("Слишком длинный URL")
    }

    private fun load(): Snapshot {
        cache?.let { return it }
        val serversRaw = prefs.getString(KEY_SERVERS, null)
        val toolsRaw = prefs.getString(KEY_TOOLS, null)
        val servers = if (serversRaw.isNullOrBlank()) emptyList() else {
            runCatching {
                gson.fromJson(serversRaw, Array<McpServerConfig>::class.java)?.toList()
            }.getOrDefault(emptyList())
        }
        val tools = if (toolsRaw.isNullOrBlank()) emptyList() else {
            runCatching {
                gson.fromJson(toolsRaw, Array<McpToolInfo>::class.java)?.toList()
            }.getOrDefault(emptyList())
        }
        val snapshot = Snapshot(servers, tools)
        cache = snapshot
        return snapshot
    }

    private fun persist(snapshot: Snapshot) {
        cache = snapshot
        prefs.edit()
            .putString(KEY_SERVERS, gson.toJson(snapshot.servers.orEmpty()))
            .putString(KEY_TOOLS, gson.toJson(snapshot.tools.orEmpty()))
            .apply()
    }
}
