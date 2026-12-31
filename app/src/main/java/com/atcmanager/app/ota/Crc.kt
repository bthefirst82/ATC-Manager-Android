package com.atcmanager.app.ota

import java.util.zip.CRC32

object Crc {
    /** CRC16/MODBUS: poly 0xA001 (reflected 0x8005), init 0xFFFF, no xorout. */
    fun crc16Modbus(data: ByteArray): Int {
        var crc = 0xFFFF
        for (b in data) {
            crc = crc xor (b.toInt() and 0xFF)
            repeat(8) {
                crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1
            }
        }
        return crc and 0xFFFF
    }

    /** Standard CRC-32 (poly 0xEDB88320, init 0xFFFFFFFF, final xor 0xFFFFFFFF). */
    fun crc32(data: ByteArray): Long = CRC32().apply { update(data) }.value

    /** CRC-32 without the final inversion, as stored in the last 4 bytes of a Telink image. */
    fun telinkCrc32(data: ByteArray): Long = crc32(data) xor 0xFFFFFFFFL
}
