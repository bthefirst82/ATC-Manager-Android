package com.atcmanager.app.registry

import com.atcmanager.app.ota.RunningFirmware
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "devices")
data class DeviceEntity(
    @PrimaryKey val mac: String,
    val displayName: String,  // name chosen in this app; equal to [mac] when there is none
    val bleName: String?,     // GAP local name from advertising, e.g. "LYWSD03MMC" or "ATC_xxxxxx"
    val hver: Int?,           // hardware-version index into firmware.json, null until known
    val firmwareVersion: String?,
    val flashedFirmwareLabel: String?, // FirmwareOption.label this app last flashed onto the device, null if never flashed by this app
    val lastTemperatureC: Double?,
    val lastHumidityPct: Int?,
    val lastBatteryPct: Int?,
    val stateLabel: String,
    val lastSeenEpochMs: Long,
    // What the sensor last reported about itself over a connection; [firmwareVersion] is the readable summary.
    val hardwareRevision: String? = null,
    val firmwareRevision: String? = null,
    val softwareRevision: String? = null,
    val runningFirmware: String? = null, // RunningFirmware name
    val infoReadEpochMs: Long? = null    // null: never read, or known to be outdated
) {
    val customName: String? get() = displayName.takeIf { it != mac }
    val title: String get() = customName ?: bleName ?: mac

    /** Runs pvvx and was seen in the last 24 hours. */
    fun isRecentPvvx(now: Long = System.currentTimeMillis()): Boolean =
        runningFirmware == RunningFirmware.PVVX.name && now - lastSeenEpochMs < 24 * 3_600_000L
}
