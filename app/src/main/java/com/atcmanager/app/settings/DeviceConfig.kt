package com.atcmanager.app.settings

import kotlinx.serialization.Serializable

/**
 * Wraps the raw cfg_t bytes from the device (pvvx/ATC_MiThermometer src/app.h `cfg_t`, protocol
 * VERSION >= 0x47 - the layout used by every currently-published custom build). Every field below
 * is computed from [bytes] rather than cached separately, so a "with*" copy can never desync from
 * what actually gets sent back on save: it just returns a new DeviceConfig over an updated copy of
 * the same 11 raw bytes, which is exactly the payload DeviceConfigClient.buildSetConfigRequest
 * writes to the device.
 */
data class DeviceConfig(val bytes: List<Byte>, val version: Int = 0) {
    private fun byte(i: Int) = bytes[i].toInt() and 0xFF

    private fun withBit(byteIndex: Int, bitIndex: Int, value: Boolean): DeviceConfig {
        val b = byte(byteIndex)
        val newB = if (value) b or (1 shl bitIndex) else b and (1 shl bitIndex).inv()
        return copy(bytes = bytes.toMutableList().also { it[byteIndex] = newB.toByte() })
    }

    private fun withBits(byteIndex: Int, bitOffset: Int, bitWidth: Int, value: Int): DeviceConfig {
        val mask = ((1 shl bitWidth) - 1) shl bitOffset
        val b = byte(byteIndex)
        val newB = (b and mask.inv()) or ((value shl bitOffset) and mask)
        return copy(bytes = bytes.toMutableList().also { it[byteIndex] = newB.toByte() })
    }

    private fun withByte(byteIndex: Int, value: Int): DeviceConfig =
        copy(bytes = bytes.toMutableList().also { it[byteIndex] = (value and 0xFF).toByte() })

    /**
     * [source]'s settings on this sensor. Its hardware version stays, and so do encryption (every
     * sensor has its own key), long range, which could put sensors out of the phone's reach, and low
     * power measuring: the firmware turns that off by itself on sensors with an SHTC3 chip.
     */
    fun withSharedSettingsOf(source: DeviceConfig): DeviceConfig {
        val merged = copy(bytes = source.bytes.toMutableList().also { it[2] = bytes[2]; it[9] = bytes[9] })
            .withAdvertisingDelayRaw(source.advertisingDelayRaw)
            .withEncryptedBeacon(encryptedBeacon)
            .withLongRangeEnabled(longRangeEnabled)
            .withLowPowerMeasurements(lowPowerMeasurements)
        return if (longRangeEnabled) merged.withBt5PhyEnabled(true) else merged // the sensor insists on this
    }

    /** All of [earlier]'s settings, for putting them back on the same sensor. */
    fun withSettingsOf(earlier: DeviceConfig): DeviceConfig = copy(bytes = earlier.bytes.toMutableList().also { it[9] = bytes[9] })

    // --- byte 0: flg ---
    val advertisingType: Int get() = byte(0) and 0x03 // 0=atc1441, 1=custom(pvvx), 2=Mi, 3=BTHome
    fun withAdvertisingType(type: Int) = withBits(0, 0, 2, type)
    val comfortSmileyEnabled: Boolean get() = (byte(0) shr 2) and 1 == 1
    fun withComfortSmileyEnabled(v: Boolean) = withBit(0, 2, v)
    val showClockOnScreen: Boolean get() = (byte(0) shr 3) and 1 == 1
    fun withShowClockOnScreen(v: Boolean) = withBit(0, 3, v)
    val temperatureInFahrenheit: Boolean get() = (byte(0) shr 4) and 1 == 1
    fun withTemperatureInFahrenheit(v: Boolean) = withBit(0, 4, v)
    val showBatterySymbol: Boolean get() = (byte(0) shr 5) and 1 == 1
    fun withShowBatterySymbol(v: Boolean) = withBit(0, 5, v)
    val sendAllMeasurementsConnected: Boolean get() = (byte(0) shr 6) and 1 == 1
    fun withSendAllMeasurementsConnected(v: Boolean) = withBit(0, 6, v)
    val lowPowerMeasurements: Boolean get() = (byte(0) shr 7) and 1 == 1
    fun withLowPowerMeasurements(v: Boolean) = withBit(0, 7, v)

