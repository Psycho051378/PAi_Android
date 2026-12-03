package com.pai.android.agent.skills.home.router

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * HTTP-драйверы для роутеров, у которых нет готового обработчика в
 * [HttpRouterClient]. Все запросы идут через OkHttp и cookie-jar, поэтому
 * login и последующий список клиентов используют одну сессию.
 *
 * Драйверы намеренно best-effort: прошивки одного вендора отличаются.
 * Если AUTO не смог определить вендор, UI позволяет выбрать драйвер вручную.
 */
object VendorRouterDrivers {

    private const val TIMEOUT_MS = 4_000L

    suspend fun scan(config: RouterConfig, baseClient: OkHttpClient): Map<String, String> =
        withContext(Dispatchers.IO) {
            val detectionClient = buildClient(baseClient)
            val vendors = when (config.vendor) {
                RouterVendor.AUTO -> {
                    val detected = detectVendor(config, detectionClient)
                    if (detected != null && detected != RouterVendor.AUTO) {
                        listOf(detected)
                    } else {
                        listOf(
                            RouterVendor.KEENETIC,
                            RouterVendor.ASUS,
                            RouterVendor.D_LINK,
                            RouterVendor.OPENWRT,
                            RouterVendor.MIKROTIK,
                            RouterVendor.FRITZBOX,
                            RouterVendor.UNIFI
                        )
                    }
                }
                RouterVendor.TP_LINK -> emptyList() // обрабатывается HttpRouterClient
                else -> listOf(config.vendor)
            }
            if (vendors.isEmpty()) return@withContext emptyMap()

            // Драйверы независимы — запускаем параллельно, чтобы AUTO не
            // ждал последовательно семь таймаутов на чужом роутере.
            val results = coroutineScope {
                vendors.map { vendor ->
                    async(Dispatchers.IO) {
                        try {
                            scanVendor(vendor, config, baseClient)
                        } catch (e: Exception) {
                            println("VendorRouterDrivers: ${vendor.name} error: ${e.message}")
                            emptyMap()
                        }
                    }
                }.awaitAll()
            }
            results.firstOrNull { it.isNotEmpty() }?.also {
                println("VendorRouterDrivers: detected ${it.size} clients")
            } ?: emptyMap()
        }

    private fun scanVendor(
        vendor: RouterVendor,
        config: RouterConfig,
        baseClient: OkHttpClient
    ): Map<String, String> = when (vendor) {
        RouterVendor.KEENETIC -> scanKeenetic(config, buildClient(baseClient))
        RouterVendor.ASUS -> scanAsus(config, buildClient(baseClient))
        RouterVendor.D_LINK -> scanDLink(config, buildClient(baseClient))
        RouterVendor.OPENWRT -> scanOpenWrt(config, buildClient(baseClient))
        RouterVendor.MIKROTIK -> scanMikroTik(config, buildClient(baseClient))
        RouterVendor.FRITZBOX -> scanFritzBox(config, baseClient)
        RouterVendor.UNIFI -> scanUniFi(config, buildClient(baseClient))
        else -> emptyMap()
    }

    /** Быстрое определение вендора по HTML/заголовкам. */
    fun detectVendor(config: RouterConfig, client: OkHttpClient): RouterVendor? {
        val base = baseUrl(config)
        return try {
            val response = client.newCall(Request.Builder().url(base).get().build()).execute()
            val body = response.body?.string().orEmpty()
            val headers = response.headers.toString()
            response.close()
            detectVendorFromSignals(body, headers)
        } catch (_: Exception) {
            null
        }
    }

    internal fun detectVendorFromSignals(bodyRaw: String, headersRaw: String): RouterVendor? {
        val body = bodyRaw.lowercase()
        val headers = headersRaw.lowercase()
        return when {
            body.contains("keenetic") || headers.contains("x-ndm") -> RouterVendor.KEENETIC
            body.contains("asus") -> RouterVendor.ASUS
            body.contains("d-link") || body.contains("dlink") -> RouterVendor.D_LINK
            body.contains("luci") || body.contains("openwrt") -> RouterVendor.OPENWRT
            body.contains("routeros") || body.contains("mikrotik") -> RouterVendor.MIKROTIK
            body.contains("fritz") -> RouterVendor.FRITZBOX
            body.contains("unifi") -> RouterVendor.UNIFI
            body.contains("tp-link") || body.contains("tplink") ||
                body.contains("archer") || body.contains("deco") -> RouterVendor.TP_LINK
            else -> null
        }
    }

    // ══════════════════════════ Keenetic ══════════════════════════

