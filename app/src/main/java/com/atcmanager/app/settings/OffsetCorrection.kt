package com.atcmanager.app.settings

import com.atcmanager.app.ble.advertising.ParsedReading
import kotlin.math.abs

/** What a sensor broadcast on average. */
data class Measured(val temperature: Double, val humidity: Double) {
    /** Sensors that differ this much don't lie together, or are broken: correcting them would do harm. */
    fun isComparableTo(reference: Measured) =
        abs(temperature - reference.temperature) <= MAX_TEMPERATURE_DIFFERENCE && abs(humidity - reference.humidity) <= MAX_HUMIDITY_DIFFERENCE

    companion object {
        const val MAX_TEMPERATURE_DIFFERENCE = 3.0
        const val MAX_HUMIDITY_DIFFERENCE = 10.0
        private const val MIN_READINGS = 3

        /** Null when too little was received. Temperature and humidity can come in separate packets. */
        fun average(readings: List<ParsedReading>): Measured? {
            val temperatures = readings.mapNotNull { if (it is ParsedReading.Atc) it.temperatureC else (it as? ParsedReading.Bthome)?.fields?.get(0x02)?.toDouble() }
            val humidities = readings.mapNotNull { if (it is ParsedReading.Atc) it.humidityPct.toDouble() else (it as? ParsedReading.Bthome)?.fields?.get(0x03)?.toDouble() }
            return if (temperatures.size < MIN_READINGS || humidities.size < MIN_READINGS) null else Measured(temperatures.average(), humidities.average())
        }
    }
}

/**
 * Shifts the offsets of one sensor so it reads the same as the reference. Safe to [apply] again after a lost
 * connection: the new values are fixed the first time, so the correction is never added twice.
 */
class OffsetCorrection(measured: Measured, reference: Measured) {
    val temperature = reference.temperature - measured.temperature
    val humidity = reference.humidity - measured.humidity
    private var wanted: DeviceCalibration? = null

    suspend fun apply(readConfig: suspend () -> ByteArray, command: suspend (ByteArray) -> ByteArray, keep: suspend (SettingsSnapshot) -> Unit) {
        val target = wanted ?: SettingsSnapshot.read("Before calibrating", readConfig, command).let { before ->
            keep(before)
            before.calibration.copy(
                tempZ = hundredths(before.calibration.tempZ + temperature), humiZ = hundredths(before.calibration.humiZ + humidity)
            ).also {
                check(abs(it.tempZ) <= MAX_OFFSET && abs(it.humiZ) <= MAX_OFFSET) { "the offset would become too large" }
                wanted = it
            }
        }
        val request = DeviceConfigClient.buildSetCalibrationRequest(target.tempK, target.humiK, target.tempZ, target.humiZ)
        check(DeviceConfigClient.parseCalibrationResponse(command(request)) == target) { "the sensor did not accept the calibration" }
    }

    private fun hundredths(value: Double) = Math.round(value * 100) / 100.0

    private companion object {
        const val MAX_OFFSET = 327.0
    }
}
