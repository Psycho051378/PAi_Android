package com.pai.android.agent.skills.home.yandex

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

class YandexApiException(
    val code: Int,
    override val message: String
) : Exception(message)

/**
 * Клиент официального Yandex Smart Home API (api.iot.yandex.net).
 *
 * Токен берётся из [YandexAuthRepository] и не логируется.
 */
@Singleton
class YandexSmartHomeClient @Inject constructor(
    private val auth: YandexAuthRepository
) {

    companion object {
        private const val BASE = "https://api.iot.yandex.net"
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun userInfo(): JSONObject = request("GET", "/v1.0/user/info")

    suspend fun device(deviceId: String): JSONObject =
        request("GET", "/v1.0/devices/${encode(deviceId)}")

    suspend fun executeDeviceActions(deviceId: String, actions: JSONArray): JSONObject {
        val body = JSONObject().put(
            "devices",
            JSONArray().put(
                JSONObject()
                    .put("id", deviceId)
                    .put("actions", actions)
            )
        )
        val response = request("POST", "/v1.0/devices/actions", body)
        ensureActionResults(response)
        return response
    }

    /**
     * Групповое действие. Yandex не документирует тело так же подробно,
     * как для устройств, но исторически принимает {"actions":[...]}.
     * Ошибка API честно вернётся наверх.
     */
    suspend fun executeGroupActions(groupId: String, actions: JSONArray): JSONObject {
        val body = JSONObject().put("actions", actions)
        val response = request("POST", "/v1.0/groups/${encode(groupId)}/actions", body)
        ensureActionResults(response)
        return response
    }

    /** Сценарий запускается пустым POST. */
    suspend fun runScenario(scenarioId: String): JSONObject =
        request("POST", "/v1.0/scenarios/${encode(scenarioId)}/actions")

    private suspend fun request(
        method: String,
        path: String,
        body: JSONObject? = null
    ): JSONObject = withContext(Dispatchers.IO) {
        val token = auth.getToken() ?: throw YandexApiException(
            401,
            "Токен Yandex не сохранён. Введи OAuth-токен в авторизации производителей."
        )

        val builder = Request.Builder()
            .url(BASE + path)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .header("User-Agent", "PaiAndroid/1.0 (Yandex Smart Home)")

        if (method == "GET") {
            builder.get()
        } else {
            val payload = body?.toString()
            builder.post(
                if (payload != null) {
                    payload.toRequestBody(JSON)
                } else {
                    // Сценарий запускается пустым POST без тела.
                    ByteArray(0).toRequestBody(null)
                }
            )
        }

        try {
            client.newCall(builder.build()).execute().use { response ->
                val text = response.body?.string().orEmpty()
                val json = runCatching { if (text.isBlank()) JSONObject() else JSONObject(text) }
                    .getOrElse { JSONObject() }

                if (!response.isSuccessful) {
                    val message = json.optString("message").ifBlank {
                        json.optJSONObject("error")?.optString("message").orEmpty()
                    }.ifBlank { "HTTP ${response.code}" }
                    throw YandexApiException(response.code, message)
                }
                if (json.optString("status") == "error") {
                    val message = json.optString("message").ifBlank { "Yandex API вернул ошибку" }
                    throw YandexApiException(response.code, message)
                }
                json
            }
        } catch (e: YandexApiException) {
            throw e
        } catch (e: Exception) {
            throw YandexApiException(0, "Yandex API: ${e.message ?: "сетевая ошибка"}")
        }
    }

    /**
     * Даже при status=ok отдельная capability может вернуть action_result=ERROR.
     * Не показываем пользователю ложный успех.
     */
    private fun ensureActionResults(json: JSONObject) {
        val devices = json.optJSONArray("devices") ?: return
        devices.forEachObject { device ->
            val capabilities = device.optJSONArray("capabilities") ?: return@forEachObject
            capabilities.forEachObject { cap ->
                val result = cap.optJSONObject("state")?.optJSONObject("action_result")
                    ?: return@forEachObject
                val status = result.optString("status")
                if (status.isNotBlank() && !status.equals("DONE", ignoreCase = true)) {
                    val message = result.optString("error_message").ifBlank {
                        result.optString("error_code").ifBlank { "действие не выполнено ($status)" }
                    }
                    throw YandexApiException(0, "Yandex: $message")
                }
            }
        }
    }

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8")
}
