package com.atcmanager.app.ota

import org.junit.Assert.assertEquals
import org.junit.Test

class CrcTest {
    @Test
    fun `crc16 modbus matches known test vector`() {
        // "123456789" -> CRC16/MODBUS = 0x4B37 (published test vector for this polynomial/init)
        val result = Crc.crc16Modbus("123456789".toByteArray(Charsets.US_ASCII))
        assertEquals(0x4B37, result)
    }

    @Test
    fun `crc32 matches known test vector`() {
        // "123456789" -> CRC-32 (poly 0xEDB88320, standard) = 0xCBF43926
        val result = Crc.crc32("123456789".toByteArray(Charsets.US_ASCII))
        assertEquals(0xCBF43926L, result)
    }
}
