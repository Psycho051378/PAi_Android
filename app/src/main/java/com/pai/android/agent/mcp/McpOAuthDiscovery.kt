package com.pai.android.agent.mcp

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class OAuthDiscoveryResult(
    val protectedResource: OAuthProtectedResource,
    val metadata: OAuthServerMetadata
)

/**
 * RFC 9728 + RFC 8414 discovery для MCP.
 *
 * Сначала читает well-known protected-resource metadata. Если сервер её не
 * отдаёт, пробует получить URL из `WWW-Authenticate` ответа 401.
 */
class McpOAuthDiscovery @javax.inject.Inject constructor() {

    companion object {
        private val HTTP by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .callTimeout(30, TimeUnit.SECONDS)
                .build()
        }
        private const val UA = "PAI-Android-MCP-OAuth/0.12.1"
    }

    suspend fun discover(mcpUrl: String): OAuthDiscoveryResult = withContext(Dispatchers.IO) {
        val base = mcpUrl.toHttpUrlOrNull()
            ?: throw McpOAuthException("Некорректный URL MCP")
        val resourceMetadataUrl = findResourceMetadata(base)
            ?: throw McpOAuthException(
                "Сервер не сообщил OAuth metadata. Проверьте, что он поддерживает OAuth 2.1"
            )
        val resource = fetchProtectedResource(resourceMetadataUrl)
        val issuer = resource.authorizationServers.firstOrNull()
            ?: throw McpOAuthException("В OAuth metadata нет authorization_servers")
        val metadata = fetchAuthorizationServer(issuer)
        OAuthDiscoveryResult(resource, metadata)
    }

    private fun findResourceMetadata(base: okhttp3.HttpUrl): String? {
        val candidates = linkedSetOf<String>()
        val origin = base.newBuilder().query(null).fragment(null).build()
        val path = base.pathSegments.filter { it.isNotBlank() }
        val root = origin.newBuilder()
            .encodedPath("/.well-known/oauth-protected-resource")
            .build()
        candidates += root.toString()
        if (path.isNotEmpty()) {
            candidates += root.newBuilder()
                .addPathSegments(path.joinToString("/"))
                .build()
                .toString()
        }

        for (url in candidates) {
            val json = getJson(url) ?: continue
            if (json.has("authorization_servers")) return url
        }

        // Fallback: 401 с WWW-Authenticate: Bearer resource_metadata="..."
        val request = Request.Builder()
            .url(base)
            .header("Accept", "application/json, text/event-stream")
            .header("User-Agent", UA)
            .get()
            .build()
        runCatching {
            HTTP.newCall(request).execute().use { response ->
                val header = response.header("WWW-Authenticate").orEmpty()
                val match = Regex(
                    """resource_metadata\s*=\s*"([^"]+)"""",
                    RegexOption.IGNORE_CASE
                ).find(header)
                return match?.groupValues?.get(1)
            }
        }
        return null
    }

    private fun fetchProtectedResource(url: String): OAuthProtectedResource {
        val json = getJson(url)
            ?: throw McpOAuthException("Не удалось прочитать OAuth resource metadata")
        val resource = json.optString("resource").ifBlank { url }
        val servers = json.optJSONArray("authorization_servers")
        val list = if (servers == null) emptyList() else {
            (0 until servers.length()).mapNotNull {
                servers.optString(it).takeIf(String::isNotBlank)
            }
        }
        val scopes = json.optJSONArray("scopes_supported")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
        }.orEmpty()
        return OAuthProtectedResource(resource, list, scopes)
    }

    private fun fetchAuthorizationServer(issuer: String): OAuthServerMetadata {
        val clean = issuer.trimEnd('/')
        val candidates = listOf(
            "$clean/.well-known/oauth-authorization-server",
            "$clean/.well-known/openid-configuration"
        )
        for (url in candidates) {
            val json = getJson(url) ?: continue
            val authorization = json.optString("authorization_endpoint")
            val token = json.optString("token_endpoint")
            if (authorization.isBlank() || token.isBlank()) continue
            val scopes = json.optJSONArray("scopes_supported")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            }.orEmpty()
            val methods = json.optJSONArray("code_challenge_methods_supported")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            }.orEmpty()
            if (methods.isNotEmpty() && "S256" !in methods) {
                throw McpOAuthException("Authorization server не поддерживает PKCE S256")
            }
            return OAuthServerMetadata(
                issuer = json.optString("issuer").ifBlank { issuer },
                authorizationEndpoint = authorization,
                tokenEndpoint = token,
                registrationEndpoint = json.optString("registration_endpoint"),
                scopesSupported = scopes,
                codeChallengeMethods = methods
            )
        }
        throw McpOAuthException("Не удалось прочитать OAuth authorization server metadata")
    }

    private fun getJson(url: String): JSONObject? {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", UA)
            .get()
            .build()
        return try {
            HTTP.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val text = response.body?.string().orEmpty()
                if (text.isBlank()) null else JSONObject(text)
            }
        } catch (e: IOException) {
            null
        } catch (e: Exception) {
            null
        }
    }
}
