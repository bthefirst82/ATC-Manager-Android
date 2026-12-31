package com.atcmanager.app.ble.advertising

import java.nio.ByteBuffer
import java.nio.ByteOrder

object PvvxCustomParser {
    // Android's ScanRecord.getServiceData() already strips the AD structure's length/type/UUID
    // header - see Atc1441Parser for the same fix confirmed against real hardware captures.
    fun parse(adStructure: ByteArray): ParsedReading.Atc? {
        if (adStructure.size < 13) return null // mac(6) + temp(2) + humidity(2) + batteryMv(2) + batteryPct(1)
        val buf = ByteBuffer.wrap(adStructure).order(ByteOrder.LITTLE_ENDIAN)
        val mac = ByteArray(6).also { buf.get(it) }.macString(bigEndian = false)
        val tempRaw = buf.short.toInt() // LE s16, x0.01C
        val humidityRaw = buf.short.toInt() and 0xFFFF // LE u16, x0.01%
        val batteryMv = buf.short.toInt() and 0xFFFF
        val batteryPct = buf.get().toInt() and 0xFF
        return ParsedReading.Atc(
            mac = mac,
            temperatureC = tempRaw / 100.0,
            humidityPct = Math.round(humidityRaw / 100.0).toInt(),
            batteryPct = batteryPct,
            batteryMv = batteryMv,
            format = AdvFormat.PVVX_CUSTOM
        )
    }
}
