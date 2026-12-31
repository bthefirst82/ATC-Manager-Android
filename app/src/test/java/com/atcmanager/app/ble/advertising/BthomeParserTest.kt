package com.atcmanager.app.ble.advertising

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BthomeParserTest {
    @Test
    fun `parses unencrypted BTHome v2 temperature and battery objects`() {
        // info=0x40 (unencrypted, version 2), then TLVs: battery(0x01,u8)=88, temperature(0x02,s16LEx0.01)=2153
        val data = byteArrayOf(0x40, 0x01, 0x58, 0x02, 0x69, 0x08)
        val reading = BthomeParser.parse(data)!!
        assertFalse(reading.encrypted)
        assertEquals(88, reading.fields[0x01])
        assertEquals(21.53, reading.fields[0x02])
    }

    @Test
    fun `a cut off packet keeps what was complete`() {
        assertEquals(mapOf<Int, Number>(0x01 to 88), BthomeParser.parse(byteArrayOf(0x40, 0x01, 0x58, 0x02, 0x69))!!.fields)
        assertEquals(0, BthomeParser.parse(byteArrayOf(0x40, 0x01))!!.fields.size)
    }

    @Test
    fun `marks encrypted payloads as encrypted without decoding fields`() {
        val data = byteArrayOf(0x41, 0x11, 0x22, 0x33, 0x44)
        val reading = BthomeParser.parse(data)!!
        assertEquals(true, reading.encrypted)
        assertEquals(0, reading.fields.size)
    }
}
