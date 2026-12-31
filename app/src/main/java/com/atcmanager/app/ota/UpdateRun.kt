package com.atcmanager.app.ota

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException

data class UpdateTarget(val mac: String, val batteryPct: Int?)

enum class UpdateStep { WAITING, BUSY, DONE, SKIPPED, FAILED }

data class UpdateStatus(val step: UpdateStep, val text: String)

/** One sensor at a time. Skips what can't be started, and stops at the first real failure. */
suspend fun runUpdates(
    targets: List<UpdateTarget>, show: (mac: String, UpdateStatus) -> Unit, update: suspend (mac: String, onStatus: (String) -> Unit) -> Unit
) {
    targets.forEach { show(it.mac, UpdateStatus(UpdateStep.WAITING, "Waiting")) }
    var stopped = false
    for (target in targets) {
        val battery = target.batteryPct
        val result = when {
            stopped -> UpdateStatus(UpdateStep.SKIPPED, "Not started")
            battery == null -> UpdateStatus(UpdateStep.SKIPPED, "Skipped: battery level unknown")
            battery <= FirmwareFlasher.MIN_BATTERY_PCT -> UpdateStatus(UpdateStep.SKIPPED, "Skipped: battery is at $battery%")
            else -> try {
                update(target.mac) { show(target.mac, UpdateStatus(UpdateStep.BUSY, it)) }
                UpdateStatus(UpdateStep.DONE, "Updated")
            } catch (e: NotUpdatedException) {
                UpdateStatus(UpdateStep.SKIPPED, "Skipped: ${e.message}")
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                stopped = true
                UpdateStatus(UpdateStep.FAILED, "Failed: ${if (e is TimeoutCancellationException) "the sensor did not answer" else e.message}")
            }
        }
        show(target.mac, result)
    }
}
