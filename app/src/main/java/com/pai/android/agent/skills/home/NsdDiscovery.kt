package com.pai.android.agent.skills.home

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.pai.android.agent.skills.home.identity.MacUtil
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Правильный mDNS через системный NsdManager.
 *
 * Самописный парсер DNS остаётся fallback'ом (и работает через Wi-Fi-bound
 * multicast), потому что NsdManager не всегда доступен при VPN и не все
 * прошивки отдают SRV/TXT. Здесь же системный resolver сам разбирает
 * сжатые имена, SRV, TXT и IPv4/IPv6.
 */
@Singleton
class NsdDiscovery @Inject constructor(
    @ApplicationContext private val context: Context
) {

    companion object {
        private const val TAG = "NsdDiscovery"
        private const val MAX_RESOLVES_PER_TYPE = 24
        private val SERVICE_TYPES = listOf(
            "_http._tcp",
            "_googlecast._tcp",
            "_hap._tcp",
            "_homekit._tcp",
            "_miio._udp",
            "_yeelight._tcp",
            "_shelly._tcp",
            "_esphomelib._tcp",
            "_airplay._tcp",
            "_raop._tcp",
            "_ipp._tcp",
            "_printer._tcp",
            "_mqtt._tcp",
            "_matter._tcp"
        )
    }

    private val nsdManager: NsdManager?
        get() = context.getSystemService(Context.NSD_SERVICE) as? NsdManager

    suspend fun discover(timeoutMs: Long = 2500): List<MulticastDiscovery.DiscoveredDevice> {
        val manager = nsdManager ?: return emptyList()
        return coroutineScope {
            SERVICE_TYPES.map { type ->
                async(Dispatchers.IO) {
                    withTimeoutOrNull(timeoutMs) {
                        discoverType(manager, type)
                    }.orEmpty()
                }
            }.awaitAll().flatten()
                .groupBy { it.ip }
                .map { (_, devices) ->
                    devices.maxByOrNull { quality(it) } ?: devices.first()
                }
        }
    }

    private suspend fun discoverType(
        manager: NsdManager,
        serviceType: String
    ): List<MulticastDiscovery.DiscoveredDevice> {
        val found = mutableListOf<MulticastDiscovery.DiscoveredDevice>()
        val flow = callbackFlow {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {
                    Log.d(TAG, "discovery started: $regType")
                }

                override fun onServiceFound(service: NsdServiceInfo) {
                    trySend(service)
                }

                override fun onServiceLost(service: NsdServiceInfo) {
                    Log.d(TAG, "service lost: ${service.serviceName}")
                }

                override fun onDiscoveryStopped(serviceType: String) {
                    Log.d(TAG, "discovery stopped: $serviceType")
                    close()
                }

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.w(TAG, "start failed $serviceType: $errorCode")
                    close()
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.w(TAG, "stop failed $serviceType: $errorCode")
                }
            }
            try {
                manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
            } catch (e: Exception) {
                Log.w(TAG, "discoverServices($serviceType) error: ${e.message}")
                close(e)
            }
            awaitClose {
                runCatching { manager.stopServiceDiscovery(listener) }
            }
        }

        flow.take(MAX_RESOLVES_PER_TYPE).collect { service ->
            resolve(manager, service)?.let { found.add(it) }
        }
        return found
    }

    @Suppress("DEPRECATION")
    private suspend fun resolve(
        manager: NsdManager,
        service: NsdServiceInfo
    ): MulticastDiscovery.DiscoveredDevice? = suspendCancellableCoroutine { continuation ->
        try {
            manager.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.d(TAG, "resolve failed ${serviceInfo.serviceName}: $errorCode")
                    if (continuation.isActive) continuation.resume(null)
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    if (!continuation.isActive) return
                    val address = serviceInfo.host
                    val ip = (address as? Inet4Address)?.hostAddress
                        ?: address?.hostAddress?.takeIf { !it.contains(':') }
                    if (ip.isNullOrBlank()) {
                        continuation.resume(null)
                        return
                    }
                    val attrs = serviceInfo.attributes.orEmpty().mapValues { (_, value) ->
                        runCatching { String(value, Charsets.UTF_8) }.getOrDefault("")
                    }
                    val friendly = attrs["fn"]?.takeIf { it.isNotBlank() }
                        ?: attrs["name"]?.takeIf { it.isNotBlank() }
                        ?: serviceInfo.serviceName
                    val mac = MacUtil.normalize(
                        attrs["mac"] ?: attrs["id"]?.takeIf { it.matches(Regex("""[0-9a-fA-F:]{12,17}""")) }
                    )
                    continuation.resume(
                        MulticastDiscovery.DiscoveredDevice(
                            ip = ip,
                            mac = mac,
                            hostname = serviceInfo.serviceName,
                            serviceType = mapServiceType(serviceInfo.serviceType),
                            friendlyName = friendly,
                            source = "nsd"
                        )
                    )
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "resolve error: ${e.message}")
            if (continuation.isActive) continuation.resume(null)
        }
    }

    private fun mapServiceType(type: String?): String? {
        val lower = type?.lowercase().orEmpty()
        return when {
            lower.contains("_esphomelib") || lower.contains("_esphome") -> "esphome"
            lower.contains("_googlecast") || lower.contains("_cast") -> "chromecast"
            lower.contains("_hap") || lower.contains("_homekit") -> "homekit_accessory"
            lower.contains("_miio") || lower.contains("_xiaomi") -> "xiaomi"
            lower.contains("_yeelight") -> "smart_light"
            lower.contains("_shelly") -> "shelly"
            lower.contains("_mqtt") -> "mqtt_broker"
            lower.contains("_airplay") || lower.contains("_raop") -> "apple_tv"
            lower.contains("_ipp") || lower.contains("_printer") -> "printer"
            lower.contains("_matter") -> "matter"
            lower.contains("_http") -> "web_server"
            else -> null
        }
    }

    private fun quality(device: MulticastDiscovery.DiscoveredDevice): Int =
        (if (device.mac != null) 4 else 0) +
            (if (device.serviceType != null) 2 else 0) +
            (if (device.friendlyName != null) 1 else 0) +
            (if (device.source == "nsd") 1 else 0)
}
