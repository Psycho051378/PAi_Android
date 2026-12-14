package com.pai.android.agent.automation

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Слушает переключения Wi-Fi и отдаёт события в AutomationEngine.
 *
 * Живёт в foreground SchedulerService, поэтому не зависит от открытого UI.
 * SSID на Android 10+ может требовать разрешение на геолокацию; если система
 * его скрывает, правило с пустым filter всё равно сработает на подключение.
 */
@Singleton
class WifiTriggerMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: AutomationStore,
    private val engine: AutomationEngine
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectivity by lazy {
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }
    private val wifiManager by lazy {
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    }

    @Volatile
    private var callback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var lastSsid: String = ""

    fun refresh() {
        val hasWifiRules = store.rules().any {
            it.enabled && it.trigger == AutomationRule.TRIGGER_WIFI
        }
        if (hasWifiRules) start() else stop()
    }

    @Synchronized
    fun start() {
        if (callback != null) return
        val manager = connectivity ?: return
        val request = NetworkRequest.Builder()
            .addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        val networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch {
                    // Даём системе обновить WifiInfo после установки соединения.
                    delay(600)
                    val ssid = currentSsid()
                    if (ssid == lastSsid) return@launch
                    lastSsid = ssid
                    engine.onEvent(
                        trigger = AutomationRule.TRIGGER_WIFI,
                        source = ssid,
                        text = "connected"
                    )
                }
            }

            override fun onLost(network: Network) {
                scope.launch {
                    val previous = lastSsid
                    lastSsid = ""
                    engine.onEvent(
                        trigger = AutomationRule.TRIGGER_WIFI,
                        source = previous,
                        text = "disconnected"
                    )
                }
            }
        }
        try {
            manager.registerNetworkCallback(request, networkCallback)
            callback = networkCallback
            lastSsid = currentSsid()
        } catch (e: Exception) {
            println("WifiTriggerMonitor: register failed: ${e.message}")
            callback = null
        }
    }

    @Synchronized
    fun stop() {
        val manager = connectivity ?: return
        callback?.let {
            try {
                manager.unregisterNetworkCallback(it)
            } catch (_: Exception) {
                // Уже отменён системой.
            }
        }
        callback = null
        lastSsid = ""
    }

    @Suppress("DEPRECATION")
    private fun currentSsid(): String {
        return try {
            val ssid = wifiManager?.connectionInfo?.ssid
                ?.removeSurrounding("\"")
                ?.trim()
                .orEmpty()
            if (ssid.isEmpty() || ssid == "<unknown ssid>" || ssid == "0x") {
                "wifi"
            } else {
                ssid
            }
        } catch (e: SecurityException) {
            "wifi"
        } catch (_: Exception) {
            "wifi"
        }
    }
}
