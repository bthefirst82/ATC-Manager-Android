package com.atcmanager.app.ota

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class TelinkOtaClientTest {
    @Test
    fun `activation writes are 00ff then 01ff`() {
        val writes = TelinkOtaClient.buildActivationWrites()
        assertArrayEquals(byteArrayOf(0x00, 0xFF.toByte()), writes[0])
        assertArrayEquals(byteArrayOf(0x01, 0xFF.toByte()), writes[1])
    }

    @Test
    fun `packets are 20 bytes with LE index, 16 data bytes, and trailing CRC16`() {
        val firmware = ByteArray(32) { it.toByte() } // 2 full 16-byte blocks
        val packets = TelinkOtaClient.buildPackets(firmware)

        assertEquals(3, packets.size) // 2 data packets + 1 termination packet
        assertEquals(20, packets[0].size)
        assertEquals(0, packets[0][0].toInt()) // index 0 low byte
        assertEquals(0, packets[0][1].toInt()) // index 0 high byte
        assertArrayEquals(firmware.copyOfRange(0, 16), packets[0].copyOfRange(2, 18))

        val expectedCrc = Crc.crc16Modbus(packets[0].copyOfRange(0, 18))
        assertEquals(expectedCrc and 0xFF, packets[0][18].toInt() and 0xFF)
        assertEquals((expectedCrc ushr 8) and 0xFF, packets[0][19].toInt() and 0xFF)
    }

    @Test
    fun `termination packet encodes 02ff, last index, and bitwise-not of last index`() {
        val firmware = ByteArray(16) // 1 block -> last index = 0
        val packets = TelinkOtaClient.buildPackets(firmware)
        val termination = packets.last()

        assertEquals(0x02, termination[0].toInt())
        assertEquals(0xFF, termination[1].toInt() and 0xFF)
        assertEquals(0, termination[2].toInt()) // last index low byte (0)
        assertEquals(0, termination[3].toInt()) // last index high byte
        assertEquals(0xFF, termination[4].toInt() and 0xFF) // ~0 low byte
        assertEquals(0xFF, termination[5].toInt() and 0xFF) // ~0 high byte
    }
}
