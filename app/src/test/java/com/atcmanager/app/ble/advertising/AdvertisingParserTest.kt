package com.atcmanager.app.ble.advertising

import org.junit.Assert.assertTrue
import org.junit.Test

class AdvertisingParserTest {
    @Test
    fun `dispatches 0x181A 13-byte payload to Atc1441Parser`() {
        val data = byteArrayOf(
            0xA4.toByte(), 0xC1.toByte(), 0x38, 0x11, 0x22, 0x33,
            0x00, 0xD7.toByte(), 0x37, 0x58, 0x0B, 0xB8.toByte(), 0x2A
        )
        val reading = AdvertisingParser.parse(mapOf(0x181A to data))
        assertTrue(reading is ParsedReading.Atc)
        assertTrue((reading as ParsedReading.Atc).format == AdvFormat.ATC1441)
    }

    @Test
    fun `encrypted 0x181A payloads are recognised`() {
        for (size in listOf(8, 11)) assertTrue((AdvertisingParser.parse(mapOf(0x181A to ByteArray(size))) as ParsedReading.Bthome).encrypted)
    }

    @Test
    fun `dispatches 0xFE95 payload to XiaomiHeaderParser`() {
        val data = byteArrayOf(0x48, 0x08, 0x0D, 0x10, 0x01)
        val reading = AdvertisingParser.parse(mapOf(0xFE95 to data))
        assertTrue(reading is ParsedReading.XiaomiOriginal)
    }
}
