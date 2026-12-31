package com.atcmanager.app.settings

import com.atcmanager.app.ble.NotReachableException
import android.bluetooth.BluetoothDevice
import android.content.Context
import com.atcmanager.app.ble.BleGattClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay

/** Copies the settings that make sense on every sensor; what belongs to one sensor stays as it is. */
object SettingsCopy {
    private const val ATTEMPTS = 2

    suspend fun copyTo(
        context: Context, device: BluetoothDevice, config: DeviceConfig, comfort: ComfortLimits, keep: suspend (SettingsSnapshot) -> Unit
    ) = withSensor(context, device) { link -> apply(config, comfort, link::readConfig, link::command, keep) }

    /** Connects to a sensor that isn't opened in the app, and lets go of it again. */
    suspend fun <T> withSensor(context: Context, device: BluetoothDevice, action: suspend (SettingsLink) -> T): T {
        var attempt = 1
        while (true) {
            val client = BleGattClient(context, device, quiet = true)
            try {
                client.connectIfNeeded()
                return action(SettingsLink(client))
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                if (attempt == ATTEMPTS || e is NotSuitableException || e is NotReachableException) throw e
            } finally {
                client.disconnect()
            }
            attempt++
            delay(1_000)
        }
    }

    class NotSuitableException(message: String) : Exception(message)

    /** [keep] gets the current settings before anything is changed. */
    suspend fun apply(
        config: DeviceConfig, comfort: ComfortLimits,
        readConfig: suspend () -> ByteArray, command: suspend (ByteArray) -> ByteArray, keep: suspend (SettingsSnapshot) -> Unit
    ) {
        val before = SettingsSnapshot.read("Before copying", readConfig, command)
        val current = before.toConfig()
        checkVersion(current, config)
        keep(before)
        writeConfig(current, current.withSharedSettingsOf(config), command)
        writeComfort(comfort, command)
    }

    suspend fun restore(
        snapshot: SettingsSnapshot, readConfig: suspend () -> ByteArray, command: suspend (ByteArray) -> ByteArray, keep: suspend (SettingsSnapshot) -> Unit
    ) {
        val before = SettingsSnapshot.read("Before restoring", readConfig, command)
        val current = before.toConfig()
        checkVersion(current, snapshot.toConfig())
        keep(before)
        writeConfig(current, current.withSettingsOf(snapshot.toConfig()), command)
        writeComfort(snapshot.comfort, command)
        val c = snapshot.calibration
        val saved = DeviceConfigClient.parseCalibrationResponse(
            command(DeviceConfigClient.buildSetCalibrationRequest(c.tempK, c.humiK, c.tempZ, c.humiZ))
        )
        check(saved == c) { "the sensor did not accept the calibration" }
    }

    // The meaning of the bytes can differ between versions.
    private fun checkVersion(current: DeviceConfig, other: DeviceConfig) {
        if (current.version != other.version) {
            throw NotSuitableException("the settings come from another pvvx version than this sensor runs")
        }
    }

    private suspend fun writeConfig(current: DeviceConfig, wanted: DeviceConfig, command: suspend (ByteArray) -> ByteArray) {
        if (wanted == current) return
        val saved = DeviceConfigClient.parseConfigResponse(command(DeviceConfigClient.buildSetConfigRequest(wanted)))
        // With a low battery the sensor shortens the response time by itself.
        check(saved.sameExceptConnectLatency(wanted)) { "the sensor did not accept all settings" }
    }

    private suspend fun writeComfort(comfort: ComfortLimits, command: suspend (ByteArray) -> ByteArray) =
        check(DeviceCommands.parseComfort(command(DeviceCommands.setComfort(comfort))) == comfort) { "the sensor did not accept the comfort limits" }
}
