package com.pai.android.agent.skills.home.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import okhttp3.OkHttpClient
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Socket
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Привязка сокетов к Wi-Fi сети.
 *
 * Зачем это нужно.
 *
 * Если на телефоне активен VPN (Cloudflare WARP, WireGuard, корпоративный
 * «always-on»), то маршрут по умолчанию указывает в туннель. Пакеты на
 * 255.255.255.255 и на multicast-адреса уходят **в туннель**, а не в Wi-Fi,
 * и никакие устройства в локальной сети их не получают. Снаружи это выглядит
 * как «сканирование ничего не находит», хотя сеть полна устройств.
 *
 * Проверено на реальной сети: без привязки WiZ-broadcast даёт 0 ответов,
 * с привязкой к Wi-Fi — ответы от всех ламп.
 *
 * [Network.bindSocket] (API 23/24) привязывает конкретный сокет к конкретной
 * сети, не затрагивая остальной процесс.
 */
@Singleton
class LanNetwork @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val connectivity: ConnectivityManager?
        get() = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    /**
     * Активная Wi-Fi сеть (не VPN, не мобильная).
     * null — если Wi-Fi выключен или приложение не имеет доступа к состоянию сети.
     */
    fun wifiNetwork(): Network? {
        return try {
            val cm = connectivity ?: return null
            cm.allNetworks.firstOrNull { network ->
                val caps = cm.getNetworkCapabilities(network) ?: return@firstOrNull false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            }
        } catch (e: Exception) {
            println("LanNetwork: wifiNetwork error — ${e.message}")
            null
        }
    }

    /** IPv4-адрес телефона в Wi-Fi сети. */
    fun wifiIpv4(): String? {
        return try {
            val cm = connectivity ?: return null
            val network = wifiNetwork() ?: return null
            val link = cm.getLinkProperties(network) ?: return null
            val address: LinkAddress = link.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return null
            address.address.hostAddress
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Широковещательный адрес подсети (192.168.0.255 для 192.168.0.0/24).
     *
     * Надёжнее, чем 255.255.255.255: часть точек доступа и VPN-стеков
     * отбрасывают глобальный broadcast, но пропускают broadcast своей подсети.
     */
    fun broadcastAddress(): String? {
        return try {
            val cm = connectivity ?: return broadcastAddressFor(wifiIpv4() ?: return null)
            val network = wifiNetwork() ?: return broadcastAddressFor(wifiIpv4() ?: return null)
            val link = cm.getLinkProperties(network) ?: return broadcastAddressFor(wifiIpv4() ?: return null)
            val linkAddress = link.linkAddresses.firstOrNull { it.address is Inet4Address }
                ?: return broadcastAddressFor(wifiIpv4() ?: return null)
            subnetBroadcast(linkAddress.address.hostAddress, linkAddress.prefixLength)
                ?: broadcastAddressFor(linkAddress.address.hostAddress)
        } catch (e: Exception) {
            println("LanNetwork: broadcastAddress error — ${e.message}")
            null
        }
    }

    companion object {
        /**
         * Чистая функция для тестов: 192.168.1.42 → 192.168.1.255.
         * Без маски считается домашняя /24.
         */
        fun broadcastAddressFor(ip: String): String? = subnetBroadcast(ip, 24)

        /** Broadcast с учётом реальной длины префикса (например, /16 или /20). */
        fun subnetBroadcast(ip: String, prefixLength: Int): String? {
            if (prefixLength !in 0..32) return null
            val octets = ip.trim().split(".")
            if (octets.size != 4) return null
            var value = 0L
            for (part in octets) {
                val octet = part.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
                value = (value shl 8) or octet.toLong()
            }
            val mask = if (prefixLength == 0) 0L else (0xFFFFFFFFL shl (32 - prefixLength)) and 0xFFFFFFFFL
            val broadcast = (value or (mask.inv() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
            return listOf(
                (broadcast shr 24) and 0xFF,
                (broadcast shr 16) and 0xFF,
                (broadcast shr 8) and 0xFF,
                broadcast and 0xFF
            ).joinToString(".")
        }
    }

    /** Привязать UDP-сокет к Wi-Fi. Возвращает true, если привязка удалась. */
    fun bind(socket: DatagramSocket): Boolean {
        val network = wifiNetwork() ?: return false
        return try {
            network.bindSocket(socket)
            true
        } catch (e: Exception) {
            println("LanNetwork: bind(DatagramSocket) error — ${e.message}")
            false
        }
    }

    /** Привязать TCP-сокет к Wi-Fi. */
    fun bind(socket: Socket): Boolean {
        val network = wifiNetwork() ?: return false
        return try {
            network.bindSocket(socket)
            true
        } catch (e: Exception) {
            println("LanNetwork: bind(Socket) error — ${e.message}")
            false
        }
    }

    /**
     * HTTP-клиент, привязанный к Wi-Fi. Без этого при VPN запросы к
     * локальным устройствам уходят в туннель и выглядят как «устройство offline».
     */
    fun boundHttpClient(base: OkHttpClient): OkHttpClient {
        val network = wifiNetwork() ?: return base
        // Кэш обязан учитывать base: trust-all клиент HttpProber и обычный
        // клиент Shelly/Tasmota — разные SSL-политики. Раньше кэш был один
        // на сеть и мог вернуть чужой клиент.
        val key = base to network
        return httpClients[key] ?: base.newBuilder()
            .socketFactory(network.socketFactory)
            .build()
            .also { httpClients[key] = it }
    }

    private val httpClients = java.util.concurrent.ConcurrentHashMap<Pair<OkHttpClient, Network>, OkHttpClient>()
}
