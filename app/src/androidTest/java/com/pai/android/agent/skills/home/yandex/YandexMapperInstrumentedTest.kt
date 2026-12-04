package com.pai.android.agent.skills.home.yandex

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.skills.home.device.CapabilityType
import com.pai.android.data.model.DeviceProtocol
import com.pai.android.data.model.DeviceType
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class YandexMapperInstrumentedTest {

    private fun sample(): JSONObject = JSONObject(
        """
        {
          "rooms": [{"id":"r1","name":"Living room"}],
          "devices": [
            {
              "id": "d1",
              "name": "Lamp",
              "type": "devices.types.light",
              "room": "Living room",
              "capabilities": [
                {"type":"devices.capabilities.on_off","state":{"instance":"on","value":true}},
                {"type":"devices.capabilities.range","parameters":{"instance":"brightness","range":{"min":1,"max":100}},"state":{"instance":"brightness","value":70}},
                {"type":"devices.capabilities.color_setting","parameters":{"color_model":"rgb"},"state":{"instance":"rgb","value":16711680}}
              ],
              "properties": [],
              "device_info": {"manufacturer":"Test","model":"Lamp"}
            }
          ],
          "scenarios": [{"id":"s1","name":"Morning","is_active":true}],
          "groups": []
        }
        """.trimIndent()
    )

    @Test
    fun parsesDevicesRoomsAndScenarios() {
        val snapshot = YandexDeviceMapper.parseUserInfo(sample())
        assertEquals(1, snapshot.devices.size)
        assertEquals(1, snapshot.scenarios.size)
        assertEquals("Living room", snapshot.rooms["r1"])
    }

    @Test
    fun mapsDeviceAndBuildsDynamicCapabilities() {
        val snapshot = YandexDeviceMapper.parseUserInfo(sample())
        val device = YandexDeviceMapper.toDevice(snapshot.devices[0], "net-yandex", null, 1L)

        assertEquals(DeviceProtocol.YANDEX.name, device.protocol)
        assertEquals(DeviceType.LIGHT.name, device.deviceType)
        assertEquals("yandex:device:d1", device.mac)
        assertEquals("yandex:device:d1", device.ip)
        assertEquals(YandexDeviceMapper.KIND_DEVICE, YandexDeviceMapper.kindOf(device))
        assertEquals("d1", JSONObject(device.deviceConfig).optString("yandex_device_id"))

        val caps = YandexCapabilityMapper.forDevice(device)
        assertTrue(caps.any { it.type == CapabilityType.POWER })
        assertTrue(caps.any { it.type == CapabilityType.BRIGHTNESS })
        assertTrue(caps.any { it.type == CapabilityType.RGB })
        assertTrue(YandexCapabilityMapper.supportsAction(device, "set_brightness"))
        assertTrue(YandexCapabilityMapper.supportsAction(device, "turn_on"))
    }

    @Test
    fun mapsScenarioAsLaunchablePseudoDevice() {
        val snapshot = YandexDeviceMapper.parseUserInfo(sample())
        val scenario = YandexDeviceMapper.toScenario(snapshot.scenarios[0], "net-yandex", null, 1L)

        assertEquals("yandex:scenario:s1", scenario.mac)
        assertEquals(DeviceType.OTHER.name, scenario.deviceType)
        assertEquals("scenario", JSONArray(scenario.capabilities).optString(0))
        assertTrue(YandexCapabilityMapper.supportsAction(scenario, "run_scenario"))
    }
}
