package com.atcmanager.app.registry

import com.atcmanager.app.firmware.FirmwareCatalog
import com.atcmanager.app.firmware.FirmwareOption
import com.atcmanager.app.firmware.FirmwareSource
import com.atcmanager.app.ble.advertising.ParsedReading
import com.atcmanager.app.ota.DeviceInfo
import com.atcmanager.app.ota.RunningFirmware
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceInfoStorageTest {
    private val stored = mutableMapOf<String, DeviceEntity>()
    private val repository = DeviceRepository(object : DeviceDao {
        override suspend fun upsert(device: DeviceEntity) { stored[device.mac] = device }
        override fun observeAll(): Flow<List<DeviceEntity>> = flowOf(stored.values.toList())
        override suspend fun get(mac: String) = stored[mac]
    })
    private val mac = "A4:C1:38:00:00:01"
    private val pvvx = DeviceInfo("B1.4", "github.com/pvvx", "V5.9", RunningFirmware.PVVX)
    private val stock = DeviceInfo("B1.6", "2.1.1_0159", "0159", RunningFirmware.STOCK)
    private val customReading = ParsedReading.Bthome(mapOf(0x01 to 80), encrypted = false)
    private val stockReading = ParsedReading.XiaomiOriginal(encrypted = false)

    @Test
    fun `info survives new readings and is not read again`() = runBlocking {
        repository.upsertFromReading(mac, customReading, "ATC_000001", now = 1000)
        assertTrue(DeviceRepository.needsInfoRead(stored.getValue(mac), 1000))
        repository.saveDeviceInfo(mac, pvvx, now = 1000)
        repository.upsertFromReading(mac, customReading, "ATC_000001", now = 2000)
        assertEquals(pvvx, repository.getDeviceInfo(mac))
        assertEquals("V5.9", stored.getValue(mac).firmwareVersion)
        assertFalse(DeviceRepository.needsInfoRead(stored.getValue(mac), 2000))
        assertTrue(DeviceRepository.needsInfoRead(stored.getValue(mac), 1000 + 25 * 3_600_000L))
    }

    @Test
    fun `an own name survives new readings and can be removed`() = runBlocking {
        repository.upsertFromReading(mac, customReading, "ATC_000001")
        repository.rename(mac, " Living room ")
        repository.upsertFromReading(mac, customReading, "ATC_000001")
        assertEquals("Living room", stored.getValue(mac).title)
        repository.rename(mac, "  ")
        assertNull(stored.getValue(mac).customName)
        assertEquals("ATC_000001", stored.getValue(mac).title)
    }

    @Test
    fun `a sensor flashed elsewhere is read again`() = runBlocking {
        repository.upsertFromReading(mac, stockReading, "LYWSD03MMC")
        repository.saveDeviceInfo(mac, stock)
        repository.upsertFromReading(mac, stockReading, "LYWSD03MMC")
        assertEquals(stock, repository.getDeviceInfo(mac))
        repository.upsertFromReading(mac, customReading, "ATC_000001")
        assertNull(repository.getDeviceInfo(mac))
        repository.saveDeviceInfo(mac, pvvx)
        assertEquals("already_custom", stored.getValue(mac).stateLabel)
        repository.upsertFromReading(mac, stockReading, "LYWSD03MMC")
        assertNull(repository.getDeviceInfo(mac))
        repository.saveDeviceInfo(mac, stock)
        assertEquals("identified_original", stored.getValue(mac).stateLabel)
    }

    @Test
    fun `an encrypted sensor stays listed without old readings`() = runBlocking {
        repository.upsertFromReading(mac, ParsedReading.Bthome(mapOf(0x01 to 80, 0x02 to 21.5, 0x03 to 69.9), encrypted = false), now = 1000)
        assertEquals(70, stored.getValue(mac).lastHumidityPct)
        repository.upsertFromReading(mac, ParsedReading.Bthome(emptyMap(), encrypted = true), now = 2000)
        assertEquals(2000L, stored.getValue(mac).lastSeenEpochMs)
        assertNull(stored.getValue(mac).lastTemperatureC)
        assertEquals(80, stored.getValue(mac).lastBatteryPct)
    }

    @Test
    fun `only recent pvvx sensors can be updated`() = runBlocking {
        val options = FirmwareCatalog.Options(listOf(FirmwareOption("pvvx v6.0", FirmwareSource.Bundled("x"))))
        repository.upsertFromReading(mac, stockReading)
        repository.saveDeviceInfo(mac, stock)
        assertFalse(options.canUpdate(stored.getValue(mac)))
        repository.saveDeviceInfo(mac, pvvx)
        assertTrue(options.canUpdate(stored.getValue(mac)))
        assertFalse(options.canUpdate(stored.getValue(mac).copy(lastSeenEpochMs = 0)))
    }

    @Test
    fun `an incomplete read does not replace what is known`() = runBlocking {
        repository.upsertFromReading(mac, customReading)
        repository.saveDeviceInfo(mac, pvvx)
        repository.saveDeviceInfo(mac, DeviceInfo(null, null, null, RunningFirmware.STOCK))
        assertEquals(pvvx, repository.getDeviceInfo(mac))
    }

    @Test
    fun `an activated stock sensor stays activated`() = runBlocking {
        repository.upsertFromReading(mac, stockReading)
        repository.updateState(mac, DeviceState.Activated)
        repository.saveDeviceInfo(mac, stock)
        assertEquals("activated", stored.getValue(mac).stateLabel)
    }
}
