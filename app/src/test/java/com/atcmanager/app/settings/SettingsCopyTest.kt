package com.atcmanager.app.settings

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCopyTest {
    private val comfort = ComfortLimits(20.0, 24.5, 35.0, 60.0)
    private fun config(vararg bytes: Int, version: Int = 0x59) = DeviceConfig(bytes.map { it.toByte() }, version)

    private val source = config(0x27, 0x79, 0x05, 10, 40, 4, 191, 49, 49, 0, 60) // encrypted, long range
    private val target = config(0x03, 0x10, 0xA0, 6, 80, 8, 180, 99, 20, 5, 0)

    /** Behaves like the firmware: stores what it gets and answers with what it stored. */
    private class FakeSensor(var config: DeviceConfig, val adjust: (DeviceConfig) -> DeviceConfig = { it }) {
        val factoryComfort = DeviceCommands.setComfort(ComfortLimits(21.0, 26.0, 30.0, 60.0))
        var comfort = factoryComfort
        var calibration = DeviceConfigClient.buildSetCalibrationRequest(17500.0, 10000.0, -45.0, 0.0)
        fun answer() = byteArrayOf(0x55, config.version.toByte()) + config.bytes.toByteArray()
        fun command(request: ByteArray): ByteArray = when (request[0].toInt()) {
            0x55 -> { config = adjust(config.copy(bytes = request.drop(1))); answer() }
            0x20 -> { if (request.size > 1) comfort = request; comfort }
            0x25 -> { if (request.size > 1) calibration = request; calibration }
            else -> error("unexpected command")
        }
    }

    private val kept = mutableListOf<SettingsSnapshot>()

    private fun copy(sensor: FakeSensor) = runBlocking { SettingsCopy.apply(source, comfort, { sensor.answer() }, { sensor.command(it) }, { kept += it }) }

    @Test
    fun `shared settings are copied and what belongs to the sensor stays`() {
        val sensor = FakeSensor(target)
        copy(sensor)
        val result = sensor.config
        assertEquals(source.advertisingIntervalRaw, result.advertisingIntervalRaw)
        assertEquals(source.rfTxPowerRaw, result.rfTxPowerRaw)
        assertEquals(source.averagingMeasurements, result.averagingMeasurements)
        assertEquals(source.advertisingDelayRaw, result.advertisingDelayRaw)
        assertTrue(result.showBatterySymbol)
        assertEquals(target.hwVersion, result.hwVersion)
        assertFalse(result.encryptedBeacon)
        assertFalse(result.longRangeEnabled)
        assertEquals(0xA0.toByte(), (result.bytes[2].toInt() and 0xF0).toByte())
        assertEquals(comfort, DeviceCommands.parseComfort(sensor.comfort))
    }

    @Test
    fun `a low battery sensor may shorten its response time`() = copy(FakeSensor(target) { it.withConnectLatencyMs(20) })

    @Test
    fun `other differences are reported`() {
        assertThrows(IllegalStateException::class.java) { copy(FakeSensor(target) { it.withRfTxPowerRaw(130) }) }
    }

    @Test
    fun `another firmware version is left alone`() {
        val sensor = FakeSensor(target.copy(version = 0x47))
        assertThrows(SettingsCopy.NotSuitableException::class.java) { copy(sensor) }
        assertEquals(target.bytes, sensor.config.bytes)
        assertEquals(sensor.factoryComfort, sensor.comfort)
        assertTrue(kept.isEmpty())
    }

    @Test
    fun `copying can be undone, and the undo too`() {
        val sensor = FakeSensor(target)
        val comfortBefore = sensor.comfort
        copy(sensor)
        val copied = sensor.config
        sensor.calibration = DeviceConfigClient.buildSetCalibrationRequest(17500.0, 10000.0, -44.5, 2.0)
        runBlocking { SettingsCopy.restore(kept.single(), { sensor.answer() }, { sensor.command(it) }, { kept += it }) }
        assertEquals(target, sensor.config)
        assertEquals(comfortBefore.toList(), sensor.comfort.toList())
        assertEquals(-45.0, DeviceConfigClient.parseCalibrationResponse(sensor.calibration).tempZ, 0.0)
        assertEquals(copied, kept.last().toConfig())
    }
}