    // --- byte 1: flg2 ---
    val smiley: Int get() = byte(1) and 0x07 // 0..7, used when comfortSmileyEnabled == false
    fun withSmiley(v: Int) = withBits(1, 0, 3, v)
    val encryptedBeacon: Boolean get() = (byte(1) shr 3) and 1 == 1
    fun withEncryptedBeacon(v: Boolean) = withBit(1, 3, v)
    val advertisingFlags: Boolean get() = (byte(1) shr 4) and 1 == 1
    fun withAdvertisingFlags(v: Boolean) = withBit(1, 4, v)
    val bt5PhyEnabled: Boolean get() = (byte(1) shr 5) and 1 == 1
    fun withBt5PhyEnabled(v: Boolean) = withBit(1, 5, v)
    val longRangeEnabled: Boolean get() = (byte(1) shr 6) and 1 == 1
    fun withLongRangeEnabled(v: Boolean) = withBit(1, 6, v)
    val screenOff: Boolean get() = (byte(1) shr 7) and 1 == 1
    fun withScreenOff(v: Boolean) = withBit(1, 7, v)

    // --- byte 2, low nibble: random extra delay per broadcast, x0.625ms ---
    val advertisingDelayRaw: Int get() = byte(2) and 0x0F
    fun withAdvertisingDelayRaw(v: Int) = withBits(2, 0, 4, v.coerceIn(0, 15))

    // --- byte 3: how often an event is repeated ---
    val eventRepeats: Int get() = byte(3)
    fun withEventRepeats(v: Int) = withByte(3, v.coerceIn(6, 255))

    // --- byte 4: advertising_interval, x62.5ms, 1..160 (62.5ms..10s) ---
    val advertisingIntervalRaw: Int get() = byte(4)
    val advertisingIntervalMs: Int get() = (advertisingIntervalRaw * 62.5).toInt()
    fun withAdvertisingIntervalRaw(v: Int) = withByte(4, v.coerceIn(1, 160))

    // --- byte 5: measure_interval multiplier of advertising_interval, 2..255 (the sensor limits it to 250 s) ---
    val measureIntervalMultiplier: Int get() = byte(5)
    fun withMeasureIntervalMultiplier(v: Int) = withByte(5, v.coerceIn(2, 255))

    // --- byte 6: rf_tx_power, raw Telink power level: 130..191 (VANT) or 23..63 (VBAT) ---
    val rfTxPowerRaw: Int get() = byte(6)
    fun withRfTxPowerRaw(v: Int) = withByte(6, v)

    // --- byte 7: connect_latency, (raw + 1) x20ms ---
    val connectLatencyRaw: Int get() = byte(7)
    val connectLatencyMs: Int get() = (connectLatencyRaw + 1) * 20
    fun withConnectLatencyMs(ms: Int) = withByte(7, (Math.round(ms / 20.0).toInt() - 1).coerceIn(0, 49))

    fun sameExceptConnectLatency(other: DeviceConfig) = withByte(7, 0) == other.withByte(7, 0)

    // --- byte 8: min_step_time_update_lcd, x0.05s, 0.5..12.75s ---
    val screenRefreshSeconds: Double get() = byte(8) * 0.05
    fun withScreenRefreshSeconds(s: Double) = withByte(8, Math.round(s / 0.05).toInt().coerceIn(10, 255))

    // --- byte 9: hw_ver, read-only ---
    val hwVersion: Int get() = byte(9)

    // --- byte 10: averaging_measurements, 0=off, 1..255 * measure_interval ---
    val averagingMeasurements: Int get() = byte(10)
    fun withAveragingMeasurements(v: Int) = withByte(10, v.coerceIn(0, 255))
}

@Serializable
data class DeviceCalibration(
    val tempK: Double,
    val humiK: Double,
    val tempZ: Double,
    val humiZ: Double
)
