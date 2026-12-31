package com.atcmanager.app.settings

import kotlinx.serialization.Serializable

/** The settings of one sensor at one moment. Contains no keys. */
@Serializable
data class SettingsSnapshot(
    val time: Long,
    val reason: String,
    val version: Int,
    val config: String, // hex
    val comfort: ComfortLimits,
    val calibration: DeviceCalibration
) {
    init {
        require(config.matches(Regex("[0-9a-f]{22}"))) { "invalid settings" }
    }

    fun toConfig() = DeviceConfig(DeviceCommands.hexToBytes(config).toList(), version)

    fun sameSettings(other: SettingsSnapshot) = copy(time = other.time, reason = other.reason) == other

    companion object {
        suspend fun read(
            reason: String, readConfig: suspend () -> ByteArray, command: suspend (ByteArray) -> ByteArray, time: Long = System.currentTimeMillis()
        ): SettingsSnapshot {
            val config = DeviceConfigClient.parseConfigResponse(readConfig())
            return SettingsSnapshot(
                time, reason, config.version, config.bytes.joinToString("") { "%02x".format(it) },
                DeviceCommands.parseComfort(command(DeviceCommands.get(DeviceCommands.COMFORT))),
                DeviceConfigClient.parseCalibrationResponse(command(DeviceCommands.get(DeviceCommands.CALIBRATION)))
            )
        }
    }
}
