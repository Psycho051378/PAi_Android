package com.pai.android.agent.skills.home.identity

import com.pai.android.agent.skills.home.net.LocalNetworkTransport
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Общий HTTP-клиент для пробников идентичности.
 *
 * Все запросы идут через [LocalNetworkTransport]: при VPN локальное
 * устройство иначе выглядит offline. Таймауты короткие — в локальной сети
 * молчащий хост должен отваливаться за 400 мс, а не за 10 с.
 */
@Singleton
class ProbeHttp @Inject constructor(
    private val transport: LocalNetworkTransport
) {

    private val base: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(400, TimeUnit.MILLISECONDS)
        .readTimeout(900, TimeUnit.MILLISECONDS)
        .callTimeout(1200, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private val client: OkHttpClient
        get() = transport.httpClient(base)

    /** GET с телом ответа или null при любой ошибке. */
    fun get(url: String): String? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "PAi/1.0 (identity probe)")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else response.body?.string()
            }
        } catch (e: Exception) {
            null
        }
    }

    /** GET + разбор JSON. Возвращает null и на сетевую ошибку, и на не-JSON. */
    fun getJson(url: String): JSONObject? {
        val body = get(url) ?: return null
        return try {
            JSONObject(body)
        } catch (e: Exception) {
            null
        }
    }
}
