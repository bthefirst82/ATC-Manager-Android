package com.atcmanager.app.ota

import com.atcmanager.app.firmware.FirmwareCatalog
import com.atcmanager.app.firmware.FirmwareKind
import com.atcmanager.app.firmware.FirmwareSource
import com.atcmanager.app.firmware.parseVersion

/** What may be sent to a sensor, and whether it worked. */
object FlashRules {
    private const val MAX_STOCK_OTA_SIZE = 0x20000
    private val STOCK_VERSION = Regex("""\d+\.\d+\.\d+_\d+""")

    /** Why this firmware must not be sent, or null when it may. [info] has to come from the sensor itself. */
    fun refusal(info: DeviceInfo, kind: FirmwareKind, source: FirmwareSource, lastFlashed: String?): String? {
        if (!info.isComplete) return "the sensor's current firmware could not be read, try again"
        if (kind == FirmwareKind.ORIGINAL) {
            if (source is FirmwareSource.LocalFile) return null
            val allowed = FirmwareCatalog.stockFor(info)
            return if (allowed.options.any { it.source == source }) null else allowed.blockedReason ?: "this stock firmware does not fit the hardware"
        }
        return when {
            info.needsMiHomeLogin && info.hardwareRevision == null -> "the hardware version could not be read, try again"
            FirmwareCatalog.needsSignedStockFirst(info, lastFlashed) ->
                "hardware ${info.hardwareRevision} needs stock ${FirmwareCatalog.SIGNED_STOCK_VERSION} first"
            else -> null
        }
    }

    /** The bytes to send: stock 2.1.1_0159 only accepts signed images, up to a certain size. [signature] is a download, so only when needed. */
    suspend fun prepareImage(info: DeviceInfo, image: ByteArray, headerSize: Int, signature: suspend () -> ByteArray): ByteArray {
        if (!info.needsMiHomeLogin) return image
        val signed = if (FirmwareSignature.isPresent(image, headerSize)) image else FirmwareSignature.append(image, signature())
        check(signed.size <= MAX_STOCK_OTA_SIZE) { "this firmware is too large for the stock firmware to receive" }
        return signed
    }

    /** Why the flash can't be called successful, or null when it can. [label] is null for the user's own file. */
    fun resultProblem(kind: FirmwareKind, label: String?, before: DeviceInfo, after: DeviceInfo): String? {
        val stillRuns = "the sensor still runs ${after.softwareRevision ?: after.firmwareRevision ?: after.running}, the new firmware was not activated"
        if (!after.isComplete) return "the firmware version could not be read, so it is unclear whether it worked"
        if (kind == FirmwareKind.ORIGINAL) {
            val wanted = label?.let { STOCK_VERSION.find(it)?.value }
            val unchanged = before.running == RunningFirmware.STOCK && before.firmwareRevision == after.firmwareRevision
            return stillRuns.takeIf { after.running != RunningFirmware.STOCK || (unchanged && wanted != null && after.firmwareRevision?.startsWith(wanted) != true) }
        }
        if (label == null) return stillRuns.takeIf { after.running == RunningFirmware.STOCK } // any custom firmware will do
        return stillRuns.takeIf { after.running != RunningFirmware.PVVX || parseVersion(after.softwareRevision) != parseVersion(label) }
    }

    /** The signed stock version reports the same number as the one it replaces, so only the user can see whether it was installed. */
    fun onlyUserCanTell(kind: FirmwareKind, before: DeviceInfo, after: DeviceInfo): Boolean =
        kind == FirmwareKind.ORIGINAL && before.running == RunningFirmware.STOCK && before.firmwareRevision == after.firmwareRevision
}
