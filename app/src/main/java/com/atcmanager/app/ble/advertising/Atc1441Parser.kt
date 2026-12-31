package com.atcmanager.app.ble.advertising

import java.nio.ByteBuffer
import java.nio.ByteOrder

object Atc1441Parser {
    // Android's ScanRecord.getServiceData() already strips the AD structure's length/type/UUID
    // header - the value handed to this parser is just the 13-byte MAC+temp+humi+batt+battMv+
    // counter payload. Confirmed against real nearby ATC1441/pvvx sensors: raw capture
    // "a4c1381122330113223e0ae10f" is exactly 13 bytes, no leading header.
    fun parse(adStructure: ByteArray): ParsedReading.Atc? {
        if (adStructure.size < 13) return null
        val buf = ByteBuffer.wrap(adStructure).order(ByteOrder.BIG_ENDIAN)
        val mac = ByteArray(6).also { buf.get(it) }.macString(bigEndian = true)
        val tempRaw = buf.short.toInt() // BE s16, x0.1C
        val humidity = buf.get().toInt() and 0xFF
        val battery = buf.get().toInt() and 0xFF
        val batteryMv = buf.short.toInt() and 0xFFFF
        return ParsedReading.Atc(
            mac = mac,
            temperatureC = tempRaw / 10.0,
            humidityPct = humidity,
            batteryPct = battery,
            batteryMv = batteryMv,
            format = AdvFormat.ATC1441
        )
    }
}
