package com.atcmanager.app.ble.advertising

import java.nio.ByteBuffer
import java.nio.ByteOrder

object BthomeParser {
    private const val INFO_ENCRYPTED_BIT = 0x01

    fun parse(serviceData: ByteArray): ParsedReading.Bthome? {
        if (serviceData.isEmpty()) return null
        val info = serviceData[0].toInt() and 0xFF
        val encrypted = (info and INFO_ENCRYPTED_BIT) != 0
        if (encrypted) return ParsedReading.Bthome(emptyMap(), encrypted = true)

        val fields = mutableMapOf<Int, Number>()
        val buf = ByteBuffer.wrap(serviceData, 1, serviceData.size - 1).order(ByteOrder.LITTLE_ENDIAN)
        while (buf.remaining() > 0) {
            val id = buf.get().toInt() and 0xFF
            val size = when (id) {
                0x00, 0x01 -> 1
                0x02, 0x03, 0x0C -> 2
                else -> break // unknown id: keep what we parsed
            }
            if (buf.remaining() < size) break // cut off; anyone nearby can broadcast this
            fields[id] = when (id) {
                0x02 -> buf.short / 100.0                             // temperature, s16 x0.01C
                0x03 -> (buf.short.toInt() and 0xFFFF) / 100.0        // humidity, u16 x0.01%
                0x0C -> (buf.short.toInt() and 0xFFFF) / 1000.0       // voltage, u16 x0.001V
                else -> buf.get().toInt() and 0xFF                    // packet_id or battery %, u8
            }
        }
        return ParsedReading.Bthome(fields, encrypted = false)
    }
}
