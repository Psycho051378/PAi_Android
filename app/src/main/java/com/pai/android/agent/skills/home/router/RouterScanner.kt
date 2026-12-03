package com.pai.android.agent.skills.home.router

import android.content.Context
import android.net.wifi.WifiManager
import com.pai.android.agent.skills.home.net.LocalNetworkTransport
import dagger.hilt.android.qualifiers.ApplicationContext
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Результат проверки соединения с роутером.
 *
 * @param success true если соединение успешно и роутер отвечает.
 * @param deviceCount количество устройств в ARP-таблице.
 * @param protocol протокол, через который удалось подключиться.
 * @param error сообщение об ошибке (если success = false).
 */
data class TestResult(
    val success: Boolean,
    val deviceCount: Int = 0,
    val protocol: ProtocolType? = null,
    val error: String? = null
)

/**
 * Оркестратор для сканирования сети через роутер.
 *
 * Пробует протоколы по очереди (UPnP → HTTP → SNMP). SSH — честная
 * заглушка: без JSch/sshj он не работает, поэтому в перебор не входит.
 * Конфигурация передаётся напрямую (хранится в HomeSkill).
 */
@Singleton
class RouterScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val transport: LocalNetworkTransport,
    private val pythonScanner: RouterScannerPython? = null
) {

    companion object {
        private const val TAG = "RouterScanner"
    }

    /**
     * Сканирует сеть через роутер по заданной конфигурации.
     * Пробует протоколы: HTTP, SNMP, SSH (в порядке приоритета).
     */
    suspend fun scan(config: RouterConfig): Map<String, String> = withContext(Dispatchers.IO) {
        println("RouterScanner: scan started for ${config.ip} via ${config.protocol}")
        scanWithConfig(config)
    }

    /**
     * Сканирует с конкретной конфигурацией.
     * Пробует протоколы: HTTP, SNMP, SSH (в порядке надёжности).
     */
    private suspend fun scanWithConfig(config: RouterConfig): Map<String, String> {
        // Сначала пробуем UPnP (не требует пароля, работает на любом роутере)
        try {
            println("RouterScanner: trying UPnP first (no password needed)...")
            val upnpClient = UpnpRouterClient(config, transport)
            if (upnpClient.testConnection()) {
                println("RouterScanner: connected via UPnP")
                val arp = upnpClient.getArpTable()
                if (arp.isNotEmpty()) {
                    println("RouterScanner: got ${arp.size} entries via UPnP")
                    return arp
                } else {
                    println("RouterScanner: UPnP returned empty ARP, falling back")
                }
            } else {
                println("RouterScanner: UPnP connection failed")
            }
        } catch (e: Exception) {
            println("RouterScanner: UPnP error: ${e.message}")
        }

        // Вендорные HTTP-драйверы: Keenetic, ASUS, D-Link, OpenWrt,
        // MikroTik REST, FRITZ!Box TR-064, UniFi. TP-Link остаётся в
        // HttpRouterClient ниже, а UPnP уже попробован выше.
        try {
            val vendorResult = VendorRouterDrivers.scan(config, okHttpClient)
            if (vendorResult.isNotEmpty()) {
                println("RouterScanner: vendor driver returned ${vendorResult.size} entries")
                return vendorResult
            }
        } catch (e: Exception) {
            println("RouterScanner: vendor driver error: ${e.message}")
        }

        val protocolsToTry = when (config.protocol) {
            ProtocolType.HTTP -> listOf(ProtocolType.HTTP, ProtocolType.SNMP)
            ProtocolType.SNMP -> listOf(ProtocolType.SNMP, ProtocolType.HTTP)
            // SSH пока не реализован (нужна внешняя библиотека); не тратим
            // время на заведомо ложную попытку.
            ProtocolType.SSH -> listOf(ProtocolType.HTTP, ProtocolType.SNMP)
        }

        println("RouterScanner: trying protocols: ${protocolsToTry.joinToString { it.name }}")

        for (protocol in protocolsToTry) {
            try {
                val client = createClient(config, protocol)
                val connected = client.testConnection()
                if (connected) {
                    println("RouterScanner: connected via ${protocol.name}")
                    val arp = client.getArpTable()
                    if (arp.isNotEmpty()) {
                        println("RouterScanner: got ${arp.size} entries via ${protocol.name}")
                        return arp
                    }
                    println("RouterScanner: ${protocol.name} returned empty, trying next protocol")
                } else {
                    println("RouterScanner: ${protocol.name} connection failed")
                }
            } catch (e: Exception) {
                println("RouterScanner: ${protocol.name} error: ${e.message}")
            }
        }

        // 3. Fallback: Python через Chaquopy (tplinkrouterc6u)
        try {
            val py = pythonScanner
            if (py != null) {
                println("RouterScanner: trying Python fallback...")
                val arp = py.scan(config)
                if (arp.isNotEmpty()) {
                    println("RouterScanner: got ${arp.size} entries via Python")
                    return arp
                }
                println("RouterScanner: Python returned empty ARP")
            } else {
                println("RouterScanner: Python scanner not available")
            }
        } catch (e: Exception) {
            println("RouterScanner: Python fallback error: ${e.message}")
        }

        println("RouterScanner: all protocols failed")
        return emptyMap()
    }

    /**
     * Тестирует соединение с роутером по заданной конфигурации.
     * Возвращает TestResult с подробной информацией.
     */
    suspend fun testConnection(config: RouterConfig): TestResult = withContext(Dispatchers.IO) {
        println("RouterScanner: testConnection to ${config.ip} via ${config.protocol}")

        try {
            val vendorClients = VendorRouterDrivers.scan(config, okHttpClient)
            if (vendorClients.isNotEmpty()) {
                return@withContext TestResult(
                    success = true,
                    deviceCount = vendorClients.size,
                    protocol = config.protocol
                )
            }
        } catch (e: Exception) {
            println("RouterScanner: vendor test error: ${e.message}")
        }

        try {
            val client = createClient(config, config.protocol)
            val connected = client.testConnection()

            if (connected) {
                println("RouterScanner: connection OK, getting ARP table...")
                val arp = client.getArpTable()
                println("RouterScanner: ARP table size = ${arp.size}")

                TestResult(
                    success = true,
                    deviceCount = arp.size,
                    protocol = config.protocol
                )
            } else {
                TestResult(
                    success = false,
                    error = "Не удалось подключиться к ${config.ip}:${config.port} " +
                            "по протоколу ${config.protocol.name}"
                )
            }
        } catch (e: Exception) {
            println("RouterScanner: testConnection error: ${e.message}")
            TestResult(
                success = false,
                error = "Ошибка: ${e.message}"
            )
        }
    }

    /**
     * Получает текущий SSID сети.
     */
    suspend fun getCurrentSsid(): String? = withContext(Dispatchers.IO) {
        try {
            val wm = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return@withContext null
            val info = wm.connectionInfo ?: return@withContext null
            val ssid = info.ssid ?: return@withContext null
            ssid.removeSurrounding("\"").ifBlank { null }
        } catch (e: Exception) {
            println("RouterScanner: getCurrentSsid error: ${e.message}")
            null
        }
    }

    /**
     * Получает IP шлюза (роутера) из DHCP.
     */
    suspend fun getGatewayIp(): String? = withContext(Dispatchers.IO) {
        try {
            val wm = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return@withContext null
            val dhcp = wm.dhcpInfo ?: return@withContext null
            val gwInt = dhcp.gateway
            if (gwInt == 0) return@withContext null
            String.format(
                "%d.%d.%d.%d",
                gwInt and 0xff,
                gwInt shr 8 and 0xff,
                gwInt shr 16 and 0xff,
                gwInt shr 24 and 0xff
            )
        } catch (e: Exception) { null }
    }

    /**
     * Создаёт соответствующий RouterClient на основе протокола.
     */
    private fun createClient(config: RouterConfig, protocol: ProtocolType): RouterClient {
        val protoConfig = when (protocol) {
            ProtocolType.HTTP -> config.copy(port = if (config.port == 22 || config.port == 161) 80 else config.port)
            ProtocolType.SSH -> config.copy(port = if (config.port == 80 || config.port == 161) 22 else config.port)
            ProtocolType.SNMP -> config.copy(port = if (config.port == 80 || config.port == 22) 161 else config.port)
        }

        return when (protocol) {
            // HTTP-клиент получает базу, уже привязанную к Wi-Fi; createUnsafe
            // сохраняет socketFactory при newBuilder().
            ProtocolType.HTTP -> HttpRouterClient(protoConfig, transport.httpClient(okHttpClient))
            ProtocolType.SSH -> SshRouterClient(protoConfig)
            ProtocolType.SNMP -> SnmpRouterClient(protoConfig, transport)
        }
    }
}
