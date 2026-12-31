package com.atcmanager.app.settings

import android.bluetooth.BluetoothGattCharacteristic
import com.atcmanager.app.ble.BleGattClient
import com.atcmanager.app.ota.RunningFirmware
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** Reads and changes the settings of one pvvx sensor. */
class SettingsLink(private val gattClient: BleGattClient) {
    private suspend fun settingsCharacteristic(): BluetoothGattCharacteristic {
        val gatt = gattClient.connectIfNeeded()
        check(RunningFirmware.detect(gatt) == RunningFirmware.PVVX) {
            "this sensor doesn't run pvvx firmware. Flash it first."
        }
        return gatt.getService(DeviceConfigClient.SETTINGS_SERVICE_UUID)
            .getCharacteristic(DeviceConfigClient.SETTINGS_CHARACTERISTIC_UUID)
    }

    // The value of this characteristic *is* the config message (0x55, version,
    // cfg_t): pvvx fills my_RxTx_Data at boot and TelinkMiFlasher.html reads it.
    suspend fun readConfig(): ByteArray = gattClient.exclusive {
        gattClient.retryWhenDropped {
            val characteristic = settingsCharacteristic() // connecting has its own, longer limit
            withTimeout(10_000) { gattClient.read(characteristic) }
        }
    }

    // Subscribe before writing (the flow has no replay) and repeat the command
    // until answered: the firmware drops notifications it can't send right away.
    // All commands used here are safe to repeat.
    suspend fun command(request: ByteArray): ByteArray = gattClient.exclusive {
        coroutineScope {
            val characteristic = settingsCharacteristic()
            val responses = withTimeout(10_000) { gattClient.notifications(characteristic) }.buffer(16).produceIn(this)
            // A reset (0x56) is answered with a config message (0x55).
            val expectedId = if (request[0] == 0x56.toByte()) 0x55.toByte() else request[0]
            var answer: ByteArray? = null
            // Erasing the history takes a while; don't start it again meanwhile.
            val erasing = request[0] == DeviceCommands.HISTORY_CLEAR.toByte()
            for (attempt in 1..if (erasing) 1 else 4) {
                withTimeout(10_000) { gattClient.write(characteristic, request) }
                answer = withTimeoutOrNull(if (erasing) 20_000L else 2_500L) {
                    var response = responses.receive()
                    while (response.firstOrNull() != expectedId) response = responses.receive()
                    response
                }
                if (answer != null) break
            }
            responses.cancel()
            checkNotNull(answer) { "the sensor did not answer" }
        }
    }

    suspend fun readHistory(count: Int): List<HistoryRecord> = gattClient.exclusive {
        coroutineScope {
            val characteristic = settingsCharacteristic()
            val responses = withTimeout(10_000) { gattClient.notifications(characteristic) }.buffer(Channel.UNLIMITED).produceIn(this)
            try {
                readWholeHistory(count) { after, last ->
                    withTimeout(10_000) { gattClient.write(characteristic, DeviceCommands.getHistory(last, after)) }
                    buildMap {
                        while (true) {
                            // The message that marks the end can get lost too.
                            val message = withTimeoutOrNull(8_000) { responses.receive() }
                            if (message == null) {
                                check(isNotEmpty() && gattClient.isReady) { "the connection was lost" }
                                break
                            }
                            if (message.firstOrNull() != DeviceCommands.HISTORY.toByte()) continue
                            val record = DeviceCommands.parseHistory(message) ?: break
                            put(DeviceCommands.historyIndex(message), record)
                        }
                    }
                }
            } finally {
                responses.cancel()
            }
        }
    }
}
