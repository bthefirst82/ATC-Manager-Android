package com.atcmanager.app.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.time.ZoneId
import com.atcmanager.app.ui.settings.parseNumber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceCommandsTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun bytes(hex: String) = DeviceCommands.hexToBytes(hex)

    @Test
    fun `comfort limits are little-endian hundredths`() {
        val limits = ComfortLimits(-5.5, 26.0, 30.0, 60.0)
        assertEquals("20dafd280ab80b7017", hex(DeviceCommands.setComfort(limits)))
        assertEquals(limits, DeviceCommands.parseComfort(DeviceCommands.setComfort(limits)))
    }

    @Test
    fun `clock and correction`() {
        assertEquals("2300f05365", hex(DeviceCommands.setClock(0x6553F000)))
        assertEquals("249cff", hex(DeviceCommands.setClockCorrection(-100)))
        assertEquals(-100, DeviceCommands.parseClockCorrection(bytes("249c23f400")))
        // one second fast in 10000 s: every second has to take 0.01% longer
        assertEquals(1600, DeviceCommands.calculateCorrection(DeviceClock(1_700_010_001, 1_700_000_000), 0, 1_700_010_000))
    }

    @Test
    fun `mac is sent in reverse order`() {
        assertEquals("100656341238c1a4", hex(DeviceCommands.setMac("A4:C1:38:12:34:56")))
        assertEquals("A4:C1:38:12:34:56", DeviceCommands.parseMac(bytes("100856341238c1a4aabb")))
    }

    @Test
    fun `name and bind key`() {
        assertEquals("014154435f41", hex(DeviceCommands.setName("ATC_A")))
        assertEquals("0100", hex(DeviceCommands.setName("")))
        assertNull(DeviceCommands.parseBindKey(bytes("18ff")))
        assertEquals("000102030405060708090a0b0c0d0e0f", DeviceCommands.parseBindKey(bytes("18000102030405060708090a0b0c0d0e0f")))
    }

    @Test
    fun `number on the screen`() {
        assertEquals("22d204630058020f", hex(DeviceCommands.showNumber(ScreenNumber(123.4, 99, 600, 7, percent = true, battery = false, symbol = 0))))
    }

    @Test
    fun `whole screen on and off`() {
        assertEquals("60ffffffffffff", hex(DeviceCommands.fillScreen(on = true)))
        assertEquals("60000000000000", hex(DeviceCommands.fillScreen(on = false)))
    }

    @Test
    fun `summer time between two moments is noticed`() {
        val amsterdam = ZoneId.of("Europe/Amsterdam")
        val march1 = 1772323200L // 2026, local
        assertFalse(DeviceCommands.sameUtcOffset(march1, march1 + 60 * 86_400, amsterdam))
        assertTrue(DeviceCommands.sameUtcOffset(march1, march1 + 20 * 86_400, amsterdam))
    }

    @Test
    fun `history record and end marker`() {
        assertEquals(HistoryRecord(0x6553F000, -1.5, 65.25, 2950), DeviceCommands.parseHistory(bytes("35010000f053656aff7d19860b")))
        assertNull(DeviceCommands.parseHistory(bytes("350000")))
    }

    @Test
    fun `new config fields only touch their own bits`() {
        val config = DeviceConfigClient.parseConfigResponse(bytes("555923100a062804a9313100b4"))
        assertEquals(0x59, config.version)
        assertEquals(10, config.advertisingDelayRaw)
        assertEquals(6, config.eventRepeats)
        assertEquals(1000, config.connectLatencyMs)
        assertEquals(2.45, config.screenRefreshSeconds, 0.001)
        assertEquals(config, config.withConnectLatencyMs(1000).withScreenRefreshSeconds(2.45).withAdvertisingDelayRaw(10).withEventRepeats(6))
        assertEquals(0x18, config.withEncryptedBeacon(true).bytes[1].toInt())
    }

    @Test
    fun `decimal comma is accepted and nonsense is not turned into zero`() {
        assertEquals(-0.5, parseNumber("-0,5")!!, 0.0)
        assertEquals(0.5, parseNumber("0.5")!!, 0.0)
        assertNull(parseNumber("abc"))
        assertNull(parseNumber(""))
    }
}
