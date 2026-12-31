package com.atcmanager.app.registry

import kotlin.math.roundToInt
import com.atcmanager.app.ble.advertising.ParsedReading
import com.atcmanager.app.ota.DeviceInfo
import com.atcmanager.app.ota.RunningFirmware
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class DeviceRepository(private val dao: DeviceDao) {
    fun observeAll(): Flow<List<DeviceEntity>> = dao.observeAll()
    fun observe(mac: String): Flow<DeviceEntity?> = dao.observeAll().map { list -> list.firstOrNull { it.mac == mac } }

    suspend fun upsertFromReading(mac: String, reading: ParsedReading, bleName: String? = null, now: Long = System.currentTimeMillis()) {
        writeLock.withLock { storeReading(mac, reading, bleName, now) }
    }

    private suspend fun storeReading(mac: String, reading: ParsedReading, bleName: String?, now: Long) {
        val existing = dao.get(mac)
        // Flashed elsewhere (e.g. with the web tools): what it broadcasts no longer fits what was read.
        val running = existing?.let { runningFirmware(it) }
        val outdated = when (running) {
            null -> false
            RunningFirmware.STOCK -> reading !is ParsedReading.XiaomiOriginal
            else -> reading is ParsedReading.XiaomiOriginal && bleName?.startsWith("LYWSD03") == true
        }
        val stateLabel = when (reading) {
            is ParsedReading.XiaomiOriginal -> existing?.stateLabel?.takeIf { it != "discovered" } ?: DeviceState.toLabel(DeviceState.Identified(original = true))
            is ParsedReading.Atc, is ParsedReading.Bthome -> existing?.stateLabel?.takeIf { it != "discovered" } ?: DeviceState.toLabel(DeviceState.AlreadyCustom)
        }
        val (temp, humi, batt) = when (reading) {
            is ParsedReading.Atc -> Triple(reading.temperatureC, reading.humidityPct, reading.batteryPct)
            is ParsedReading.Bthome -> if (reading.encrypted) Triple(null, null, existing?.lastBatteryPct) // old values would look current
            else Triple(
                // pvvx spreads its BTHome values over alternating packets.
                reading.fields[0x02] as? Double ?: existing?.lastTemperatureC,
                (reading.fields[0x03] as? Double)?.roundToInt() ?: existing?.lastHumidityPct,
                reading.fields[0x01] as? Int ?: existing?.lastBatteryPct
            )
            is ParsedReading.XiaomiOriginal -> Triple(existing?.lastTemperatureC, existing?.lastHumidityPct, existing?.lastBatteryPct)
        }
        dao.upsert(
            DeviceEntity(
                mac = mac,
                displayName = existing?.displayName ?: mac,
                bleName = bleName ?: existing?.bleName,
                hver = existing?.hver,
                firmwareVersion = existing?.firmwareVersion,
                flashedFirmwareLabel = existing?.flashedFirmwareLabel,
                lastTemperatureC = temp,
                lastHumidityPct = humi,
                lastBatteryPct = batt,
                stateLabel = stateLabel,
                lastSeenEpochMs = now,
                hardwareRevision = existing?.hardwareRevision,
                firmwareRevision = existing?.firmwareRevision,
                softwareRevision = existing?.softwareRevision,
                runningFirmware = existing?.runningFirmware,
                infoReadEpochMs = existing?.infoReadEpochMs?.takeIf { !outdated }
            )
        )
    }

    suspend fun updateState(mac: String, state: DeviceState) = change(mac) { it.copy(stateLabel = DeviceState.toLabel(state)) }

    /** Only used in this app; a blank [name] brings back the sensor's own name. */
    suspend fun rename(mac: String, name: String) = change(mac) { it.copy(displayName = name.trim().ifEmpty { mac }) }

    /** Also for a sensor this phone hasn't seen yet. */
    suspend fun importName(mac: String, name: String) {
        writeLock.withLock {
            if (dao.get(mac) == null) dao.upsert(
                DeviceEntity(mac, mac, null, null, null, null, null, null, null, stateLabel = "discovered", lastSeenEpochMs = 0)
            )
        }
        rename(mac, name)
    }

    suspend fun updateFlashedFirmwareLabel(mac: String, label: String?) = change(mac) { it.copy(flashedFirmwareLabel = label) }

    /** Remembers what the sensor reported, and corrects a status that no longer matches it. */
    suspend fun saveDeviceInfo(mac: String, info: DeviceInfo, now: Long = System.currentTimeMillis()) {
        if (!info.isComplete) return
        change(mac) {
            val state = when (val known = DeviceState.fromLabel(it.stateLabel)) {
                is DeviceState.Activated, is DeviceState.Flashing ->
                    if (info.running == RunningFirmware.STOCK) DeviceState.Activated else DeviceState.AlreadyCustom
                is DeviceState.Flashed -> if (info.running == RunningFirmware.STOCK) DeviceState.Identified(original = true) else known
                else -> if (info.running == RunningFirmware.STOCK) DeviceState.Identified(original = true) else DeviceState.AlreadyCustom
            }
            it.copy(
                // pvvx puts its version in the software revision; its firmware revision is just a URL.
                firmwareVersion = if (info.running == RunningFirmware.PVVX) info.softwareRevision else info.firmwareRevision,
                hardwareRevision = info.hardwareRevision,
                firmwareRevision = info.firmwareRevision,
                softwareRevision = info.softwareRevision,
                runningFirmware = info.running?.name,
                infoReadEpochMs = now,
                stateLabel = DeviceState.toLabel(state)
            )
        }
    }

    /** After flashing: the remembered info describes the previous firmware. */
    suspend fun invalidateDeviceInfo(mac: String) = change(mac) { it.copy(infoReadEpochMs = null) }

    suspend fun getDeviceInfo(mac: String): DeviceInfo? = dao.get(mac)?.takeIf { it.infoReadEpochMs != null }?.let {
        DeviceInfo(it.hardwareRevision, it.firmwareRevision, it.softwareRevision, runningFirmware(it))
    }

    private suspend fun change(mac: String, edit: (DeviceEntity) -> DeviceEntity) = writeLock.withLock {
        dao.get(mac)?.let { dao.upsert(edit(it)) } ?: Unit
    }

    suspend fun getState(mac: String): DeviceState? = dao.get(mac)?.let { DeviceState.fromLabel(it.stateLabel) }

    suspend fun getBatteryPct(mac: String): Int? = dao.get(mac)?.lastBatteryPct

    suspend fun getFlashedFirmwareLabel(mac: String): String? = dao.get(mac)?.flashedFirmwareLabel

    companion object {
        // Every change is read-modify-write, and readings arrive while device info is being saved.
        private val writeLock = Mutex()
        private const val INFO_MAX_AGE_MS = 24 * 60 * 60_000L

        private fun runningFirmware(device: DeviceEntity) = RunningFirmware.entries.firstOrNull { it.name == device.runningFirmware }

        fun needsInfoRead(device: DeviceEntity, now: Long): Boolean =
            device.infoReadEpochMs == null || now - device.infoReadEpochMs > INFO_MAX_AGE_MS
    }
}