    private fun scanKeenetic(config: RouterConfig, client: OkHttpClient): Map<String, String> {
        val base = baseUrl(config)
        val authResponse = get(client, "$base/auth")
        val realm = authResponse.header("X-NDM-Realm").orEmpty()
        val challenge = authResponse.header("X-NDM-Challenge").orEmpty()
        val status = authResponse.code
        authResponse.close()

        if (challenge.isNotBlank()) {
            val md5 = md5Hex("${config.username}:$realm:${config.password}")
            val password = sha256Hex(challenge + md5)
            postJson(
                client,
                "$base/auth",
                JSONObject().put("login", config.username).put("password", password).toString()
            ).close()
        } else if (status == 401 && config.username.isNotBlank()) {
            // Некоторые прошивки без challenge принимают обычный login/password.
            postJson(
                client,
                "$base/auth",
                JSONObject().put("login", config.username).put("password", config.password).toString()
            ).close()
        }

        val paths = listOf(
            "/rci/show/ip/dhcp",
            "/rci/show/ip/hotspot",
            "/rci/show/ip/arp"
        )
        val result = linkedMapOf<String, String>()
        for (path in paths) {
            val response = get(client, base + path)
            val body = response.body?.string().orEmpty()
            response.close()
            result.putAll(extractClients(body))
            if (result.isNotEmpty()) break
        }
        return result
    }

    // ══════════════════════════ ASUSWRT ══════════════════════════

    private fun scanAsus(config: RouterConfig, client: OkHttpClient): Map<String, String> {
        val base = baseUrl(config)
        val token = Base64.encodeToString(
            "${config.username}:${config.password}".toByteArray(),
            Base64.NO_WRAP
        )
        val login = client.newCall(
            Request.Builder()
                .url("$base/login.cgi")
                .post(
                    FormBody.Builder()
                        .add("login_authorization", token)
                        .build()
                )
                .build()
        ).execute()
        login.close()

        val result = linkedMapOf<String, String>()
        val paths = listOf(
            "/appGet.cgi?hook=get_clientlist()",
            "/appGet.cgi?hook=dhcpLeaseList()",
            "/appGet.cgi?hook=get_clientlist"
        )
        for (path in paths) {
            val response = get(client, base + path)
            val body = response.body?.string().orEmpty()
            response.close()
            result.putAll(extractClients(body))
            if (result.isNotEmpty()) break
        }
        return result
    }

    // ══════════════════════════ D-Link ══════════════════════════

    private fun scanDLink(config: RouterConfig, client: OkHttpClient): Map<String, String> {
        val base = baseUrl(config)
        // Пробуем несколько типовых login-страниц; cookie-jar сохраняет сессию.
        listOf("/login.cgi", "/cgi-bin/login.cgi").forEach { path ->
            try {
                val response = client.newCall(
                    Request.Builder()
                        .url(base + path)
                        .post(
                            FormBody.Builder()
                                .add("username", config.username)
                                .add("password", config.password)
                                .build()
                        )
                        .build()
                ).execute()
                response.close()
            } catch (_: Exception) {
            }
        }

        val result = linkedMapOf<String, String>()
        val paths = listOf(
            "/cgi-bin/dhcp_client_list.cgi",
            "/dhcp_client_list.cgi",
            "/cgi-bin/arp.cgi",
            "/ARP.cgi",
            "/arp.cgi"
        )
        for (path in paths) {
            val response = get(client, base + path)
            val body = response.body?.string().orEmpty()
            response.close()
            result.putAll(extractClients(body))
            if (result.isNotEmpty()) break
        }
        return result
    }

    // ══════════════════════════ OpenWrt / ubus ══════════════════════════

