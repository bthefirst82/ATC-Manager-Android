package com.atcmanager.app.ota

import com.atcmanager.app.firmware.FirmwareCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** Expected values were calculated by running the code of TelinkMiFlasher.html v14.4 itself. */
class MiHomeFirmwareTest {
    private val assets = File("src/main/assets")
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    private fun range(from: Int, count: Int) = ByteArray(count) { (from + it).toByte() }

    @Test
    fun `signed image is identical to the one the web flasher sends`() {
        val image = File(assets, "firmware/bin/ATC_v59.bin").readBytes()
        assertTrue(FirmwareImage.validate(image) is FirmwareImage.Result.Valid)
        val signed = FirmwareSignature.append(image, stockSignature())
        assertTrue(FirmwareImage.validate(signed) is FirmwareImage.Result.Valid)

        val padded = signed + ByteArray((16 - signed.size % 16) % 16) { 0xFF.toByte() }
        assertEquals(5719, padded.size / 16)
        assertEquals("3be8b6983d5c9364e5fccb44b224fbd917bf2adbff03106ad3cfc480fa90e18f", hex(MessageDigest.getInstance("SHA-256").digest(padded)))
    }

    @Test
    fun `damaged image is rejected`() {
        val image = File(assets, "firmware/bin/ATC_v59.bin").readBytes()
        image[5000] = (image[5000] + 1).toByte()
        assertTrue(FirmwareImage.validate(image) is FirmwareImage.Result.Invalid)
    }

    @Test
    fun `login proofs match the web flasher`() {
        val proofs = XiaomiAuthClient.loginProofs(range(0, 12), range(0x10, 16), range(0x20, 16))
        assertEquals("dff4ecc3fa5e7a61d5fb18851afd81655d3733706022e54050d467387f4492f6", hex(proofs.expectedFromDevice))
        assertEquals("592ed019c8f8146347aa248a1b55ea64ecc0277d9b3a373230817c23c641b649", hex(proofs.toSend))
    }

    private fun stock(hardware: String?, running: RunningFirmware?, firmware: String? = null, software: String? = null) =
        FirmwareCatalog.stockFor(DeviceInfo(hardware, firmware, software, running)).options.map { it.label.substringBefore(" ") }

    @Test
    fun `stock firmware follows the hardware version`() {
        assertEquals(listOf("v1.0.0_0130", "v1.0.0_0109"), stock("B1.4", RunningFirmware.PVVX, software = "V5.9"))
        assertEquals(listOf("v1.0.0_0130"), stock("B1.6", RunningFirmware.PVVX, software = "V5.9"))
        assertEquals(listOf("v2.1.1_0159"), stock("B1.1", RunningFirmware.PVVX, software = "V5.9"))
        assertEquals(listOf("v2.1.1_0159c"), stock("B1.6", RunningFirmware.STOCK, firmware = "2.1.1_0159"))
    }

    @Test
    fun `only B1_5 and B1_6 with 0159 need the signed stock firmware first`() {
        fun needed(hardware: String?, firmware: String, running: RunningFirmware = RunningFirmware.STOCK, last: String? = null) =
            FirmwareCatalog.needsSignedStockFirst(DeviceInfo(hardware, firmware, null, running), last)
        assertTrue(needed("B1.5", "2.1.1_0159"))
        assertTrue(needed("B1.6", "2.1.1_0159"))
        assertFalse(needed("B1.6", "2.1.1_0159", last = "v2.1.1_0159c (signed)"))
        assertFalse(needed("B1.4", "2.1.1_0159"))
        assertFalse(needed("B1.6", "1.0.0_0130"))
        assertFalse(needed("B1.6", "github.com/pvvx", RunningFirmware.PVVX))
    }

    @Test
    fun `stock firmware is blocked when the hardware is uncertain`() {
        assertTrue(stock(null, RunningFirmware.ATC1441).isEmpty())
        assertTrue(stock("0000", RunningFirmware.STOCK, firmware = "1.0.0_0130").isEmpty())
        assertTrue(stock("B1.6", RunningFirmware.PVVX, software = "V5.4").isEmpty())
        assertTrue(stock("B1.1", RunningFirmware.STOCK, firmware = "2.1.1_0159").isEmpty())
        assertTrue(FirmwareCatalog.stockFor(null).options.isEmpty())
    }
}
