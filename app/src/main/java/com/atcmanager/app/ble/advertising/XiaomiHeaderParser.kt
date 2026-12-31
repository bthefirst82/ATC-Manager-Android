package com.atcmanager.app.ble.advertising

import java.nio.ByteBuffer
import java.nio.ByteOrder

object XiaomiHeaderParser {
    private const val IS_ENCRYPTED_BIT = 0x08 // bit 3 of fctrl (LE u16)

    fun parse(serviceData: ByteArray): ParsedReading.XiaomiOriginal? {
        if (serviceData.size < 2) return null
        val fctrl = ByteBuffer.wrap(serviceData, 0, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
        return ParsedReading.XiaomiOriginal(encrypted = (fctrl and IS_ENCRYPTED_BIT) != 0)
    }
}
