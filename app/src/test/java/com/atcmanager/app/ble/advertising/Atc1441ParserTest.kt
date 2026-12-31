package com.atcmanager.app.ble.advertising

import org.junit.Assert.assertEquals
import org.junit.Test

class Atc1441ParserTest {
    @Test
    fun `parses 13-byte ATC1441 service data`() {
        // Android's ScanRecord.getServiceData() already strips the length/type/uuid header, so
        // the payload here starts directly with the MAC, matching real captured advertisements.
        // mac(BE) temp=+21.5C(BE s16 x0.1) humi=55% batt=88% battMv=3000mV(BE) counter
        val data = byteArrayOf(
            0xA4.toByte(), 0xC1.toByte(), 0x38, 0x11, 0x22, 0x33, // MAC big-endian
            0x00, 0xD7.toByte(), // temp = 215 = 21.5C
            0x37, // humidity 55%
            0x58, // battery 88%
            0x0B, 0xB8.toByte(), // 3000 mV big-endian
            0x2A // counter
        )
        val reading = Atc1441Parser.parse(data)!!
        assertEquals("A4:C1:38:11:22:33", reading.mac)
        assertEquals(21.5, reading.temperatureC, 0.01)
        assertEquals(55, reading.humidityPct)
        assertEquals(88, reading.batteryPct)
        assertEquals(3000, reading.batteryMv)
    }
}
