package com.atcmanager.app.firmware

import com.atcmanager.app.registry.DeviceEntity
import android.net.Uri
import com.atcmanager.app.ota.DeviceInfo
import com.atcmanager.app.ota.RunningFirmware
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class FirmwareKind { CUSTOM, ORIGINAL }

sealed class FirmwareSource {
    data class Bundled(val assetPath: String) : FirmwareSource()
    data class Remote(val url: String, val cacheFileName: String, val fallbackUrl: String? = null, val sha256: String? = null) : FirmwareSource()
    data class LocalFile(val uri: Uri) : FirmwareSource()
}

data class FirmwareOption(val label: String, val source: FirmwareSource)

/** "v5.9", "V5.9" and "v2.3p" -> comparable number; null when there is no version in the text. */
fun parseVersion(text: String?): Int? =
    text?.let { Regex("""(\d+)\.(\d+)""").find(it) }?.let { it.groupValues[1].toInt() * 1000 + it.groupValues[2].toInt() }

/** Firmware builds for the LYWSD03MMC. One pvvx build is bundled; the rest is downloaded on demand. */
object FirmwareCatalog {
    /** Keep in step with the file in assets/firmware/bin. */
    const val BUNDLED_PVVX_VERSION = "v5.9"

    private const val REPO = "ATC_MiThermometer"
    private const val STOCK_FOLDER = "bin/Original"
    private const val STOCK_PREFIX = "Original_OTA_Xiaomi_LYWSD03MMC_"
    private const val PVVX_RAW = "https://raw.githubusercontent.com/pvvx/$REPO/master"

    private val bundledPvvx = FirmwareOption("pvvx $BUNDLED_PVVX_VERSION (bundled)", FirmwareSource.Bundled("firmware/bin/ATC_v59.bin"))

    /** Newest first; always contains the bundled build, so there is a choice without internet. */
    data class Options(val pvvx: List<FirmwareOption>, val stock: StockTable = StockTable()) {
        val newestPvvx: FirmwareOption get() = pvvx.first()

        /** Label of the newer pvvx build, or null when [installed] is current or not a pvvx version. */
        fun pvvxUpdateFor(installed: String?): String? {
            val current = parseVersion(installed) ?: return null
            return newestPvvx.label.takeIf { (parseVersion(it) ?: 0) > current }
        }

        /** Stock firmware has lower version numbers too, but needs activating instead of an update. */
        fun canUpdate(device: DeviceEntity): Boolean = device.isRecentPvvx() && pvvxUpdateFor(device.firmwareVersion) != null
    }

    private val _options = MutableStateFlow(Options(listOf(bundledPvvx)))
    val options: StateFlow<Options> = _options.asStateFlow()

    /** Adds the GitHub releases. Throws when GitHub can't be reached; the current list then stays. */
    suspend fun refreshPvvx(updater: GithubBinUpdater) {
        val pvvx = pvvxOptions(updater.listReleases("pvvx", REPO))
        _options.update { it.copy(pvvx = pvvx) }
    }

    /** Looks for stock versions this app doesn't know yet. Throws like [refreshPvvx]. */
    suspend fun refreshStock(updater: GithubBinUpdater) {
        val table = stockTable(updater.stockManifest("$PVVX_RAW/firmware.json"), updater.listFiles("pvvx", REPO, STOCK_FOLDER))
        _options.update { it.copy(stock = table) }
    }

    // pvvx releases have no attached files: the build is in the repo itself, in bin/ since v5.1
    // and in the root before that.
    internal fun pvvxOptions(releases: List<GithubBinUpdater.Release>, max: Int = 15): List<FirmwareOption> {
        val downloads = releases.take(max)
            .filter { parseVersion(it.tag_name) != null && parseVersion(it.tag_name) != parseVersion(BUNDLED_PVVX_VERSION) }
            .map { release ->
                val base = "https://raw.githubusercontent.com/pvvx/$REPO/${release.tag_name}"
                val file = "ATC_v${release.tag_name.filter(Char::isDigit)}.bin"
                FirmwareOption(
                    "pvvx ${release.tag_name} (${release.shortDate})",
                    FirmwareSource.Remote("$base/bin/$file", "fw_pvvx_${release.tag_name}.bin", fallbackUrl = "$base/$file")
                )
            }
        return (downloads + bundledPvvx).sortedByDescending { parseVersion(it.label) }
    }

