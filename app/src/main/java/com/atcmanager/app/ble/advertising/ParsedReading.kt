package com.atcmanager.app.ble.advertising

sealed class ParsedReading {
    data class Atc(
        val mac: String,
        val temperatureC: Double,
        val humidityPct: Int,
        val batteryPct: Int,
        val batteryMv: Int,
        val format: AdvFormat
    ) : ParsedReading()

    data class Bthome(val fields: Map<Int, Number>, val encrypted: Boolean) : ParsedReading()

    data class XiaomiOriginal(val encrypted: Boolean) : ParsedReading()
}

enum class AdvFormat { ATC1441, PVVX_CUSTOM }

internal fun ByteArray.macString(bigEndian: Boolean): String {
    val bytes = if (bigEndian) this else this.reversedArray()
    return bytes.joinToString(":") { "%02X".format(it) }
}
