package com.pai.android.agent.skills.home.mqtt

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.skills.home.device.MqttController
import com.pai.android.agent.skills.home.security.SecretCipher
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Проверяет Paho-клиент против минимального локального MQTT 3.1.1 брокера:
 * CONNECT/CONNACK, SUBSCRIBE/SUBACK, PUBLISH и доставка state-топика.
 */
@RunWith(AndroidJUnit4::class)
class MqttClientManagerInstrumentedTest {

    @Test
    fun connectsSubscribesAndPublishes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("mqtt_home", Context.MODE_PRIVATE)
            .edit().clear().commit()
        val store = MqttConfigStore(context, SecretCipher())

        val broker = FakeMqttBroker()
        val manager = MqttClientManager(store)
        val binding = MqttDeviceBinding(
            deviceIp = "192.168.1.42",
            commandTopic = "home/lamp/set",
            stateTopic = "home/lamp/state",
            brightnessTopic = "home/lamp/brightness"
        )
        try {
            store.saveBinding(binding)
            val config = store.saveBroker(
                enabled = true,
                host = "127.0.0.1",
                port = broker.port,
                tls = false,
                username = "",
                password = "",
                clientId = "pai-mqtt-test"
            )

            val status = manager.connect(config)
            assertTrue("lastError=${status.lastError}", status.connected)
            assertTrue(
                "broker did not receive SUBSCRIBE",
                broker.awaitSubscription("home/lamp/state", 5_000)
            )

            val controller = MqttController(store, manager)
            assertTrue(
                kotlinx.coroutines.runBlocking {
                    controller.turnOn(binding.deviceIp, 0)
                }.success
            )
            assertEquals("home/lamp/set=ON", broker.awaitPublish(5_000))

            assertTrue(
                kotlinx.coroutines.runBlocking {
                    controller.turnOff(binding.deviceIp, 0)
                }.success
            )
            assertEquals("home/lamp/set=OFF", broker.awaitPublish(5_000))

            assertTrue(
                kotlinx.coroutines.runBlocking {
                    controller.setBrightness(binding.deviceIp, 0, 42)
                }.success
            )
            assertEquals(
                """home/lamp/brightness={"brightness":42}""",
                broker.awaitPublish(5_000)
            )

            val stateJson = """{"state":"ON","brightness":128}"""
            broker.publish("home/lamp/state", stateJson)
            val rawState = awaitState(manager, "home/lamp/state", 5_000)
            assertEquals(stateJson, rawState)

            val parsed = awaitDeviceState(controller, binding.deviceIp, 5_000)
            assertEquals(true, parsed?.power)
            assertEquals(50, parsed?.brightness)
        } finally {
            manager.disconnect()
            broker.close()
        }
    }

    private fun awaitState(
        manager: MqttClientManager,
        topic: String,
        timeoutMs: Long
    ): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            manager.state(topic)?.let { return it }
            Thread.sleep(50)
        }
        return null
    }

    private fun awaitDeviceState(
        controller: MqttController,
        ip: String,
        timeoutMs: Long
    ): com.pai.android.agent.skills.home.identity.DeviceState? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val state = kotlinx.coroutines.runBlocking { controller.readState(ip, 0) }
            if (state != null) return state
            Thread.sleep(50)
        }
        return null
    }
}

/**
 * Минимальный MQTT 3.1.1 брокер для теста: только CONNECT, SUBSCRIBE,
 * PUBLISH QoS 0, PINGREQ и DISCONNECT.
 */
private class FakeMqttBroker {
    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = server.localPort

    private val subscriptions = CopyOnWriteArraySet<String>()
    private val published = LinkedBlockingQueue<String>()
    private val sendLock = Any()

    @Volatile
    private var client: Socket? = null
    @Volatile
    private var output: OutputStream? = null

