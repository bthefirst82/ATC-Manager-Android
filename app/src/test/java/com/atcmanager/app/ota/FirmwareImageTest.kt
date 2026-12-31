package com.atcmanager.app.ota

import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FirmwareImageTest {
    private fun buildImage(): ByteArray {
        // The size field at offset 0x18 must equal the total image size, low nibble 4
        // (confirmed against a real ATC_v58.bin from the upstream repo).
        val size = 0x44
        val body = ByteArray(size)
        // Bytes 4B 4E 4C 54 at offset 8, matching the real upstream ATC_v58.bin exactly.
        body[8] = 0x4B; body[9] = 0x4E; body[10] = 0x4C; body[11] = 0x54
        ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).putInt(0x18, size)
        ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).putInt(size - 4, Crc.telinkCrc32(body.copyOf(size - 4)).toInt())
        return body
    }

    @Test
    fun `accepts a well-formed TLNK image`() {
        val result = FirmwareImage.validate(buildImage())
        assertTrue(result is FirmwareImage.Result.Valid)
    }

    @Test
    fun `rejects an image with wrong magic`() {
        val bad = buildImage()
        bad[8] = 0x00
        val result = FirmwareImage.validate(bad)
        assertTrue(result is FirmwareImage.Result.Invalid)
    }

    @Test
    fun `rejects an image whose size field does not match the actual image size`() {
        val bad = buildImage()
        ByteBuffer.wrap(bad).order(ByteOrder.LITTLE_ENDIAN).putInt(0x18, 0x54) // wrong, but low nibble still 4
        val result = FirmwareImage.validate(bad)
        assertTrue(result is FirmwareImage.Result.Invalid)
    }
}