    private fun stock(label: String, file: String, cache: String) =
        FirmwareOption(label, FirmwareSource.Remote("$PVVX_RAW/$STOCK_FOLDER/$STOCK_PREFIX$file.bin", cache))

    private val stock0109 = stock("v1.0.0_0109 (HW B1.4 only)", "v1.0.0_0109", "stock_v1_0_0_0109.bin")
    private val stock0130 = stock("v1.0.0_0130 (HW B1.4 – B2.0)", "v1.0.0_0130", "stock_v1_0_0_0130.bin")
    private val stock0159New = stock("v2.1.1_0159 (new HW B1.6)", "v2.1.1_0159_B1.6", "stock_v2_1_1_0159_b16.bin")
    private val stock0159Signed = stock("$SIGNED_STOCK_VERSION (signed)", "v2.1.1_0159c", "stock_v2_1_1_0159c.bin")

    /** Not a firmware image, so it needs its own checksum. */
    val stockSignature = FirmwareSource.Remote(
        "https://raw.githubusercontent.com/pvvx/$REPO/v5.9/signfiles/sign_2.1.1_0159c.bin", "sign_2.1.1_0159c.bin",
        sha256 = "e6e9f1fb5082373e4700bf511762a4ce25c8d6d33b0f26c2dfc13c7a4b301f77"
    )

    private val knownStockFiles = setOf("v1.0.0_0109", "v1.0.0_0130", "v2.1.1_0159_B1.6", "v2.1.1_0159c")

    // Position in pvvx's firmware.json -> what the sensor reports (app_config.h and app.c; B1.7 and B2.0 are the same).
    private val hardwareSlots = mapOf(0 to listOf("B1.4"), 10 to listOf("B1.5"), 4 to listOf("B1.6"), 5 to listOf("B1.7", "B2.0"), 3 to listOf("B1.9"), 14 to listOf("B1.1"))

    /** Stock versions found online that this app doesn't have built in. */
    data class StockTable(
        val newForHardware: Map<String, List<FirmwareOption>> = emptyMap(),
        val newSigned: Map<String, List<FirmwareOption>> = emptyMap(),
        val newUnplaced: List<FirmwareOption> = emptyList() // pvvx doesn't say which hardware these fit
    ) {
        val newCount: Int get() =
            (newForHardware.values.flatten() + newSigned.values.flatten() + newUnplaced).distinctBy { it.source }.size
    }

    internal fun stockTable(manifest: GithubBinUpdater.StockManifest, files: List<String>): StockTable {
        fun newOption(path: String?): FirmwareOption? {
            val name = path?.substringAfterLast('/') ?: return null
            if (!name.startsWith(STOCK_PREFIX) || !name.endsWith(".bin")) return null
            val version = name.removePrefix(STOCK_PREFIX).removeSuffix(".bin")
            if (version in knownStockFiles) return null
            return FirmwareOption("$version (new)", FirmwareSource.Remote("$PVVX_RAW/$STOCK_FOLDER/$name", "stock_$version.bin"))
        }
        fun byHardware(paths: List<String>) = hardwareSlots.flatMap { (slot, names) ->
            newOption(paths.getOrNull(slot))?.let { option -> names.map { it to listOf(option) } } ?: emptyList()
        }.toMap()

        val forHardware = byHardware(manifest.original)
        val signed = byHardware(manifest.signed)
        val placed = (forHardware.values + signed.values).flatten()
        return StockTable(forHardware, signed, files.mapNotNull { newOption(it) }.filter { it !in placed })
    }

