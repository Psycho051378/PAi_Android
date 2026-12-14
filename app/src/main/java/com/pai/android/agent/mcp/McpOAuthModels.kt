package com.pai.android.agent.mcp

data class OAuthProtectedResource(
    val resource: String,
    val authorizationServers: List<String>,
    val scopesSupported: List<String> = emptyList()
)

data class OAuthServerMetadata(
    val issuer: String,
    val authorizationEndpoint: String,
    val tokenEndpoint: String,
    val registrationEndpoint: String,
    val scopesSupported: List<String>,
    val codeChallengeMethods: List<String>
)

data class OAuthTokens(
    val accessToken: String,
    val refreshToken: String,
    val tokenType: String,
    val expiresAt: Long,
    val scope: String
)

data class OAuthStart(
    val serverId: String,
    val authorizationUrl: String,
    val state: String
)

data class OAuthResult(
    val serverId: String,
    val success: Boolean,
    val error: String? = null
)

data class OAuthPending(
    val serverId: String,
    val state: String,
    val verifier: String,
    val redirectUri: String,
    val tokenEndpoint: String,
    val clientId: String,
    val scope: String,
    val resource: String,
    val createdAt: Long = System.currentTimeMillis()
)

class McpOAuthException(message: String) : Exception(message)
