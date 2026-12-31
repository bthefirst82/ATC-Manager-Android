package com.atcmanager.app.ui.devices

import com.atcmanager.app.registry.DeviceEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceSortTest {
    private fun device(mac: String, name: String?, battery: Int?) =
        DeviceEntity(mac, name ?: mac, "ATC_$mac", null, null, null, null, null, battery, "flashed", 0)

    private val devices = listOf(device("1", "zolder", 90), device("2", null, null), device("3", "Badkamer", 18), device("4", "Zolder", 18))
    private fun order(sort: DeviceSort) = sort.sort(devices).joinToString("") { it.mac }

    @Test
    fun `sorts by name, battery and address`() {
        assertEquals("2314", order(DeviceSort.NAME))
        assertEquals("3412", order(DeviceSort.BATTERY)) // unknown last
        assertEquals("1234", order(DeviceSort.ADDRESS))
        val signals = mapOf("1" to -80, "4" to -40, "3" to -60)
        assertEquals("4312", DeviceSort.SIGNAL.sort(devices, signals).joinToString("") { it.mac }) // unknown last
    }
}
