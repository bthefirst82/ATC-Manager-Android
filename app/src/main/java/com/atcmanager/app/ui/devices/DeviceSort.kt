package com.atcmanager.app.ui.devices

import com.atcmanager.app.registry.DeviceEntity

enum class DeviceSort(val label: String) {
    NAME("Name"), BATTERY("Lowest battery"), ADDRESS("Address"), SIGNAL("Signal");

    /** [signals]: dBm per MAC address, higher is stronger. */
    fun sort(devices: List<DeviceEntity>, signals: Map<String, Int> = emptyMap()): List<DeviceEntity> {
        val byName = compareBy<DeviceEntity, String>(String.CASE_INSENSITIVE_ORDER) { it.title }.thenBy { it.mac }
        return when (this) {
            NAME -> devices.sortedWith(byName)
            BATTERY -> devices.sortedWith(compareBy<DeviceEntity> { it.lastBatteryPct ?: Int.MAX_VALUE }.then(byName))
            ADDRESS -> devices.sortedBy { it.mac }
            SIGNAL -> devices.sortedWith(compareByDescending<DeviceEntity> { signals[it.mac] ?: Int.MIN_VALUE }.then(byName))
        }
    }
}
