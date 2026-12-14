package com.pai.android.agent.skills.home.mqtt

import java.util.UUID

data class MqttBrokerConfig(
    val enabled: Boolean = false,
    val host: String = "",
    val port: Int = 1883,
    val tls: Boolean = false,
    val username: String = "",
    val passwordEncrypted: String = "",
    val clientId: String = ""
) {
    val hasCredentials: Boolean get() = username.isNotBlank() || passwordEncrypted.isNotBlank()
}

data class MqttDeviceBinding(
    val id: String = UUID.randomUUID().toString(),
    val deviceIp: String = "",
    val deviceName: String = "",
    val commandTopic: String = "",
    val stateTopic: String = "",
    val onPayload: String = "ON",
    val offPayload: String = "OFF",
    val brightnessTopic: String = "",
    val brightnessPayload: String = """{"brightness":{value}}""",
    val qos: Int = 0,
    val retain: Boolean = false
)

data class MqttStatus(
    val connected: Boolean = false,
    val broker: String = "",
    val lastError: String? = null
)
