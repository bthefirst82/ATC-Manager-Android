package com.atcmanager.app.ble

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.ParcelUuid
import com.atcmanager.app.ble.advertising.AdvertisingParser
import com.atcmanager.app.ble.advertising.ParsedReading
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class ScanEvent(val mac: String, val reading: ParsedReading, val bleName: String?, val signalDbm: Int)

class ScannerService(private val adapter: BluetoothAdapter) {

    val isOn: Boolean get() = adapter.isEnabled

    /** Waits while Bluetooth is off, and starts again when it is turned back on. */
    @SuppressLint("MissingPermission")
    fun scan(): Flow<ScanEvent> = callbackFlow {
        var scanning = false
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val serviceData = result.scanRecord?.serviceData ?: return
                val byUuid16 = serviceData.entries.associate { (uuid, bytes) -> uuid.uuid16() to bytes }
                val reading = AdvertisingParser.parse(byUuid16) ?: return
                trySend(ScanEvent(result.device.address, reading, result.scanRecord?.deviceName, result.rssi))
            }

            override fun onScanFailed(errorCode: Int) {
                if (errorCode == SCAN_FAILED_ALREADY_STARTED) return
                launch {
                    delay(RETRY_MS)
                    scanning = false
                }
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        launch {
            while (true) {
                if (!adapter.isEnabled) {
                    scanning = false
                } else if (!scanning) {
                    scanning = try {
                        adapter.bluetoothLeScanner?.startScan(null, settings, callback) != null
                    } catch (e: IllegalStateException) {
                        false // turned off just now
                    }
                }
                delay(1_000)
            }
        }
        awaitClose {
            try {
                adapter.bluetoothLeScanner?.stopScan(callback)
            } catch (e: IllegalStateException) {
                // Bluetooth is off, so nothing is scanning
            }
        }
    }

    private companion object {
        const val RETRY_MS = 10_000L
    }

    private fun ParcelUuid.uuid16(): Int {
        val full = uuid.toString()
        return full.substring(4, 8).toInt(16)
    }
}