    data class StockVersion(val option: FirmwareOption, val fits: String, val isNew: Boolean = false) {
        val version: String get() = option.label.substringBefore(" (")
        val bundled: Boolean get() = option.source is FirmwareSource.Bundled
    }

    /** For display only, new ones first; [stockFor] decides what may be flashed onto a sensor. */
    fun stockVersions(table: StockTable): List<StockVersion> {
        fun fits(map: Map<String, List<FirmwareOption>>, text: (String) -> String) = map.entries
            .flatMap { (hardware, options) -> options.map { it to hardware } }
            .groupBy({ it.first }, { it.second })
            .map { (option, hardware) -> StockVersion(option, text(hardware.sorted().joinToString(", ")), isNew = true) }
        return fits(table.newForHardware) { "Hardware $it" } +
            fits(table.newSigned) { "Signed, hardware $it with stock 2.1.1_0159" } +
            table.newUnplaced.map { StockVersion(it, "Unknown hardware, not offered for flashing", isNew = true) } +
            listOf(
                StockVersion(stock0159Signed, "Sensors that now run stock 2.1.1_0159"),
                StockVersion(stock0159New, "Hardware B1.6 from 2025 (reports as B1.1)"),
                StockVersion(stock0130, "Hardware B1.4 – B2.0"),
                StockVersion(stock0109, "Hardware B1.4 only")
            )
    }

    const val SIGNED_STOCK_VERSION = "v2.1.1_0159c"

    /**
     * B1.5 and B1.6 sensors with stock 2.1.1_0159 can hang when custom firmware is flashed directly:
     * pvvx says to flash 0159c first (issue 602). The sensor reports the same version before and after
     * that, so [lastFlashed] (what this app flashed last) has to tell whether it was done.
     */
    fun needsSignedStockFirst(info: DeviceInfo?, lastFlashed: String?): Boolean =
        info?.needsMiHomeLogin == true && info.hardwareRevision?.take(4) in setOf("B1.5", "B1.6") &&
            lastFlashed?.startsWith(SIGNED_STOCK_VERSION) != true

    /** [blockedReason] is set when there is no option that is known to fit. */
    data class StockChoice(val options: List<FirmwareOption>, val blockedReason: String? = null)

    /**
     * Follows the table in pvvx's firmware.json. The B1.6 from 2025 has different hardware and calls
     * itself "B1.1"; pvvx only recognises it since v5.6, so older versions can't be trusted on this.
     */
    fun stockFor(info: DeviceInfo?, table: StockTable = options.value.stock): StockChoice {
        fun blocked(reason: String) = StockChoice(emptyList(), reason)
        val hardware = info?.hardwareRevision?.take(4)
        // Behind the known versions, so the preselected one stays a version that is known to work.
        fun choice(vararg known: FirmwareOption) = StockChoice(known.toList() + table.newForHardware[hardware].orEmpty())
        return when {
            info == null -> blocked("The hardware version has not been read yet.")
            info.running == RunningFirmware.ATC1441 ->
                blocked("Hardware unknown with ATC1441 firmware. Flash pvvx first.")
            info.needsMiHomeLogin ->
                if (hardware == "B1.1") blocked("There is no signed stock firmware for this hardware.") else StockChoice(listOf(stock0159Signed) + table.newSigned[hardware].orEmpty())
            info.running == RunningFirmware.PVVX && (parseVersion(info.softwareRevision) ?: 0) < 5006 ->
                blocked("This pvvx version is too old to be sure of the hardware. Flash the newest first.")
            hardware == "B1.4" -> choice(stock0130, stock0109)
            hardware in setOf("B1.5", "B1.6", "B1.7", "B1.9", "B2.0") -> choice(stock0130)
            hardware == "B1.1" -> choice(stock0159New)
            else -> blocked("Unknown hardware version (${hardware ?: "not reported"}), no stock firmware known.")
        }
    }
}
