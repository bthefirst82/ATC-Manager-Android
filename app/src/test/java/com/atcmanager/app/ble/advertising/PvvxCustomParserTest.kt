package com.atcmanager.app.ble.advertising

import org.junit.Assert.assertEquals
import org.junit.Test

class PvvxCustomParserTest {
    @Test
    fun `parses 15-byte pvvx custom service data, all little-endian`() {
        // Android's ScanRecord.getServiceData() already strips the length/type/uuid header, so
        // the payload here starts directly with the MAC, matching real captured advertisements.
        // temp = 21.53C -> 2153 (0x0869 LE), humi = 55.12% -> 5512 (0x1588 LE), battMv=3000(LE), battPct=88, counter, flags
        val data = byteArrayOf(
            0x33, 0x22, 0x11, 0x38, 0xC1.toByte(), 0xA4.toByte(), // MAC little-endian (lo->hi)
            0x69, 0x08, // temp LE
            0x88.toByte(), 0x15, // humidity LE
            0xB8.toByte(), 0x0B, // battery mV LE
            0x58, // battery %
            0x2A, // counter
            0x00 // flags
        )
        val reading = PvvxCustomParser.parse(data)!!
        assertEquals("A4:C1:38:11:22:33", reading.mac)
        assertEquals(21.53, reading.temperatureC, 0.01)
        assertEquals(55, reading.humidityPct) // reported rounded to whole percent
        assertEquals(3000, reading.batteryMv)
        assertEquals(88, reading.batteryPct)
    }
}
