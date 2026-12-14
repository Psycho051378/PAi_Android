package com.pai.android.agent.mcp

import android.content.Context
import android.net.Uri
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * OAuth 2.1 Authorization Code + PKCE для MCP.
 *
 * Поддерживает discovery, dynamic client registration, refresh token
 * и хранение всех токенов только в зашифрованном виде.
 */
@Singleton
class McpOAuthManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: McpConfigStore,
    private val discovery: McpOAuthDiscovery
) {
    companion object {
        const val REDIRECT_URI = "pai://mcp-oauth"
        private const val PENDING_PREFS = "mcp_oauth_pending"
        private const val PENDING_KEY = "pending"
        private val JSON = "application/json".toMediaType()
        private val HTTP by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .callTimeout(40, TimeUnit.SECONDS)
                .build()
        }
    }

    private data class PendingSnapshot(val pending: OAuthPending? = null)

    private val pendingPrefs =
        context.getSharedPreferences(PENDING_PREFS, Context.MODE_PRIVATE)
    private val gson = Gson()
    private val _events = MutableStateFlow<OAuthResult?>(null)
    val events: StateFlow<OAuthResult?> = _events.asStateFlow()

    suspend fun begin(serverId: String): OAuthStart = withContext(Dispatchers.IO) {
        val config = store.server(serverId)
            ?: throw McpOAuthException("MCP-сервер не найден")
        val discovered = discovery.discover(config.url)
        val resourceScopes = discovered.protectedResource.scopesSupported
        val defaultScopes = if (resourceScopes.any { it == "read-mcp" }) {
            resourceScopes.filter { it == "openid" || it == "profile" || it == "read-mcp" }
                .joinToString(" ")
        } else {
            resourceScopes.joinToString(" ")
        }
        val scopes = config.oauthScopes.ifBlank { defaultScopes }
            .ifBlank { discovered.metadata.scopesSupported.joinToString(" ") }
        var clientId = config.oauthClientId
        var clientSecret = store.oauthClientSecret(config)
        if (clientId.isBlank()) {
            val registered = registerClient(
                metadata = discovered.metadata,
                scopes = scopes
            )
            clientId = registered.first
            clientSecret = registered.second
        }
        store.saveOAuthClient(
            serverId = serverId,
            clientId = clientId,
            clientSecret = clientSecret,
            issuer = discovered.metadata.issuer,
            authorizationEndpoint = discovered.metadata.authorizationEndpoint,
            tokenEndpoint = discovered.metadata.tokenEndpoint,
            registrationEndpoint = discovered.metadata.registrationEndpoint,
            resource = discovered.protectedResource.resource,
            scopes = scopes
        )

        val verifier = McpOAuthPkce.verifier()
        val state = McpOAuthPkce.state()
        val pending = OAuthPending(
            serverId = serverId,
            state = state,
            verifier = verifier,
            redirectUri = REDIRECT_URI,
            tokenEndpoint = discovered.metadata.tokenEndpoint,
            clientId = clientId,
            scope = scopes,
            resource = discovered.protectedResource.resource
        )
        savePending(pending)

        val url = Uri.parse(discovered.metadata.authorizationEndpoint)
            .buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("code_challenge", McpOAuthPkce.challenge(verifier))
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .apply {
                if (scopes.isNotBlank()) appendQueryParameter("scope", scopes)
                if (pending.resource.isNotBlank()) {
                    appendQueryParameter("resource", pending.resource)
                }
            }
            .build()
            .toString()
        OAuthStart(serverId, url, state)
    }

    suspend fun complete(uri: Uri): OAuthResult = withContext(Dispatchers.IO) {
        val pending = loadPending()
            ?: return@withContext fail("", "Нет ожидающего OAuth-подключения")
        val state = uri.getQueryParameter("state").orEmpty()
        if (state != pending.state) {
            clearPending()
            return@withContext fail(pending.serverId, "OAuth state не совпадает")
        }
        val error = uri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            clearPending()
            return@withContext fail(
                pending.serverId,
                error + ": " + uri.getQueryParameter("error_description").orEmpty()
            )
        }
        val code = uri.getQueryParameter("code")
        if (code.isNullOrBlank()) {
            clearPending()
            return@withContext fail(pending.serverId, "OAuth не вернул authorization code")
        }
        try {
            val config = store.server(pending.serverId)
                ?: throw McpOAuthException("MCP-сервер не найден")
            val tokens = exchangeCode(pending, code, config)
            store.saveOAuthTokens(pending.serverId, tokens)
            clearPending()
            val result = OAuthResult(pending.serverId, true)
            _events.value = result
            result
        } catch (e: Exception) {
            clearPending()
            fail(pending.serverId, e.message ?: "OAuth ошибка")
        }
    }

    /**
     * Возвращает действующий access token, обновляя его при необходимости.
     */
    suspend fun accessToken(config: McpServerConfig): String = withContext(Dispatchers.IO) {
        if (!config.oauthEnabled) return@withContext ""
        val access = store.oauthAccessToken(config)
        val now = System.currentTimeMillis()
        if (access.isNotBlank() &&
            (config.oauthExpiresAt == 0L || config.oauthExpiresAt - now > 60_000L)
        ) {
            return@withContext access
        }
        val refresh = store.oauthRefreshToken(config)
        if (refresh.isNotBlank()) {
            runCatching { refresh(config, refresh) }.getOrNull()?.let { return@withContext it }
        }
        access
    }

    fun clear(serverId: String) {
        store.clearOAuthTokens(serverId)
        clearPending()
    }

    fun consumeEvent() {
        _events.value = null
    }

    private suspend fun refresh(config: McpServerConfig, refreshToken: String): String {
        if (config.oauthTokenEndpoint.isBlank()) {
            throw McpOAuthException("Не известен OAuth token endpoint")
        }
        val builder = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("client_id", config.oauthClientId)
        val secret = store.oauthClientSecret(config)
        if (secret.isNotBlank()) builder.add("client_secret", secret)
        if (config.oauthResource.isNotBlank()) builder.add("resource", config.oauthResource)
        val tokens = requestTokens(config.oauthTokenEndpoint, builder.build(), refreshToken)
        store.saveOAuthTokens(config.id, tokens)
        return tokens.accessToken
    }

    private fun exchangeCode(
        pending: OAuthPending,
        code: String,
        config: McpServerConfig
    ): OAuthTokens {
        val builder = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", pending.redirectUri)
            .add("client_id", pending.clientId)
            .add("code_verifier", pending.verifier)
        val secret = store.oauthClientSecret(config)
        if (secret.isNotBlank()) builder.add("client_secret", secret)
        if (pending.resource.isNotBlank()) builder.add("resource", pending.resource)
        return requestTokens(pending.tokenEndpoint, builder.build(), "")
    }

    private fun requestTokens(
        endpoint: String,
        form: okhttp3.RequestBody,
        oldRefreshToken: String
    ): OAuthTokens {
        val request = Request.Builder()
            .url(endpoint)
            .post(form)
            .header("Accept", "application/json")
            .header("User-Agent", "PAI-Android-MCP-OAuth/0.12.1")
            .build()
        HTTP.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw McpOAuthException(
                    "OAuth token endpoint HTTP ${response.code}: ${text.take(500)}"
                )
            }
            val json = JSONObject(text)
            val access = json.optString("access_token")
            if (access.isBlank()) {
                throw McpOAuthException(
                    "OAuth token endpoint не вернул access_token: ${text.take(300)}"
                )
            }
            val expiresIn = json.optLong("expires_in", 0L)
            return OAuthTokens(
                accessToken = access,
                refreshToken = json.optString("refresh_token").ifBlank { oldRefreshToken },
                tokenType = json.optString("token_type").ifBlank { "Bearer" },
                expiresAt = if (expiresIn > 0) {
                    System.currentTimeMillis() + expiresIn * 1000L
                } else {
                    0L
                },
                scope = json.optString("scope")
            )
        }
    }

    private fun registerClient(
        metadata: OAuthServerMetadata,
        scopes: String
    ): Pair<String, String> {
        if (metadata.registrationEndpoint.isBlank()) {
            throw McpOAuthException(
                "Сервер не поддерживает dynamic client registration; укажите client_id вручную"
            )
        }
        var lastError: Exception? = null
        for (method in listOf("client_secret_post", "none")) {
            try {
                return registerClientWith(metadata, scopes, method)
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: McpOAuthException("Dynamic client registration failed")
    }

    private fun registerClientWith(
        metadata: OAuthServerMetadata,
        scopes: String,
        authMethod: String
    ): Pair<String, String> {
        val payload = JSONObject()
            .put("client_name", "PAI Android")
            .put("redirect_uris", org.json.JSONArray().put(REDIRECT_URI))
            .put("grant_types", org.json.JSONArray().put("authorization_code").put("refresh_token"))
            .put("response_types", org.json.JSONArray().put("code"))
            .put("token_endpoint_auth_method", authMethod)
            .apply { if (scopes.isNotBlank()) put("scope", scopes) }
            .toString()
        val request = Request.Builder()
            .url(metadata.registrationEndpoint)
            .post(payload.toRequestBody(JSON))
            .header("Accept", "application/json")
            .header("User-Agent", "PAI-Android-MCP-OAuth/0.12.1")
            .build()
        HTTP.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw McpOAuthException(
                    "Dynamic client registration HTTP ${response.code}: ${text.take(500)}"
                )
            }
            val json = JSONObject(text)
            val clientId = json.optString("client_id")
            if (clientId.isBlank()) {
                throw McpOAuthException("Dynamic client registration не вернул client_id")
            }
            return clientId to json.optString("client_secret")
        }
    }

    private fun savePending(pending: OAuthPending) {
        pendingPrefs.edit()
            .putString(PENDING_KEY, gson.toJson(PendingSnapshot(pending)))
            .apply()
    }

    private fun loadPending(): OAuthPending? {
        val raw = pendingPrefs.getString(PENDING_KEY, null) ?: return null
        return runCatching {
            gson.fromJson(raw, PendingSnapshot::class.java)?.pending
        }.getOrNull()
    }

    private fun clearPending() {
        pendingPrefs.edit().remove(PENDING_KEY).apply()
    }

    private fun fail(serverId: String, message: String): OAuthResult {
        val result = OAuthResult(serverId, false, message)
        _events.value = result
        if (serverId.isNotBlank()) {
            runCatching { store.markResult(serverId, message) }
        }
        return result
    }
}
