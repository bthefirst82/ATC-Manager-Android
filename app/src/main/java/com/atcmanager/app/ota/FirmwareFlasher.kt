package com.atcmanager.app.ota

import android.bluetooth.BluetoothGatt
import com.atcmanager.app.ble.BleGattClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

data class FlashProgress(val done: Int, val total: Int, val elapsedMs: Long, val remainingMs: Long)

/** Sends a firmware image and finds out what the sensor runs afterwards. [prepare] is called on every new connection. */
class FirmwareFlasher(
    private val gattClient: BleGattClient,
    private val log: (String) -> Unit,
    private val onBusy: (String) -> Unit,
    private val onProgress: (FlashProgress) -> Unit,
    private val prepare: suspend (BluetoothGatt) -> Unit = {}
) {
    // A Telink OTA session only lives as long as its connection, so a dropped transfer
    // can't be resumed: start over from block 0. The old firmware stays active until a
    // complete image has been verified by the bootloader, so a failed attempt is safe.
    suspend fun send(firmwareBytes: ByteArray) {
        var attempt = 1
        while (true) {
            try {
                gattClient.exclusive { withTimeout(15 * 60_000) { transfer(firmwareBytes) } }
                return
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                if (e is XiaomiAuthClient.ActivationFailedException || attempt >= MAX_ATTEMPTS) throw e
                attempt++
                log("Transfer interrupted (${e.message}), restarting (attempt $attempt/$MAX_ATTEMPTS)")
                onBusy("Connection lost, starting again (attempt $attempt of $MAX_ATTEMPTS)…")
                gattClient.disconnect()
                delay(3_000)
            }
        }
    }

    /** Same sequence as pvvx's TelinkOTA.html: everything in one connection, a read every 8 blocks. */
    private suspend fun transfer(firmwareBytes: ByteArray) {
        val gatt = gattClient.connectIfNeeded()
        prepare(gatt)
        val characteristic = requireNotNull(
            gatt.getService(TelinkOtaClient.OTA_SERVICE_UUID)
                ?.getCharacteristic(TelinkOtaClient.OTA_CHARACTERISTIC_UUID)
        ) { "OTA service not found" }
        gattClient.requestHighPriority()
        delay(500)
        for (start in TelinkOtaClient.buildActivationWrites()) gattClient.write(characteristic, start)
        delay(300)

        val packets = TelinkOtaClient.buildPackets(firmwareBytes)
        val startTimeMs = System.currentTimeMillis()
        var lastLoggedTenth = -1
        packets.forEachIndexed { index, packet ->
            check(gattClient.isReady) { "connection lost at block $index" }
            withTimeout(10_000) { gattClient.write(characteristic, packet) }
            val done = index + 1
            // Writes here are unacknowledged; the read makes sure the sensor has kept up.
            if (done % TelinkOtaClient.STATUS_READBACK_INTERVAL == 0 && done < packets.size) {
                withTimeout(10_000) { gattClient.read(characteristic) }
            }
            val elapsedMs = System.currentTimeMillis() - startTimeMs
            onProgress(FlashProgress(done, packets.size, elapsedMs, (elapsedMs.toDouble() / done * (packets.size - done)).toLong()))
            val tenth = done * 10 / packets.size
            if (tenth != lastLoggedTenth) {
                lastLoggedTenth = tenth
                log("Flash progress: ${tenth * 10}% ($done/${packets.size} blocks)")
            }
        }
        // The sensor verifies the image and reboots by itself; don't hang up on it before that.
        onBusy("Transfer complete. The sensor is restarting…")
        withTimeoutOrNull(10_000) { while (gattClient.isReady) delay(100) }
    }

    /** Reads from the sensor itself what it runs after [send]. The result can be incomplete. */
    suspend fun readResult(): DeviceInfo = gattClient.exclusive {
        onBusy("Transfer complete. Reconnecting to check the new firmware…")
        var lastError: Exception? = null
        var incomplete: DeviceInfo? = null
        repeat(6) {
            gattClient.disconnect()
            delay(3_000)
            try {
                withTimeout(20_000) { gattClient.connect() }
                val info = DeviceInfoClient.read(gattClient)
                if (info.isComplete || incomplete != null) return@exclusive info
                incomplete = info // the connection was poor: once more
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                lastError = e
            }
        }
        incomplete ?: throw IllegalStateException("could not reconnect to verify the result (${lastError?.message})")
    }

    companion object {
        private const val MAX_ATTEMPTS = 3
        const val MIN_BATTERY_PCT = 40 // flashing needs more than this
    }
}
