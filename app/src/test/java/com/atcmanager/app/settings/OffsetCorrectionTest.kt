package com.atcmanager.app.settings

import com.atcmanager.app.ble.advertising.ParsedReading
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OffsetCorrectionTest {
    private var calibration = DeviceConfigClient.buildSetCalibrationRequest(175.0, 125.0, -45.0, -6.0)
    private val kept = mutableListOf<SettingsSnapshot>()
    private var loseAnswer = false

    private fun apply(correction: OffsetCorrection) = runBlocking {
        correction.apply(
            { byteArrayOf(0x55, 0x59) + ByteArray(11) },
            { request ->
                if (request[0].toInt() == 0x20) DeviceCommands.setComfort(ComfortLimits(21.0, 26.0, 30.0, 60.0))
                else {
                    if (request.size > 1) {
                        calibration = request
                        if (loseAnswer) { loseAnswer = false; error("disconnected") }
                    }
                    calibration
                }
            },
            { kept += it }
        )
    }

    @Test
    fun `offsets shift by the difference with the reference`() {
        apply(OffsetCorrection(Measured(20.0, 50.0), Measured(20.55, 48.5)))
        assertEquals(DeviceCalibration(175.0, 125.0, -44.45, -7.5), DeviceConfigClient.parseCalibrationResponse(calibration))
        assertEquals(-45.0, kept.single().calibration.tempZ, 0.0)
    }

    @Test
    fun `trying again after a lost answer does not correct twice`() {
        val correction = OffsetCorrection(Measured(20.0, 50.0), Measured(20.5, 50.0))
        loseAnswer = true
        assertThrows(IllegalStateException::class.java) { apply(correction) }
        apply(correction)
        assertEquals(-44.5, DeviceConfigClient.parseCalibrationResponse(calibration).tempZ, 0.0)
        assertEquals(1, kept.size)
    }

    @Test
    fun `sensors that don't lie together are not comparable`() {
        assertTrue(Measured(20.0, 50.0).isComparableTo(Measured(22.9, 60.0)))
        assertFalse(Measured(20.0, 50.0).isComparableTo(Measured(23.1, 50.0)))
        assertFalse(Measured(20.0, 50.0).isComparableTo(Measured(20.0, 66.0)))
    }

    @Test
    fun `average needs enough readings of both values`() {
        fun packet(vararg fields: Pair<Int, Number>) = ParsedReading.Bthome(mapOf(*fields), encrypted = false)
        val readings = listOf(packet(2 to 20.0, 3 to 50.0), packet(2 to 21.0, 3 to 51.0), packet(1 to 90))
        assertNull(Measured.average(readings))
        assertEquals(Measured(21.0, 52.0), Measured.average(readings + packet(2 to 22.0, 3 to 55.0)))
        assertNull(Measured.average(List(5) { ParsedReading.Bthome(emptyMap(), encrypted = true) }))
    }
}
