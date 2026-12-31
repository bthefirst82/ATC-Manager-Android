package com.atcmanager.app.ota

import com.atcmanager.app.firmware.FirmwareCatalog
import com.atcmanager.app.firmware.FirmwareKind.CUSTOM
import com.atcmanager.app.firmware.FirmwareKind.ORIGINAL
import com.atcmanager.app.firmware.FirmwareSource
import com.atcmanager.app.firmware.readLimited
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FlashRulesTest {
    private fun pvvx(version: String?, hardware: String = "B1.6") = DeviceInfo(hardware, "github.com/pvvx", version, RunningFirmware.PVVX)
    private fun stock(version: String?, hardware: String? = "B1.6") = DeviceInfo(hardware, version, null, RunningFirmware.STOCK)
    private val build = FirmwareSource.Bundled("pvvx")

    @Test
    fun `custom firmware is refused when it could hang the sensor`() {
        assertNotNull(FlashRules.refusal(stock("2.1.1_0159"), CUSTOM, build, null))
        assertNotNull(FlashRules.refusal(stock("2.1.1_0159", hardware = null), CUSTOM, build, null))
        assertNotNull(FlashRules.refusal(stock(null), CUSTOM, build, null))
        assertNotNull(FlashRules.refusal(pvvx(null), CUSTOM, build, null))
        assertNull(FlashRules.refusal(stock("2.1.1_0159"), CUSTOM, build, "v2.1.1_0159c (signed)"))
        assertNull(FlashRules.refusal(pvvx("V5.8"), CUSTOM, build, null))
    }

    @Test
    fun `stock firmware must fit the hardware`() {
        val fitting = FirmwareCatalog.stockFor(pvvx("V5.9")).options.first().source
        assertNull(FlashRules.refusal(pvvx("V5.9"), ORIGINAL, fitting, null))
        assertNotNull(FlashRules.refusal(pvvx("V5.9", hardware = "B1.1"), ORIGINAL, fitting, null))
        assertNotNull(FlashRules.refusal(pvvx("V5.4"), ORIGINAL, fitting, null))
    }

    @Test
    fun `only stock 0159 gets a signed image`() = runBlocking<Unit> {
        val image = File("src/main/assets/firmware/bin/ATC_v59.bin").readBytes()
        assertEquals(image, FlashRules.prepareImage(pvvx("V5.8"), image, image.size) { error("must not be downloaded") })
        val signature = stockSignature()
        val signed = FlashRules.prepareImage(stock("2.1.1_0159"), image, image.size) { signature }
        assertTrue(FirmwareSignature.isPresent(signed, image.size))
        assertEquals(signed, FlashRules.prepareImage(stock("2.1.1_0159"), signed, image.size) { error("must not be downloaded") })
        assertThrows(IllegalStateException::class.java) { runBlocking { FlashRules.prepareImage(stock("2.1.1_0159"), ByteArray(0x20000), 0x20000) { signature } } }
    }

    @Test
    fun `a flash only succeeded when the new version runs`() {
        val label = "pvvx v5.9 (bundled)"
        assertNull(FlashRules.resultProblem(CUSTOM, label, pvvx("V5.8"), pvvx("V5.9")))
        assertNull(FlashRules.resultProblem(CUSTOM, label, stock("1.0.0_0130"), pvvx("V5.9")))
        assertNotNull(FlashRules.resultProblem(CUSTOM, label, pvvx("V5.8"), pvvx("V5.8")))
        assertNotNull(FlashRules.resultProblem(CUSTOM, label, pvvx("V5.8"), pvvx(null)))
        assertNotNull(FlashRules.resultProblem(CUSTOM, label, stock("1.0.0_0130"), stock("1.0.0_0130")))
        assertNotNull(FlashRules.resultProblem(CUSTOM, null, stock("1.0.0_0130"), stock("1.0.0_0130")))
        assertNull(FlashRules.resultProblem(ORIGINAL, "v1.0.0_0130 (HW B1.4 – B2.0)", pvvx("V5.9"), stock("1.0.0_0130")))
        assertNotNull(FlashRules.resultProblem(ORIGINAL, "v1.0.0_0130 (HW B1.4 – B2.0)", pvvx("V5.9"), pvvx("V5.9")))
        assertNotNull(FlashRules.resultProblem(ORIGINAL, "v1.0.0_0130 (HW B1.4 – B2.0)", stock("1.0.0_0109"), stock("1.0.0_0109")))
    }

    @Test
    fun `the signed stock version is not taken for granted`() {
        val sensor = stock("2.1.1_0159")
        assertNull(FlashRules.resultProblem(ORIGINAL, "v2.1.1_0159c (signed)", sensor, sensor))
        assertTrue(FlashRules.onlyUserCanTell(ORIGINAL, sensor, sensor))
        assertFalse(FlashRules.onlyUserCanTell(ORIGINAL, pvvx("V5.9"), stock("1.0.0_0130")))
        assertFalse(FlashRules.onlyUserCanTell(CUSTOM, sensor, pvvx("V5.9")))
    }

    @Test
    fun `a file that is too large is not read completely`() {
        assertEquals(10, ByteArray(10).inputStream().readLimited(10).size)
        assertThrows(IllegalStateException::class.java) { ByteArray(11).inputStream().readLimited(10) }
    }
}
