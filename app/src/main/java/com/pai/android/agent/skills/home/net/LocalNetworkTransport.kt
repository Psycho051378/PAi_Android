package com.pai.android.agent.skills.home.net

import android.net.Network
import okhttp3.OkHttpClient
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.Socket
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Единая точка локального транспорта Home Network.
 *
 * Все TCP/UDP/HTTP-запросы к домашним устройствам должны создаваться здесь:
 * тогда сокет привязан к Wi-Fi, а не к VPN, и имеет одинаковые таймауты.
 * Это не «ещё один сканер», а слой, через который проходят сканеры,
 * пробники идентичности и контроллеры.
 */
@Singleton
class LocalNetworkTransport @Inject constructor(
    private val lanNetwork: LanNetwork
) {

    fun wifiNetwork(): Network? = lanNetwork.wifiNetwork()

    fun wifiIpv4(): String? = lanNetwork.wifiIpv4()

    fun broadcastAddress(): String? = lanNetwork.broadcastAddress()

    fun bind(socket: DatagramSocket): Boolean = lanNetwork.bind(socket)

    fun bind(socket: Socket): Boolean = lanNetwork.bind(socket)

    fun httpClient(base: OkHttpClient): OkHttpClient = lanNetwork.boundHttpClient(base)

    /** TCP-сокет, уже привязанный к Wi-Fi и подключённый к адресу. */
    fun openTcp(ip: String, port: Int, timeoutMs: Int): Socket? {
        val socket = Socket()
        return try {
            // Если Wi-Fi нет, bind вернёт false; соединение всё равно
            // попробуем, чтобы не ломать сценарии с эмулятором/локальным хостом.
            bind(socket)
            socket.soTimeout = timeoutMs
            socket.connect(InetSocketAddress(ip, port), timeoutMs)
            socket
        } catch (e: Exception) {
            try { socket.close() } catch (_: Exception) {}
            null
        }
    }

    /** UDP-сокет с broadcast и таймаутом, привязанный к Wi-Fi. */
    fun openUdp(timeoutMs: Int): DatagramSocket? {
        val socket = DatagramSocket()
        return try {
            bind(socket)
            socket.broadcast = true
            socket.soTimeout = timeoutMs.coerceAtLeast(100)
            socket
        } catch (e: Exception) {
            try { socket.close() } catch (_: Exception) {}
            null
        }
    }

    /**
     * Multicast-сокет для mDNS/SSDP. Если интерфейс Wi-Fi найден,
     * сокет вступает в группу на нём; иначе возвращает null.
     */
    fun openMulticast(port: Int, group: String, timeoutMs: Int): MulticastSocket? {
        val socket = try {
            MulticastSocket(null)
        } catch (e: Exception) {
            return null
        }
        return try {
            bind(socket)
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(port))
            val iface = wifiInterface()
            if (iface == null) {
                try { socket.close() } catch (_: Exception) {}
                return null
            }
            socket.networkInterface = iface
            socket.joinGroup(InetAddress.getByName(group))
            socket.soTimeout = timeoutMs.coerceAtLeast(100)
            socket
        } catch (e: Exception) {
            try { socket.close() } catch (_: Exception) {}
            null
        }
    }

    /** Сетевой интерфейс, на котором лежит Wi-Fi IPv4. */
    fun wifiInterface(): NetworkInterface? {
        val ip = lanNetwork.wifiIpv4() ?: return null
        return try {
            Collections.list(NetworkInterface.getNetworkInterfaces())
                .firstOrNull { iface ->
                    iface.isUp && !iface.isLoopback && Collections.list(iface.inetAddresses)
                        .any { it.hostAddress == ip }
                }
        } catch (e: Exception) {
            null
        }
    }
}
