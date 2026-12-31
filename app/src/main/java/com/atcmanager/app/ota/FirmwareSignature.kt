package com.atcmanager.app.ota

/**
 * Stock firmware 2.1.1_0159 only accepts signed images. Port of getSignFile() in pvvx's
 * TelinkMiFlasher.html, which appends sign_2.1.1_0159c.bin to an unsigned image.
 */
object FirmwareSignature {
    private val MARKER = byteArrayOf(0, 0, 0, 0, 0x4d, 0x49, 0xef.toByte(), 0x54, 0x46, 0x4f, 0x54, 0x41)

    /** [end] is the image size from the header; the signature block directly follows it. */
    fun isPresent(bytes: ByteArray, end: Int): Boolean =
        bytes.size >= end + MARKER.size && bytes.copyOfRange(end, end + MARKER.size).contentEquals(MARKER)

    fun append(image: ByteArray, sign: ByteArray): ByteArray {
        fun u16(at: Int) = (sign[at].toInt() and 0xFF) or ((sign[at + 1].toInt() and 0xFF) shl 8)
        fun i32(at: Int) = u16(at) or (u16(at + 2) shl 16)
        fun ByteArray.putInt(at: Int, value: Int) { for (i in 0..3) this[at + i] = (value ushr (8 * i)).toByte() }

        val headerLength = u16(0)
        require(headerLength in 64..sign.size) { "invalid signature file" }
        val header = sign.copyOf(headerLength).also { it.putInt(0x14, image.size) }
        val signed = image + ByteArray(4) + header.copyOfRange(4, headerLength)
        if (headerLength == sign.size) return signed

        var key = Crc.telinkCrc32(sign.copyOf(headerLength)).toInt()
        fun nextU16(at: Int): Int {
            val raw = u16(at)
            val value = (key xor raw) and 0xFFFF
            key = (key and 0xFFFF.inv()) or raw
            return value
        }
        var pos = headerLength
        val tail = ByteArray(nextU16(pos)) { 0xFF.toByte() }
        pos += 2
        while (pos < sign.size) {
            val target = nextU16(pos)
            val raw = i32(pos + 2)
            tail.putInt(target, key xor raw)
            key = raw
            pos += 6
        }
        return signed + tail
    }
}
