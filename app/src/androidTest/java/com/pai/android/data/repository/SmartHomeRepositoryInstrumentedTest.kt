package com.pai.android.data.repository

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.data.local.AppDatabase
import com.pai.android.data.model.SmartHomeDevice
import com.pai.android.data.model.SmartHomeNetwork
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SmartHomeRepositoryInstrumentedTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: SmartHomeRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java
        ).allowMainThreadQueries().build()
        repository = SmartHomeRepository(db.smartHomeDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun groupRenameAndScanPreserveMemory() = runBlocking {
        repository.saveNetwork(SmartHomeNetwork(id = "n1", ssid = "home", gatewayIp = "192.168.0.1"))
        val device = SmartHomeDevice(
            id = "d1",
            networkId = "n1",
            mac = "AA:BB:CC:DD:EE:01",
            ip = "192.168.0.10",
            displayName = "Лампа 1",
            deviceType = "LIGHT",
            protocol = "WIZ"
        )
        repository.saveDiscovered(listOf(device))

        repository.setDeviceGroup("d1", "Кухня")
        assertEquals("Кухня", repository.deviceGroup(repository.getDeviceById("d1")!!))

        repository.renameDevice("d1", "Свет на кухне")
        val renamed = repository.getDeviceById("d1")!!
        assertEquals("Свет на кухне", renamed.displayName)

        // Повторный скан не должен стирать имя и группу.
        repository.updateFromScan(
            "n1",
            listOf(
                device.copy(
                    displayName = "Лампа 1",
                    deviceConfig = "{}"
                )
            )
        )
        val afterScan = repository.getDeviceById("d1")!!
        assertEquals("Свет на кухне", afterScan.displayName)
        assertEquals("Кухня", repository.deviceGroup(afterScan))

        repository.deleteDevice("d1")
        assertNull(repository.getDeviceById("d1"))
    }

    @Test
    fun emptyScanKeepsDevices() = runBlocking {
        repository.saveNetwork(SmartHomeNetwork(id = "n1", ssid = "home"))
        repository.saveDiscovered(
            listOf(
                SmartHomeDevice(
                    id = "d1",
                    networkId = "n1",
                    mac = "AA:BB:CC:DD:EE:02",
                    ip = "192.168.0.11",
                    displayName = "Пылесос 1",
                    deviceType = "VACUUM",
                    protocol = "MIIO"
                )
            )
        )
        repository.updateFromScan("n1", emptyList())
        val device = repository.getDeviceById("d1")
        assertNotNull(device)
        assertEquals("Пылесос 1", device!!.displayName)
    }
}
