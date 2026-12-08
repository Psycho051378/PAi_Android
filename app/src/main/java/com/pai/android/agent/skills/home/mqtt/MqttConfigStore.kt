package com.pai.android.agent.skills.home.mqtt

import android.content.Context
import com.google.gson.Gson
import com.pai.android.agent.skills.home.security.SecretCipher
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MqttConfigStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cipher: SecretCipher
) {
    companion object {
        private const val PREFS = "mqtt_home"
        private const val KEY_BROKER = "broker"
        private const val KEY_BINDINGS = "bindings"
    }

    private data class Snapshot(
        val broker: MqttBrokerConfig? = null,
        val bindings: List<MqttDeviceBinding>? = null
    )

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val gson = Gson()
    @Volatile
    private var cache: Snapshot? = null

    @Synchronized
    fun broker(): MqttBrokerConfig = load().broker ?: MqttBrokerConfig()

    @Synchronized
    fun password(config: MqttBrokerConfig): String =
        cipher.decrypt(config.passwordEncrypted)

    @Synchronized
    fun saveBroker(
        enabled: Boolean,
        host: String,
        port: Int,
        tls: Boolean,
        username: String,
        password: String?,
        clientId: String
    ): MqttBrokerConfig {
        val existing = broker()
        val encrypted = when {
            password == null -> existing.passwordEncrypted
            password.isBlank() -> ""
            else -> cipher.encrypt(password)
                ?: throw IllegalArgumentException("Не удалось зашифровать MQTT-пароль")
        }
        val cleanHost = MqttCommandCodec.normalizeHost(host)
        val config = MqttBrokerConfig(
            enabled = enabled,
            host = cleanHost,
            port = port.coerceIn(1, 65535),
            tls = tls,
            username = username.trim(),
            passwordEncrypted = encrypted,
            clientId = clientId.trim().ifBlank {
                existing.clientId.ifBlank { "pai-${UUID.randomUUID().toString().take(12)}" }
            }
        )
        persist(load().copy(broker = config))
        return config
    }

    @Synchronized
    fun bindings(): List<MqttDeviceBinding> = load().bindings.orEmpty()

    @Synchronized
    fun bindingForIp(ip: String): MqttDeviceBinding? =
        bindings().firstOrNull { it.deviceIp.trim() == ip.trim() }

    @Synchronized
    fun saveBinding(binding: MqttDeviceBinding): MqttDeviceBinding {
        val clean = binding.copy(
            deviceIp = binding.deviceIp.trim(),
            deviceName = binding.deviceName.trim(),
            commandTopic = binding.commandTopic.trim(),
            stateTopic = binding.stateTopic.trim(),
            brightnessTopic = binding.brightnessTopic.trim()
        )
        val next = bindings().filterNot { it.id == clean.id } + clean
        persist(load().copy(bindings = next))
        return clean
    }

    @Synchronized
    fun deleteBinding(id: String) {
        persist(load().copy(bindings = bindings().filterNot { it.id == id }))
    }

    private fun load(): Snapshot {
        cache?.let { return it }
        val rawBroker = prefs.getString(KEY_BROKER, null)
        val rawBindings = prefs.getString(KEY_BINDINGS, null)
        val broker = rawBroker?.let {
            runCatching { gson.fromJson(it, MqttBrokerConfig::class.java) }.getOrNull()
        }
        val bindings = rawBindings?.let {
            runCatching {
                gson.fromJson(it, Array<MqttDeviceBinding>::class.java)?.toList()
            }.getOrDefault(emptyList())
        }.orEmpty()
        val snapshot = Snapshot(broker, bindings)
        cache = snapshot
        return snapshot
    }

    private fun persist(snapshot: Snapshot) {
        cache = snapshot
        prefs.edit()
            .putString(KEY_BROKER, gson.toJson(snapshot.broker ?: MqttBrokerConfig()))
            .putString(KEY_BINDINGS, gson.toJson(snapshot.bindings.orEmpty()))
            .apply()
    }
}