    init {
        thread(name = "fake-mqtt-broker", isDaemon = true) {
            try {
                val socket = server.accept()
                client = socket
                output = socket.getOutputStream()
                handle(socket)
            } catch (_: Exception) {
                // close() закрывает сервер и прерывает accept.
            }
        }
    }

    fun awaitSubscription(topic: String, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (topic in subscriptions) return true
            Thread.sleep(50)
        }
        return false
    }

    fun awaitPublish(timeoutMs: Long): String? =
        published.poll(timeoutMs, TimeUnit.MILLISECONDS)

    fun publish(topic: String, payload: String) {
        val topicBytes = topic.toByteArray(Charsets.UTF_8)
        val payloadBytes = payload.toByteArray(Charsets.UTF_8)
        val body = ByteArray(2 + topicBytes.size + payloadBytes.size)
        body[0] = (topicBytes.size ushr 8).toByte()
        body[1] = topicBytes.size.toByte()
        topicBytes.copyInto(body, 2)
        payloadBytes.copyInto(body, 2 + topicBytes.size)
        sendPacket(0x30, body)
    }

    fun close() {
        runCatching { client?.close() }
        runCatching { server.close() }
    }

    private fun handle(socket: Socket) {
        val input = DataInputStream(socket.getInputStream())
        while (true) {
            val header = input.read()
            if (header < 0) return
            val type = header ushr 4
            val body = readFully(input, readRemainingLength(input))
            when (type) {
                1 -> sendPacket(0x20, byteArrayOf(0, 0)) // CONNACK accepted
                3 -> handlePublish(body)
                8 -> handleSubscribe(body)
                12 -> sendPacket(0xD0, ByteArray(0)) // PINGRESP
                14 -> return // DISCONNECT
            }
        }
    }

    private fun handleSubscribe(body: ByteArray) {
        val packetId = ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF)
        val granted = mutableListOf<Byte>()
        var position = 2
        while (position + 2 <= body.size) {
            val length = ((body[position].toInt() and 0xFF) shl 8) or
                (body[position + 1].toInt() and 0xFF)
            position += 2
            if (position + length > body.size) break
            subscriptions.add(String(body, position, length, Charsets.UTF_8))
            granted.add(0)
            position += length + 1 // topic filter + requested QoS byte
        }
        val response = ByteArray(2 + granted.size)
        response[0] = (packetId ushr 8).toByte()
        response[1] = packetId.toByte()
        granted.forEachIndexed { index, qos -> response[2 + index] = qos }
        sendPacket(0x90, response)
    }

    private fun handlePublish(body: ByteArray) {
        if (body.size < 2) return
        val length = ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF)
        if (body.size < 2 + length) return
        val topic = String(body, 2, length, Charsets.UTF_8)
        val payload = String(body, 2 + length, body.size - 2 - length, Charsets.UTF_8)
        published.offer("$topic=$payload")
    }

    private fun sendPacket(header: Int, body: ByteArray) {
        val remaining = encodeRemainingLength(body.size)
        synchronized(sendLock) {
            val stream = output ?: return
            stream.write(header)
            stream.write(remaining)
            stream.write(body)
            stream.flush()
        }
    }

    private fun readRemainingLength(input: DataInputStream): Int {
        var multiplier = 1
        var value = 0
        while (true) {
            val encoded = input.read()
            if (encoded < 0) return value
            value += (encoded and 0x7F) * multiplier
            if (encoded and 0x80 == 0) return value
            multiplier *= 128
        }
    }

    private fun readFully(input: DataInputStream, length: Int): ByteArray {
        val bytes = ByteArray(length)
        input.readFully(bytes)
        return bytes
    }

    private fun encodeRemainingLength(length: Int): ByteArray {
        var value = length
        val bytes = mutableListOf<Byte>()
        do {
            var encoded = value % 128
            value /= 128
            if (value > 0) encoded = encoded or 0x80
            bytes.add(encoded.toByte())
        } while (value > 0)
        return bytes.toByteArray()
    }
}
