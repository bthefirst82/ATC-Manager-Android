package com.atcmanager.app.ble.advertising

import org.junit.Assert.assertTrue
import org.junit.Test

class XiaomiHeaderParserTest {
    @Test
    fun `flags encrypted MiBeacon frame control bit`() {
        // fctrl (LE u16) with isEncrypted bit (bit 3) set: 0x0848 -> encrypted, plus dev_id, counter
        val data = byteArrayOf(0x48, 0x08, 0x0D, 0x10, 0x01)
        val reading = XiaomiHeaderParser.parse(data)!!
        assertTrue(reading.encrypted)
    }
}
