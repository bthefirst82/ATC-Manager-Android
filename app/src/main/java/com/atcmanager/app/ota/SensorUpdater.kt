package com.atcmanager.app.ota

import com.atcmanager.app.firmware.FirmwareKind
import android.bluetooth.BluetoothDevice
import android.content.Context
import com.atcmanager.app.ble.BleGattClient
import com.atcmanager.app.firmware.parseVersion
import com.atcmanager.app.log.ActivityLog
import com.atcmanager.app.registry.DeviceRepository
import com.atcmanager.app.registry.DeviceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Nothing was sent to the sensor, so the others can still be done. */
class NotUpdatedException(message: String) : Exception(message)

/** Updates a sensor that already runs pvvx to a newer pvvx version. */
class SensorUpdater(
    private val context: Context,
    private val deviceFor: (mac: String) -> BluetoothDevice,
    private val repository: DeviceRepository
) {
    suspend fun update(mac: String, firmware: ByteArray, label: String, onStatus: (String) -> Unit) {
        val client = BleGattClient(context, deviceFor(mac), quiet = true)
        var stateBefore: DeviceState? = null
        try {
            onStatus("Connecting…")
            val info = try {
                withTimeout(40_000) { DeviceInfoClient.read(client) }
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                throw NotUpdatedException("Not reachable")
            }
            // Checked on the sensor itself: what was remembered can be outdated.
            if (info.running != RunningFirmware.PVVX) throw NotUpdatedException("Doesn't run pvvx firmware")
            if (info.hardwareRevision?.matches(KNOWN_HARDWARE) != true) throw NotUpdatedException("Unknown hardware ${info.hardwareRevision ?: ""}")
            val target = checkNotNull(parseVersion(label))
            val installed = parseVersion(info.softwareRevision) ?: throw NotUpdatedException("Version could not be read")
            if (installed >= target) {
                repository.saveDeviceInfo(mac, info)
                throw NotUpdatedException("Already up to date")
            }

            stateBefore = repository.getState(mac)
            repository.updateState(mac, DeviceState.Flashing)
            ActivityLog.add("$mac: updating to $label")
            val flasher = FirmwareFlasher(client, { ActivityLog.add("$mac: $it") }, onStatus, { onStatus("${it.done * 100 / it.total}%") })
            flasher.send(firmware)
            val after = flasher.readResult()
            FlashRules.resultProblem(FirmwareKind.CUSTOM, label, info, after)?.let { error(it) }
            repository.updateFlashedFirmwareLabel(mac, label)
            repository.updateState(mac, DeviceState.Flashed)
            repository.saveDeviceInfo(mac, after)
            ActivityLog.add("$mac: update verified")
        } catch (e: Exception) {
            stateBefore?.let {
                withContext(NonCancellable) {
                    repository.updateState(mac, it)
                    repository.invalidateDeviceInfo(mac)
                }
            }
            throw e
        } finally {
            client.disconnect()
        }
    }

    private companion object {
        val KNOWN_HARDWARE = Regex("""B[12]\.\d.*""") // LYWSD03MMC, the only sensor this app has firmware for
    }
}
