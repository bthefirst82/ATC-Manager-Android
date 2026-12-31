package com.atcmanager.app.ota

import org.junit.Assert.assertEquals
import org.junit.Test

class RunningFirmwareTest {
    @Test
    fun `tells the firmwares apart by the settings characteristic`() {
        assertEquals(RunningFirmware.STOCK, RunningFirmware.fromProperties(null))
        assertEquals(RunningFirmware.ATC1441, RunningFirmware.fromProperties(20)) // seen on real sensors
        assertEquals(RunningFirmware.PVVX, RunningFirmware.fromProperties(22))
    }
}
