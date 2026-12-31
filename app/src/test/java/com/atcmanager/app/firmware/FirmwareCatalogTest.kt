package com.atcmanager.app.firmware

import com.atcmanager.app.ota.DeviceInfo
import com.atcmanager.app.ota.RunningFirmware
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class FirmwareCatalogTest {
    private fun release(tag: String) = GithubBinUpdater.Release(tag, "2027-01-02T00:00:00Z")

    @Test
    fun `newest release comes first and the bundled one is not listed twice`() {
        val labels = FirmwareCatalog.pvvxOptions(listOf(release("v5.10"), release("v5.9"), release("v5.0"))).map { it.label }
        assertEquals(listOf("pvvx v5.10 (2027-01-02)", "pvvx v5.9 (bundled)", "pvvx v5.0 (2027-01-02)"), labels)
    }

    @Test
    fun `old releases fall back to the repo root`() {
        val source = FirmwareCatalog.pvvxOptions(listOf(release("v4.9"))).last().source as FirmwareSource.Remote
        assertEquals("https://raw.githubusercontent.com/pvvx/ATC_MiThermometer/v4.9/ATC_v49.bin", source.fallbackUrl)
    }

    private val folder = "bin/Original/Original_OTA_Xiaomi_LYWSD03MMC_"
    // Same layout as pvvx's firmware.json of December 2026.
    private val original = MutableList(15) { "?" }.also { list ->
        for (slot in listOf(0, 3, 4, 5, 10)) list[slot] = "${folder}v1.0.0_0130.bin"
        list[1] = "bin/Original/Original_OTA_Xiaomi_MHO_C401_v1.0.0_0010.bin"
        list[14] = "${folder}v2.1.1_0159_B1.6.bin"
    }
    private val signed = List(11) { if (it in setOf(0, 3, 4, 5, 10)) "${folder}v2.1.1_0159c.bin" else "?" }
    private fun table(original: List<String>, files: List<String> = emptyList()) =
        FirmwareCatalog.stockTable(GithubBinUpdater.StockManifest(original, signed), files)
    private fun stock(hardware: String, table: FirmwareCatalog.StockTable) =
        FirmwareCatalog.stockFor(DeviceInfo(hardware, null, "V5.9", RunningFirmware.PVVX), table).options.map { it.label.substringBefore(" ") }

    @Test
    fun `known stock versions are not reported as new`() {
        val files = listOf("Original_OTA_Xiaomi_LYWSD03MMC_v1.0.0_0109.bin", "Original_OTA_Xiaomi_MHO_C401_v1.0.0_0016.bin", "README.md")
        assertEquals(0, table(original, files).newCount)
    }

    @Test
    fun `new stock version is offered only for the hardware it is listed for`() {
        val table = table(original.toMutableList().also { it[5] = "${folder}v1.0.0_0140.bin" }, listOf("Original_OTA_Xiaomi_LYWSD03MMC_v1.0.0_0140.bin"))
        assertEquals(1, table.newCount)
        assertEquals(listOf("v1.0.0_0130", "v1.0.0_0140"), stock("B1.7", table))
        assertEquals(listOf("v1.0.0_0130", "v1.0.0_0140"), stock("B2.0", table))
        assertEquals(listOf("v1.0.0_0130"), stock("B1.6", table))
        assertEquals("Hardware B1.7, B2.0", FirmwareCatalog.stockVersions(table).first().fits)
    }

    @Test
    fun `stock file without known hardware is shown but never offered`() {
        val table = table(original, listOf("Original_OTA_Xiaomi_LYWSD03MMC_v3.0.0_0001.bin"))
        assertEquals("v3.0.0_0001", FirmwareCatalog.stockVersions(table).first().version)
        for (hardware in listOf("B1.1", "B1.4", "B1.5", "B1.6", "B1.7", "B1.9", "B2.0")) assertFalse("v3.0.0_0001" in stock(hardware, table))
    }

    @Test
    fun `update is only offered for an older pvvx version`() {
        val options = FirmwareCatalog.Options(FirmwareCatalog.pvvxOptions(emptyList()))
        assertEquals("pvvx v5.9 (bundled)", options.pvvxUpdateFor("V5.8"))
        assertNull(options.pvvxUpdateFor("V5.9"))
        assertNull(options.pvvxUpdateFor("ATC1441"))
        assertNull(options.pvvxUpdateFor(null))
    }
}
