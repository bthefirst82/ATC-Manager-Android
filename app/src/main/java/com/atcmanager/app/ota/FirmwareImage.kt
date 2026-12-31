package com.atcmanager.app.ota

import java.nio.ByteBuffer
import java.nio.ByteOrder

object FirmwareImage {
    // Bytes on disk at offset 8 are 4B 4E 4C 54 ('T','L','N','K' reversed... actually the ASCII
    // bytes 'K','N','L','T'). Reading those 4 bytes as a little-endian int32 (LSB first) gives
    // 0x544C4E4B - verified directly against a real ATC_v58.bin from the upstream repo.
    private const val MAGIC_TLNK = 0x544C4E4B

    sealed class Result {
        data class Valid(val headerSize: Int) : Result()
        data class Invalid(val reason: String) : Result()
    }

    /**
     * Same checks as testOTAFirmware() in TelinkMiFlasher.html: TLNK magic, size at offset 0x18 and
     * the CRC in the last 4 bytes. Only a signature block may follow the image itself.
     */
    fun validate(bytes: ByteArray): Result {
        if (bytes.size < 0x1C) return Result.Invalid("Image too small")
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.getInt(8)
        if (magic != MAGIC_TLNK) return Result.Invalid("Missing TLNK magic at offset 8")

        val sizeField = buf.getInt(0x18)
        if ((sizeField and 0x0F) != 4) return Result.Invalid("Unexpected size-field alignment at offset 0x18")
        if (sizeField < 0x1C || sizeField > bytes.size || (sizeField < bytes.size && !FirmwareSignature.isPresent(bytes, sizeField))) {
            return Result.Invalid("Size field ($sizeField) does not match image size (${bytes.size})")
        }
        val storedCrc = buf.getInt(sizeField - 4).toLong() and 0xFFFFFFFFL
        if (Crc.telinkCrc32(bytes.copyOf(sizeField - 4)) != storedCrc) return Result.Invalid("Checksum does not match, the file is damaged")

        return Result.Valid(headerSize = sizeField)
    }
}
