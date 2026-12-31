package com.atcmanager.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppOptionsTest {
    @Test
    fun `temperature follows the chosen unit`() {
        assertEquals("%.1f°C".format(21.5), AppOptions().temperature(21.5))
        assertEquals("%.1f°F".format(70.7), AppOptions(fahrenheit = true).temperature(21.5))
        assertEquals("%.1f°F".format(-40.0), AppOptions(fahrenheit = true).temperature(-40.0))
    }

    @Test
    fun `battery warning can be turned off`() {
        assertTrue(AppOptions().isLowBattery(14))
        assertFalse(AppOptions().isLowBattery(15))
        assertFalse(AppOptions().isLowBattery(null))
        assertFalse(AppOptions(lowBatteryPct = 0).isLowBattery(0))
    }
}
