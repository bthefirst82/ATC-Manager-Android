package com.atcmanager.app.ota

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import com.atcmanager.app.settings.DeviceConfigClient

/**
 * Identifies the firmware from the GATT table. Both custom forks expose 0x1f10/0x1f1f, but only
 * pvvx declares READ on it (app_att.c: pvvx READ|NOTIFY|WRITE_NO_RSP, atc1441 NOTIFY|WRITE_NO_RSP).
 * atc1441 never answers commands on it, so settings can't be read back from that firmware.
 */
enum class RunningFirmware {
    STOCK, ATC1441, PVVX;

    companion object {
        fun detect(gatt: BluetoothGatt): RunningFirmware = fromProperties(
            gatt.getService(DeviceConfigClient.SETTINGS_SERVICE_UUID)
                ?.getCharacteristic(DeviceConfigClient.SETTINGS_CHARACTERISTIC_UUID)?.properties
        )

        fun fromProperties(settingsProperties: Int?): RunningFirmware = when {
            settingsProperties == null -> STOCK
            settingsProperties and BluetoothGattCharacteristic.PROPERTY_READ != 0 -> PVVX
            else -> ATC1441
        }
    }
}