    private fun scanOpenWrt(config: RouterConfig, client: OkHttpClient): Map<String, String> {
        val base = baseUrl(config)
        val login = postJson(
            client,
            "$base/ubus",
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", "call")
                .put(
                    "params",
                    JSONArray().apply {
                        put("00000000000000000000000000000000")
                        put("session")
                        put("login")
                        put(
                            JSONObject()
                                .put("username", config.username)
                                .put("password", config.password)
                        )
                    }
                )
                .toString()
        )
        val loginBody = login.body?.string().orEmpty()
        login.close()
        val session = runCatching {
            JSONObject(loginBody)
                .optJSONArray("result")
                ?.optJSONObject(1)
                ?.optString("ubus_rpc_session")
                .orEmpty()
        }.getOrDefault("")
        if (session.isBlank()) return emptyMap()

        val call = postJson(
            client,
            "$base/ubus",
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 2)
                .put("method", "call")
                .put(
                    "params",
                    JSONArray().apply {
                        put(session)
                        put("dhcp")
                        put("ipv4leases")
                        put(JSONObject())
                    }
                )
                .toString()
        )
        val body = call.body?.string().orEmpty()
        call.close()
        return extractClients(body)
    }

    // ══════════════════════════ MikroTik REST ══════════════════════════

    private fun scanMikroTik(config: RouterConfig, client: OkHttpClient): Map<String, String> {
        val bases = listOf(
            baseUrl(config),
            "https://${config.ip}:443"
        ).distinct()
        for (base in bases) {
            for (path in listOf("/rest/ip/dhcp-server/lease/print", "/rest/ip/arp/print")) {
                try {
                    val request = Request.Builder()
                        .url(base + path)
                        .header("Authorization", basicAuth(config))
                        .get()
                        .build()
                    val response = client.newCall(request).execute()
                    val body = response.body?.string().orEmpty()
                    response.close()
                    val parsed = extractClients(body)
                    if (parsed.isNotEmpty()) return parsed
                } catch (_: Exception) {
                }
            }
        }
        return emptyMap()
    }

    // ══════════════════════════ FRITZ!Box TR-064 ══════════════════════════

    private fun scanFritzBox(config: RouterConfig, baseClient: OkHttpClient): Map<String, String> {
        val client = buildClient(baseClient, fritzAuthenticator(config))
        val control = "http://${config.ip}:49000/upnp/control/hosts"
        val action = "urn:dslforum-org:service:Hosts:1#X_AVM-DE_GetHostListPath"
        val soap = """
            <?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:X_AVM-DE_GetHostListPath xmlns:u="urn:dslforum-org:service:Hosts:1"/>
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        val response = client.newCall(
            Request.Builder()
                .url(control)
                .header("SOAPAction", "\"$action\"")
                .post(soap.toRequestBody("text/xml; charset=utf-8".toMediaType()))
                .build()
        ).execute()
        val body = response.body?.string().orEmpty()
        response.close()
        val path = Regex("<NewX_AVM-DE_HostListPath>(.*?)</NewX_AVM-DE_HostListPath>")
            .find(body)?.groupValues?.get(1)?.trim().orEmpty()
        if (path.isBlank()) return emptyMap()

        val listUrl = if (path.startsWith("http")) path else "http://${config.ip}:49000$path"
        val listResponse = get(client, listUrl)
        val xml = listResponse.body?.string().orEmpty()
        listResponse.close()
        return extractFritzHosts(xml)
    }

    private fun fritzAuthenticator(config: RouterConfig): Authenticator = Authenticator { _, response ->
        if (response.request.header("Authorization") != null) return@Authenticator null
        val challenge = response.header("WWW-Authenticate") ?: return@Authenticator null
        if (!challenge.startsWith("Digest", ignoreCase = true)) return@Authenticator null
        val params = parseDigestChallenge(challenge)
        val realm = params["realm"] ?: ""
        val nonce = params["nonce"] ?: ""
        val qop = params["qop"]?.substringBefore(',') ?: "auth"
        val uri = response.request.url.encodedPath + (response.request.url.encodedQuery?.let { "?$it" } ?: "")
        val nc = "00000001"
        val cnonce = "%08x".format(SecureRandom().nextInt())
        val ha1 = md5Hex("${config.username}:$realm:${config.password}")
        val ha2 = md5Hex("${response.request.method}:$uri")
        val digest = md5Hex("$ha1:$nonce:$nc:$cnonce:$qop:$ha2")
        val header = buildString {
            append("Digest username=\"${config.username}\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", ")
            append("response=\"$digest\", qop=$qop, nc=$nc, cnonce=\"$cnonce\"")
        }
        response.request.newBuilder().header("Authorization", header).build()
    }

    // ══════════════════════════ UniFi ══════════════════════════

    private fun scanUniFi(config: RouterConfig, client: OkHttpClient): Map<String, String> {
        val base = baseUrl(config)
        val credentials = JSONObject()
            .put("username", config.username)
            .put("password", config.password)
            .toString()
        listOf("/api/login", "/api/auth/login").forEach { path ->
            try {
                postJson(client, base + path, credentials).close()
            } catch (_: Exception) {
            }
        }
        val result = linkedMapOf<String, String>()
        for (path in listOf(
            "/api/s/default/stat/sta",
            "/proxy/network/api/s/default/stat/sta"
        )) {
            val response = get(client, base + path)
            val body = response.body?.string().orEmpty()
            response.close()
            result.putAll(extractClients(body))
            if (result.isNotEmpty()) break
        }
        return result
    }

    // ══════════════════════════ helpers ══════════════════════════

    private fun baseUrl(config: RouterConfig): String =
        "http://${config.ip}:${if (config.port > 0) config.port else 80}"

    private fun basicAuth(config: RouterConfig): String =
        "Basic " + Base64.encodeToString(
            "${config.username}:${config.password}".toByteArray(),
            Base64.NO_WRAP
        )

    private fun get(client: OkHttpClient, url: String): Response =
        client.newCall(Request.Builder().url(url).get().build()).execute()

    private fun postJson(client: OkHttpClient, url: String, json: String): Response =
        client.newCall(
            Request.Builder()
                .url(url)
                .post(json.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
        ).execute()

    private fun buildClient(
        base: OkHttpClient,
        digestAuthenticator: Authenticator? = null
    ): OkHttpClient {
        val jar = SessionCookieJar()
        return try {
            val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = arrayOf()
            })
            val ssl = SSLContext.getInstance("TLS")
            ssl.init(null, trustAll, SecureRandom())
            base.newBuilder()
                .sslSocketFactory(ssl.socketFactory, trustAll[0] as X509TrustManager)
                .hostnameVerifier(HostnameVerifier { _, _ -> true })
                .cookieJar(jar)
                .callTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .connectTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .readTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .apply {
                    if (digestAuthenticator != null) this.authenticator(digestAuthenticator)
                }
                .build()
        } catch (_: Exception) {
            base.newBuilder()
                .cookieJar(jar)
                .callTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .build()
        }
    }

    private class SessionCookieJar : CookieJar {
        private val cookies = mutableListOf<Cookie>()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            this.cookies.removeAll { existing ->
                cookies.any { it.name == existing.name && it.domain == existing.domain }
            }
            this.cookies.addAll(cookies)
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            cookies.filter { it.matches(url) }
    }

    private fun extractClients(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val result = linkedMapOf<String, String>()
        try {
            val root = JSONTokener(raw).nextValue()
            walkJson(root, result)
        } catch (_: Exception) {
            // Не JSON — пробуем HTML/XML.
        }
        if (result.isEmpty()) extractClientsFromHtml(raw, result)
        return result
    }

    private fun walkJson(node: Any?, out: MutableMap<String, String>) {
        when (node) {
            is JSONObject -> {
                val ip = firstString(node, "ip", "address", "ipAddress", "IPAddress", "ip_addr")
                val mac = firstString(node, "mac", "mac-address", "macAddress", "MACAddress", "mac_addr")
                if (isIpv4(ip) && isMac(mac)) out[ip] = normalizeMac(mac)
                node.keys().forEach { key -> walkJson(node.opt(key), out) }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) walkJson(node.opt(i), out)
            }
        }
    }

    private fun firstString(obj: JSONObject, vararg keys: String): String {
        for (key in keys) {
            val value = obj.optString(key, "")
            if (value.isNotBlank()) return value.trim()
        }
        return ""
    }

    private fun extractClientsFromHtml(raw: String, out: MutableMap<String, String>) {
        val patterns = listOf(
            Regex(
                """(?i)(\d{1,3}(?:\.\d{1,3}){3})[^0-9A-F]{0,80}([0-9A-F]{2}(?::[0-9A-F]{2}){5})""",
                RegexOption.DOT_MATCHES_ALL
            ),
            Regex(
                """(?i)([0-9A-F]{2}(?::[0-9A-F]{2}){5})[^0-9]{0,80}(\d{1,3}(?:\.\d{1,3}){3})""",
                RegexOption.DOT_MATCHES_ALL
            )
        )
        for (pattern in patterns) {
            for (match in pattern.findAll(raw)) {
                val ip = match.groupValues[1]
                val mac = match.groupValues[2]
                if (isIpv4(ip) && isMac(mac)) out[ip] = normalizeMac(mac)
            }
        }
    }

    private fun extractFritzHosts(xml: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        Regex("<Host>(.*?)</Host>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { host ->
            val block = host.groupValues[1]
            val ip = Regex("<IPAddress>(.*?)</IPAddress>").find(block)?.groupValues?.get(1) ?: return@forEach
            val mac = Regex("<MACAddress>(.*?)</MACAddress>").find(block)?.groupValues?.get(1) ?: return@forEach
            if (isIpv4(ip.trim()) && isMac(mac.trim())) result[ip.trim()] = normalizeMac(mac.trim())
        }
        return result
    }

    private fun isIpv4(value: String): Boolean =
        Regex("""^(?:\d{1,3}\.){3}\d{1,3}$""").matches(value) &&
            value.split('.').all { part -> part.toIntOrNull()?.let { it in 0..255 } == true }

    private fun isMac(value: String): Boolean =
        Regex("""(?i)^[0-9a-f]{2}(:[0-9a-f]{2}){5}$""").matches(value.trim())

    private fun normalizeMac(value: String): String = value.trim().lowercase()

    private fun parseDigestChallenge(header: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        Regex("""(\w+)=(?:"([^"]*)"|([^,\s]+))""").findAll(header).forEach { match ->
            result[match.groupValues[1].lowercase()] =
                match.groupValues[2].ifBlank { match.groupValues[3] }
        }
        return result
    }

    private fun md5Hex(value: String): String =
        MessageDigest.getInstance("MD5").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun sha256Hex(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }
}
