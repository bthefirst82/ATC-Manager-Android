package com.atcmanager.app.ota

import java.util.UUID

object TelinkOtaClient {
    val OTA_SERVICE_UUID: UUID = UUID.fromString("00010203-0405-0607-0809-0a0b0c0d1912")
    val OTA_CHARACTERISTIC_UUID: UUID = UUID.fromString("00010203-0405-0607-0809-0a0b0c0d2b12")

    private const val BLOCK_SIZE = 16
    const val STATUS_READBACK_INTERVAL = 8 // read status every 8th block, per upstream flasher

    fun buildActivationWrites(): List<ByteArray> = listOf(
        byteArrayOf(0x00, 0xFF.toByte()),
        byteArrayOf(0x01, 0xFF.toByte())
    )

    fun buildPackets(firmware: ByteArray): List<ByteArray> {
        val packets = mutableListOf<ByteArray>()
        val blockCount = (firmware.size + BLOCK_SIZE - 1) / BLOCK_SIZE
        for (blockIndex in 0 until blockCount) {
            val start = blockIndex * BLOCK_SIZE
            val end = minOf(start + BLOCK_SIZE, firmware.size)
            val block = ByteArray(BLOCK_SIZE) { 0xFF.toByte() } // same padding as TelinkOTA.html
            firmware.copyInto(block, 0, start, end)

            val packet = ByteArray(20)
            packet[0] = (blockIndex and 0xFF).toByte()
            packet[1] = ((blockIndex ushr 8) and 0xFF).toByte()
            block.copyInto(packet, 2)
            val crc = Crc.crc16Modbus(packet.copyOfRange(0, 18))
            packet[18] = (crc and 0xFF).toByte()
            packet[19] = ((crc ushr 8) and 0xFF).toByte()
            packets += packet
        }

        val lastIndex = blockCount - 1
        val notLastIndex = lastIndex.inv() and 0xFFFF
        val termination = byteArrayOf(
            0x02, 0xFF.toByte(),
            (lastIndex and 0xFF).toByte(), ((lastIndex ushr 8) and 0xFF).toByte(),
            (notLastIndex and 0xFF).toByte(), ((notLastIndex ushr 8) and 0xFF).toByte()
        )
        packets += termination
        return packets
    }
}
