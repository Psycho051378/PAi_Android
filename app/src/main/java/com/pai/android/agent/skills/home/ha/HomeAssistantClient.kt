package com.pai.android.agent.skills.home.ha

import com.pai.android.agent.skills.home.net.LocalNetworkTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * REST-клиент Home Assistant (без внешней библиотеки).
 *
 * HA выступает шлюзом: сканер находит сам сервер, а устройства за ним
 * управляются через /api/services. Для локального адреса клиент
 * привязывается к Wi-Fi, для внешнего URL используется обычная сеть.
 */
@Singleton
class HomeAssistantClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val transport: LocalNetworkTransport
) {

    data class Config(val url: String, val token: String)

    data class Entity(
        val entityId: String,
        val friendlyName: String,
        val state: String,
        val domain: String
    )

    data class CallResult(val success: Boolean, val message: String)

    companion object {
        private const val JSON = "application/json; charset=utf-8"
    }

    suspend fun test(config: Config): CallResult = withContext(Dispatchers.IO) {
        if (config.url.isBlank()) return@withContext CallResult(false, "URL Home Assistant не задан")
        try {
            val request = Request.Builder()
                .url("${normalizeHaUrl(config.url)}/api/")
                .header("Authorization", "Bearer ${config.token}")
                .get()
                .build()
            clientFor(config).newCall(request).execute().use { response ->
                when (response.code) {
                    200 -> CallResult(true, "Home Assistant доступен")
                    401, 403 -> CallResult(false, "Home Assistant: неверный долгоживущий токен")
                    else -> CallResult(false, "Home Assistant: HTTP ${response.code}")
                }
            }
        } catch (e: Exception) {
            CallResult(false, "Home Assistant недоступен: ${e.message?.take(120)}")
        }
    }

    suspend fun entities(config: Config): List<Entity> = withContext(Dispatchers.IO) {
        if (config.url.isBlank()) return@withContext emptyList()
        try {
            val request = Request.Builder()
                .url("${normalizeHaUrl(config.url)}/api/states")
                .header("Authorization", "Bearer ${config.token}")
                .get()
                .build()
            clientFor(config).newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val body = response.body?.string().orEmpty()
                val array = JSONArray(body)
                (0 until array.length()).mapNotNull { index ->
                    val obj = array.optJSONObject(index) ?: return@mapNotNull null
                    val entityId = obj.optString("entity_id")
                    if (entityId.isBlank()) return@mapNotNull null
                    val attributes = obj.optJSONObject("attributes") ?: JSONObject()
                    val friendly = attributes.optString("friendly_name").ifBlank { entityId }
                    Entity(
                        entityId = entityId,
                        friendlyName = friendly,
                        state = obj.optString("state", "unknown"),
                        domain = entityId.substringBefore('.')
                    )
                }.sortedBy { it.friendlyName.lowercase() }
            }
        } catch (e: Exception) {
            println("HomeAssistantClient: entities error — ${e.message}")
            emptyList()
        }
    }

    suspend fun callService(
        config: Config,
        domain: String,
        service: String,
        entityId: String,
        data: Map<String, Any> = emptyMap()
    ): CallResult = withContext(Dispatchers.IO) {
        if (config.url.isBlank()) return@withContext CallResult(false, "URL Home Assistant не задан")
        if (domain.isBlank() || service.isBlank() || entityId.isBlank()) {
            return@withContext CallResult(false, "Не хватает domain/service/entity_id для Home Assistant")
        }
        try {
            val payload = JSONObject().apply {
                put("entity_id", entityId)
                data.forEach { (key, value) -> put(key, value) }
            }
            val body = payload.toString().toRequestBody(JSON.toMediaType())
            val request = Request.Builder()
                .url("${normalizeHaUrl(config.url)}/api/services/$domain/$service")
                .header("Authorization", "Bearer ${config.token}")
                .post(body)
                .build()
            clientFor(config).newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    CallResult(true, "Home Assistant: $domain.$service → $entityId")
                } else {
                    CallResult(
                        false,
                        "Home Assistant: HTTP ${response.code} ${response.body?.string()?.take(160).orEmpty()}"
                    )
                }
            }
        } catch (e: Exception) {
            CallResult(false, "Home Assistant: ${e.message?.take(160)}")
        }
    }

    private fun clientFor(config: Config): OkHttpClient {
        val base = if (isLocalHaUrl(config.url)) transport.httpClient(okHttpClient) else okHttpClient
        return base.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }

}


internal fun normalizeHaUrl(raw: String): String {
    var url = raw.trim().trimEnd('/')
    if (!url.startsWith("http://", ignoreCase = true) &&
        !url.startsWith("https://", ignoreCase = true)
    ) {
        url = "http://$url"
    }
    return url
}

/** Локальный HA привязываем к Wi-Fi; внешний URL оставляем в обычной сети. */
internal fun isLocalHaUrl(raw: String): Boolean {
    val host = runCatching {
        java.net.URI(normalizeHaUrl(raw)).host?.lowercase()
    }.getOrNull() ?: return false
    if (host == "localhost" || host.endsWith(".local")) return true
    val parts = host.split(".")
    if (parts.size != 4) return false
    val octets = parts.mapNotNull { it.toIntOrNull() }
    if (octets.size != 4) return false
    return when {
        octets[0] == 10 -> true
        octets[0] == 192 && octets[1] == 168 -> true
        octets[0] == 172 && octets[1] in 16..31 -> true
        else -> false
    }
}
