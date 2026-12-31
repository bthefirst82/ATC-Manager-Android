package com.atcmanager.app.settings

import java.util.TimeZone
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.serialization.Serializable

@Serializable
data class ComfortLimits(val temperatureLow: Double, val temperatureHigh: Double, val humidityLow: Double, val humidityHigh: Double)

/** Both in seconds since 1970 *in local time*, which is how pvvx's own tools set the clock. */
data class DeviceClock(val now: Long, val lastSet: Long)

data class HistoryRecord(val time: Long, val temperature: Double, val humidity: Double, val batteryMv: Int)

data class ScreenNumber(
    val big: Double, val small: Int, val seconds: Int, val smiley: Int, val percent: Boolean, val battery: Boolean, val symbol: Int
)

/** The pvvx commands besides the main config (src/cmd_parser.c); every "get" is the bare command byte. */
object DeviceCommands {
    const val NAME = 0x01
    const val MAC = 0x10
    const val BIND_KEY = 0x18
    const val COMFORT = 0x20
    const val SCREEN_NUMBER = 0x22
    const val CLOCK = 0x23
    const val CLOCK_CORRECTION = 0x24
    const val CALIBRATION = 0x25
    const val CALIBRATION_RESET = 0x26
    const val HISTORY = 0x35
    const val HISTORY_CLEAR = 0x36
    const val SCREEN = 0x60
    const val MAX_NAME_LENGTH = 18
    const val MAX_HISTORY = 19632
    private const val SCREEN_BYTES = 6 // LCD_BUF_SIZE of the LYWSD03MMC
    private const val TICKS_PER_SECOND = 16_000_000

    fun get(command: Int) = byteArrayOf(command.toByte())

    private fun message(command: Int, vararg parts: ByteArray) = parts.fold(get(command)) { all, part -> all + part }
    private fun le16(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte())
    private fun hundredths(v: Double) = le16(Math.round(v * 100).toInt())
    private fun ByteArray.u8(at: Int) = this[at].toInt() and 0xFF
    private fun ByteArray.u16(at: Int) = u8(at) or (u8(at + 1) shl 8)
    private fun ByteArray.s16(at: Int) = u16(at).toShort().toInt()
    private fun ByteArray.u32(at: Int) = u16(at).toLong() or (u16(at + 2).toLong() shl 16)
    private fun ByteArray.checkSize(size: Int) = check(this.size >= size) { "unexpected answer from the sensor" }

    fun setComfort(c: ComfortLimits) =
        message(COMFORT, hundredths(c.temperatureLow), hundredths(c.temperatureHigh), hundredths(c.humidityLow), hundredths(c.humidityHigh))

    fun parseComfort(b: ByteArray): ComfortLimits {
        b.checkSize(9)
        return ComfortLimits(b.s16(1) / 100.0, b.s16(3) / 100.0, b.u16(5) / 100.0, b.u16(7) / 100.0)
    }

    /** What the sensor's clock should say: seconds in local time. */
    fun phoneTime(): Long {
        val now = System.currentTimeMillis()
        return (now + TimeZone.getDefault().getOffset(now)) / 1000
    }

    fun setClock(localSeconds: Long) = message(CLOCK, le16(localSeconds.toInt()), le16((localSeconds ushr 16).toInt()))

    fun parseClock(b: ByteArray): DeviceClock {
        b.checkSize(5)
        return DeviceClock(b.u32(1), if (b.size >= 9) b.u32(5) else 0)
    }

    /** In 1/16 microsecond per second. */
    fun setClockCorrection(correction: Int): ByteArray {
        require(correction in -32767..32767)
        return message(CLOCK_CORRECTION, le16(correction))
    }

    fun parseClockCorrection(b: ByteArray): Int {
        b.checkSize(5)
        return (b.u32(1) - TICKS_PER_SECOND).toInt()
    }

    /** False when summer or winter time began between these two *local* times: they are then an hour further apart than they seem. */
    fun sameUtcOffset(localA: Long, localB: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        fun offset(local: Long) = LocalDateTime.ofEpochSecond(local, 0, ZoneOffset.UTC).atZone(zone).offset
        return offset(localA) == offset(localB)
    }

    /** Correction that makes the clock run on time, given how far it drifted since it was set. */
    fun calculateCorrection(clock: DeviceClock, currentCorrection: Int, actualNow: Long): Int {
        val ratio = (clock.now - clock.lastSet).toDouble() / (actualNow - clock.lastSet)
        return Math.round((TICKS_PER_SECOND + currentCorrection) * ratio - TICKS_PER_SECOND).toInt()
    }

    fun showNumber(n: ScreenNumber): ByteArray {
        val flags = (n.smiley and 7) or (if (n.percent) 8 else 0) or (if (n.battery) 16 else 0) or ((n.symbol and 7) shl 5)
        return message(SCREEN_NUMBER, le16(Math.round(n.big * 10).toInt()), le16(n.small), le16(n.seconds), byteArrayOf(flags.toByte()))
    }

    /**
     * Takes over the screen: every segment on, or completely blank.
     * Only in memory: a bare [SCREEN], or disconnecting, gives the sensor its screen back.
     */
    fun fillScreen(on: Boolean) = message(SCREEN, ByteArray(SCREEN_BYTES) { if (on) 0xFF.toByte() else 0 })

    /** An empty name restores the default ATC_xxxxxx. */
    fun setName(name: String): ByteArray {
        require(name.length <= MAX_NAME_LENGTH)
        return message(NAME, if (name.isEmpty()) byteArrayOf(0) else name.toByteArray(Charsets.US_ASCII))
    }

    fun parseName(b: ByteArray) = String(b, 1, b.size - 1, Charsets.UTF_8).trimEnd('\u0000')

    fun setMac(mac: String): ByteArray {
        val bytes = hexToBytes(mac)
        require(bytes.size == 6)
        return message(MAC, byteArrayOf(6), bytes.reversedArray())
    }

    fun parseMac(b: ByteArray): String {
        b.checkSize(8)
        return (7 downTo 2).joinToString(":") { "%02X".format(b.u8(it)) }
    }

    fun setBindKey(key: String): ByteArray {
        val bytes = hexToBytes(key)
        require(bytes.size == 16)
        return message(BIND_KEY, bytes)
    }

    /** Null when the sensor has no key yet. */
    fun parseBindKey(b: ByteArray): String? = if (b.size < 17) null else b.copyOfRange(1, 17).joinToString("") { "%02x".format(it) }

    fun getHistory(last: Int, after: Int = 0) = message(HISTORY, le16(last), le16(after))

    /** 1 is the newest record. */
    fun historyIndex(b: ByteArray) = b.u16(1)

    /** Null marks the end of the list. */
    fun parseHistory(b: ByteArray): HistoryRecord? =
        if (b.size < 13) null else HistoryRecord(b.u32(3), b.s16(7) / 100.0, b.u16(9) / 100.0, b.u16(11))

    fun clearHistory() = message(HISTORY_CLEAR, byteArrayOf(0x12, 0x34))

    fun hexToBytes(text: String): ByteArray {
        val digits = text.filter { it.isLetterOrDigit() }
        require(digits.length % 2 == 0 && digits.all { it in "0123456789abcdefABCDEF" }) { "only 0-9 and a-f are allowed" }
        return digits.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
