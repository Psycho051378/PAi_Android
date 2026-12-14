package com.pai.android.agent.skills.home.mqtt

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence

/**
 * Один MQTT-клиент на приложение. Paho Java-клиент не требует Android
 * Service и работает поверх обычных TCP/TLS сокетов.
 */
@Singleton
class MqttClientManager @Inject constructor(
    private val store: MqttConfigStore
) {
    private val _status = MutableStateFlow(MqttStatus())
    val status: StateFlow<MqttStatus> = _status.asStateFlow()

    private val states = ConcurrentHashMap<String, String>()
    @Volatile
    private var client: MqttAsyncClient? = null
    @Volatile
    private var currentConfig: MqttBrokerConfig? = null

    @Synchronized
    fun connect(config: MqttBrokerConfig = store.broker()): MqttStatus {
        disconnectInternal()
        currentConfig = config
        if (!config.enabled || config.host.isBlank()) {
            _status.value = MqttStatus(false, "", "MQTT выключен или не настроен")
            return _status.value
        }
        val scheme = if (config.tls) "ssl" else "tcp"
        val uri = "$scheme://${config.host}:${config.port}"
        var newClient: MqttAsyncClient? = null
        return try {
            val created = MqttAsyncClient(
                uri,
                config.clientId.ifBlank { "pai-${System.currentTimeMillis()}" },
                MemoryPersistence()
            )
            newClient = created
            created.setCallback(object : MqttCallbackExtended {
                override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                    _status.value = MqttStatus(true, uri)
                    subscribeStates(created)
                }

                override fun connectionLost(cause: Throwable?) {
                    _status.value = MqttStatus(
                        false,
                        uri,
                        cause?.message ?: "MQTT connection lost"
                    )
                }

                override fun messageArrived(topic: String?, message: MqttMessage?) {
                    if (topic != null && message != null) {
                        states[topic] = String(message.payload, Charsets.UTF_8)
                    }
                }

                override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
            })
            val options = MqttConnectOptions().apply {
                isAutomaticReconnect = true
                isCleanSession = true
                connectionTimeout = 10
                keepAliveInterval = 30
                if (config.username.isNotBlank()) userName = config.username
                val password = store.password(config)
                if (password.isNotBlank()) this.password = password.toCharArray()
            }
            created.connect(options).waitForCompletion(10_000)
            client = created
            _status.value = MqttStatus(true, uri)
            subscribeStates(created)
            _status.value
        } catch (e: Exception) {
            runCatching { newClient?.close() }
            client = null
            _status.value = MqttStatus(false, uri, e.message ?: "MQTT connect failed")
            _status.value
        }
    }

    @Synchronized
    fun disconnect() {
        disconnectInternal()
        _status.value = MqttStatus(false, "", null)
    }

    @Synchronized
    fun ensureConnected(): MqttStatus {
        val config = currentConfig ?: store.broker()
        val active = client
        if (active != null && active.isConnected) return _status.value
        return connect(config)
    }

    @Synchronized
    fun reloadSubscriptions() {
        client?.takeIf { it.isConnected }?.let { subscribeStates(it) }
    }

    fun state(topic: String): String? = states[topic]

    @Synchronized
    fun publish(
        topic: String,
        payload: String,
        qos: Int = 0,
        retain: Boolean = false
    ): Result<Unit> {
        if (topic.isBlank()) return Result.failure(IllegalArgumentException("Пустой MQTT-топик"))
        val status = ensureConnected()
        if (!status.connected) {
            return Result.failure(IllegalStateException(status.lastError ?: "MQTT не подключён"))
        }
        return try {
            val message = MqttMessage(payload.toByteArray(Charsets.UTF_8)).apply {
                this.qos = qos.coerceIn(0, 2)
                isRetained = retain
            }
            client?.publish(topic, message)?.waitForCompletion(5_000)
                ?: return Result.failure(IllegalStateException("MQTT-клиент не создан"))
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun subscribeStates(active: MqttAsyncClient) {
        val bindings = runCatching { store.bindings() }.getOrDefault(emptyList())
        val topics = bindings.mapNotNull { it.stateTopic.takeIf(String::isNotBlank) }.distinct()
        if (topics.isEmpty()) return
        runCatching {
            val qos = IntArray(topics.size) { index ->
                bindings.firstOrNull { it.stateTopic == topics[index] }?.qos ?: 0
            }
            active.subscribe(topics.toTypedArray(), qos).waitForCompletion(5_000)
        }.onFailure {
            _status.value = _status.value.copy(lastError = "MQTT subscribe: ${it.message}")
        }
    }

    private fun disconnectInternal() {
        val active = client
        client = null
        if (active != null) {
            runCatching {
                if (active.isConnected) active.disconnect().waitForCompletion(3_000)
            }
            runCatching { active.close() }
        }
    }
}
