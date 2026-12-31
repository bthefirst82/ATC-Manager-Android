package com.atcmanager.app.ota

import com.atcmanager.app.ble.BleGattClient
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

data class DeviceInfo(val hardwareRevision: String?, val firmwareRevision: String?, val softwareRevision: String?, val running: RunningFirmware? = null) {
    /** False when the connection was too poor to read what identifies the firmware. */
    val isComplete: Boolean get() = when (running) {
        RunningFirmware.PVVX -> softwareRevision != null
        RunningFirmware.STOCK -> firmwareRevision != null
        RunningFirmware.ATC1441 -> true
        null -> false
    }

    /** This stock firmware can't be activated over Bluetooth alone and only accepts signed images. */
    val needsMiHomeLogin: Boolean get() = running == RunningFirmware.STOCK && firmwareRevision?.startsWith("2.1.1_0159") == true
}

// atc1441 firmware has no Device Information Service; stock and pvvx do.
object DeviceInfoClient {
    private val SERVICE_UUID: UUID = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")
    private val FIRMWARE_REVISION_UUID: UUID = UUID.fromString("00002a26-0000-1000-8000-00805f9b34fb")
    private val HARDWARE_REVISION_UUID: UUID = UUID.fromString("00002a27-0000-1000-8000-00805f9b34fb")
    private val SOFTWARE_REVISION_UUID: UUID = UUID.fromString("00002a28-0000-1000-8000-00805f9b34fb")

    suspend fun read(gattClient: BleGattClient): DeviceInfo {
        val gatt = gattClient.connectIfNeeded()
        val running = RunningFirmware.detect(gatt)
        val service = gatt.getService(SERVICE_UUID)
            ?: return DeviceInfo(null, if (running == RunningFirmware.ATC1441) "ATC1441" else null, null, running)

        suspend fun readString(uuid: UUID): String? {
            val characteristic = service.getCharacteristic(uuid) ?: return null
            val bytes = withTimeoutOrNull(3_000) { gattClient.read(characteristic) } ?: return null
            // Strip the null terminator / control-byte padding these characteristics come with.
            return String(bytes, Charsets.UTF_8).trimEnd { it.code < 0x20 }.ifEmpty { null }
        }

        return DeviceInfo(
            hardwareRevision = readString(HARDWARE_REVISION_UUID),
            firmwareRevision = readString(FIRMWARE_REVISION_UUID),
            softwareRevision = readString(SOFTWARE_REVISION_UUID),
            running = running
        )
    }
}
