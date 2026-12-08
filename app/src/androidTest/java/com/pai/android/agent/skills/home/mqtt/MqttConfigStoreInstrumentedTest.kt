package com.pai.android.agent.skills.home.mqtt

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.skills.home.security.SecretCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MqttConfigStoreInstrumentedTest {

    @Test
    fun brokerIsNormalizedAndPasswordEncrypted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("mqtt_home", Context.MODE_PRIVATE)
            .edit().clear().commit()
        val store = MqttConfigStore(context, SecretCipher())

        val config = store.saveBroker(
            enabled = true,
            host = " tcp://broker.local/ ",
            port = 1883,
            tls = false,
            username = "pai",
            password = "super-secret",
            clientId = "pai-test"
        )

        assertEquals("broker.local", config.host)
        assertEquals("pai-test", config.clientId)
        assertEquals("super-secret", store.password(config))
        assertTrue(config.passwordEncrypted.isNotBlank())
        assertFalse(config.passwordEncrypted.contains("super-secret"))

        val reloaded = MqttConfigStore(context, SecretCipher())
        assertEquals("broker.local", reloaded.broker().host)
        assertEquals("super-secret", reloaded.password(reloaded.broker()))
    }

    @Test
    fun bindingsPersistAndResolveByIp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("mqtt_home", Context.MODE_PRIVATE)
            .edit().clear().commit()
        val store = MqttConfigStore(context, SecretCipher())

        val binding = store.saveBinding(
            MqttDeviceBinding(
                deviceIp = " 192.168.1.42 ",
                deviceName = " Лампа ",
                commandTopic = " home/lamp/set ",
                stateTopic = "home/lamp/state",
                brightnessTopic = "home/lamp/brightness"
            )
        )

        assertEquals("192.168.1.42", binding.deviceIp)
        assertEquals("Лампа", binding.deviceName)
        assertEquals("home/lamp/set", binding.commandTopic)
        assertNotNull(store.bindingForIp("192.168.1.42"))

        val reloaded = MqttConfigStore(context, SecretCipher())
        assertEquals(1, reloaded.bindings().size)
        assertEquals("home/lamp/state", reloaded.bindingForIp("192.168.1.42")?.stateTopic)

        reloaded.deleteBinding(binding.id)
        assertTrue(reloaded.bindings().isEmpty())
    }
}
