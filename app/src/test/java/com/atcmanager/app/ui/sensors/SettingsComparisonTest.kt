package com.atcmanager.app.ui.sensors

import com.atcmanager.app.settings.ComfortLimits
import com.atcmanager.app.settings.DeviceCalibration
import com.atcmanager.app.settings.DeviceConfig
import com.atcmanager.app.settings.SettingsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsComparisonTest {
    private val config = DeviceConfig(listOf<Byte>(3, 16, 0, 6, 40, 4, 60, 49, 49, 5, 60), 0x59)
    private fun snapshot(config: DeviceConfig, comfort: ComfortLimits = ComfortLimits(21.0, 26.0, 30.0, 60.0)) = SettingsSnapshot(
        0, "", config.version, config.bytes.joinToString("") { "%02x".format(it) }, comfort, DeviceCalibration(175.0, 125.0, -45.0, -6.0)
    )

    @Test
    fun `only settings that differ are listed, the most common value first`() {
        val settings = mapOf("A" to snapshot(config.withAdvertisingType(1)), "B" to snapshot(config), "C" to snapshot(config))
        val difference = SettingsComparison.differences(settings).single()
        assertEquals(SettingDifference("Broadcast format", listOf("BTHome" to listOf("B", "C"), "pvvx" to listOf("A"))), difference)
        assertTrue(SettingsComparison.mostCommon(settings) in listOf("B", "C"))
        assertTrue(SettingsComparison.differences(settings - "A").isEmpty())
    }

    @Test
    fun `what copying does not change is no difference`() {
        val other = snapshot(config.withEncryptedBeacon(true).withConnectLatencyMs(20).withLowPowerMeasurements(!config.lowPowerMeasurements))
        assertFalse(SettingsComparison.deviates(other, snapshot(config)))
        assertTrue(SettingsComparison.deviates(snapshot(config.withShowClockOnScreen(true)), snapshot(config)))
        assertTrue(SettingsComparison.deviates(snapshot(config, ComfortLimits(20.0, 26.0, 30.0, 60.0)), snapshot(config)))
    }
}
