package com.pai.android.agent.skills.home.device

import com.pai.android.agent.skills.home.identity.DeviceState
import com.pai.android.agent.skills.home.mqtt.MqttClientManager
import com.pai.android.agent.skills.home.mqtt.MqttCommandCodec
import com.pai.android.agent.skills.home.mqtt.MqttConfigStore
import com.pai.android.agent.skills.home.mqtt.MqttDeviceBinding
import com.pai.android.agent.skills.home.mqtt.MqttStateParser
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * MQTT-контроллер. Команды публикуются в топики, привязанные к IP
 * устройства в настройках MQTT.
 */
@Singleton
class MqttController @Inject constructor(
    private val store: MqttConfigStore,
    private val client: MqttClientManager
) : StatefulController {

    override val protocol: String = "MQTT"

    /** Есть ли явная привязка MQTT для этого IP. */
    fun hasBinding(ip: String): Boolean =
        store.bindingForIp(ip)?.commandTopic?.isNotBlank() == true

    override suspend fun turnOn(ip: String, port: Int): ControlResult =
        publishFor(ip) { it.commandTopic to it.onPayload }

    override suspend fun turnOff(ip: String, port: Int): ControlResult =
        publishFor(ip) { it.commandTopic to it.offPayload }

    override suspend fun setBrightness(ip: String, port: Int, level: Int): ControlResult =
        publishFor(ip) { binding ->
            val topic = binding.brightnessTopic.ifBlank { binding.commandTopic }
            topic to MqttCommandCodec.brightnessPayload(binding.brightnessPayload, level)
        }

    override suspend fun setColorTemp(ip: String, port: Int, temp: Int): ControlResult =
        customCommand(ip, port, "color_temp", mapOf("value" to temp))

    override suspend fun setRGB(ip: String, port: Int, r: Int, g: Int, b: Int): ControlResult =
        customCommand(ip, port, "rgb", mapOf("r" to r, "g" to g, "b" to b))

    override suspend fun ping(ip: String, port: Int): Boolean {
        val binding = store.bindingForIp(ip) ?: return false
        return binding.commandTopic.isNotBlank() && client.ensureConnected().connected
    }

    override suspend fun readState(ip: String, port: Int): DeviceState? =
        withContext(Dispatchers.IO) {
            val binding = store.bindingForIp(ip) ?: return@withContext null
            if (binding.stateTopic.isBlank()) return@withContext null
            if (!client.ensureConnected().connected) return@withContext null
            MqttStateParser.parse(client.state(binding.stateTopic), binding)
        }

    override suspend fun customCommand(
        ip: String,
        port: Int,
        command: String,
        params: Map<String, Any>
    ): ControlResult = withContext(Dispatchers.IO) {
        val binding = store.bindingForIp(ip)
            ?: return@withContext ControlResult(
                success = false,
                error = "Нет MQTT-привязки для IP $ip"
            )
        val payload = params["payload"]?.toString()?.takeIf { it.isNotBlank() }
            ?: return@withContext ControlResult(
                success = false,
                error = "MQTT: поддерживаются включение, выключение и яркость"
            )
        val result = client.publish(
            topic = binding.commandTopic,
            payload = payload,
            qos = binding.qos,
            retain = binding.retain
        )
        result.fold(
            onSuccess = {
                ControlResult(true, "MQTT: $command → ${binding.commandTopic}")
            },
            onFailure = { error ->
                ControlResult(false, error = error.message ?: "MQTT publish failed")
            }
        )
    }

    private suspend fun publishFor(
        ip: String,
        payloadFor: (MqttDeviceBinding) -> Pair<String, String>
    ): ControlResult = withContext(Dispatchers.IO) {
        val binding = store.bindingForIp(ip)
            ?: return@withContext ControlResult(
                success = false,
                error = "Нет MQTT-привязки для IP $ip"
            )
        val (topic, payload) = payloadFor(binding)
        if (topic.isBlank()) {
            return@withContext ControlResult(
                success = false,
                error = "В MQTT-привязке не задан command topic"
            )
        }
        client.publish(topic, payload, binding.qos, binding.retain).fold(
            onSuccess = { ControlResult(true, "MQTT: $topic ← $payload") },
            onFailure = { ControlResult(false, error = it.message ?: "MQTT publish failed") }
        )
    }
}
