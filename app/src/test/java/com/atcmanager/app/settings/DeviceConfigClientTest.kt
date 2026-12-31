package com.atcmanager.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class DeviceConfigClientTest {
    @Test
    fun `service and characteristic expand 16-bit UUIDs into the Bluetooth base UUID`() {
        assertEquals(UUID.fromString("00001f10-0000-1000-8000-00805f9b34fb"), DeviceConfigClient.SETTINGS_SERVICE_UUID)
        assertEquals(UUID.fromString("00001f1f-0000-1000-8000-00805f9b34fb"), DeviceConfigClient.SETTINGS_CHARACTERISTIC_UUID)
    }

    @Test
    fun `parses config response fields at their documented offsets`() {
        // [0]=0x55 [1]=ver [2]=flg(advType=1 -> pvvx custom, tempF bit4=0) [3]=flg2 [4]=flg3 [5]=eventAdvCnt
        // [6]=advInterval(x62.5ms)=8 -> 500ms [7]=measureInterval=10 [8]=txPower [9]=connLatency [10]=minStepLcd [11]=hwVer [12]=avgMeasurements
        val response = byteArrayOf(0x55, 0x31, 0x01, 0x00, 0x00, 0x00, 0x08, 0x0A, 0x00, 0x00, 0x00, 0x03, 0x01)
        val config = DeviceConfigClient.parseConfigResponse(response)
        assertEquals(1, config.advertisingType)
        assertFalse(config.temperatureInFahrenheit)
        assertEquals(500, config.advertisingIntervalMs)
        assertEquals(10, config.measureIntervalMultiplier)
        assertEquals(3, config.hwVersion)
    }

    @Test
    fun `set config request round-trips the raw cfg_t bytes unchanged`() {
        val response = byteArrayOf(0x55, 0x31, 0x01, 0x00, 0x00, 0x00, 0x08, 0x0A, 0x00, 0x00, 0x00, 0x03, 0x01)
        val config = DeviceConfigClient.parseConfigResponse(response)
        val request = DeviceConfigClient.buildSetConfigRequest(config)
        assertEquals(0x55, request[0].toInt())
        assertEquals(response.drop(2), request.drop(1))
    }

    @Test
    fun `toggling a flag only touches its own bit`() {
        val response = byteArrayOf(0x55, 0x31, 0x01, 0x00, 0x00, 0x00, 0x08, 0x0A, 0x00, 0x00, 0x00, 0x03, 0x01)
        val config = DeviceConfigClient.parseConfigResponse(response)
        val updated = config.withTemperatureInFahrenheit(true)
        assertTrue(updated.temperatureInFahrenheit)
        assertEquals(config.advertisingType, updated.advertisingType)
        assertEquals(config.comfortSmileyEnabled, updated.comfortSmileyEnabled)
    }

    @Test
    fun `builds a PIN request as command byte plus 4-byte little-endian pin`() {
        val request = DeviceConfigClient.buildSetPinRequest(123456)
        assertEquals(0x70, request[0].toInt())
        assertEquals(123456, (request[1].toInt() and 0xFF) or ((request[2].toInt() and 0xFF) shl 8) or ((request[3].toInt() and 0xFF) shl 16) or ((request[4].toInt() and 0xFF) shl 24))
    }

    @Test
    fun `pin response status 1 means success`() {
        assertTrue(DeviceConfigClient.parsePinResponse(byteArrayOf(0x70, 0x01)))
    }

    @Test
    fun `builds a calibration request with k and z factors as fixed-point x100 values`() {
        // temp_k=1.00 -> 100, humi_k=1.00 -> 100, temp_z=+0.50C -> 50, humi_z=-1.00% -> -100
        val request = DeviceConfigClient.buildSetCalibrationRequest(tempK = 1.0, humiK = 1.0, tempZ = 0.5, humiZ = -1.0)
        assertEquals(0x25, request[0].toInt())
        assertEquals(13, request.size)
    }

    @Test
    fun `parses calibration response k and z factors back into decimal values`() {
        val request = DeviceConfigClient.buildSetCalibrationRequest(tempK = 1.0, humiK = 1.0, tempZ = 0.5, humiZ = -1.0)
        val response = byteArrayOf(0x25) + request.copyOfRange(1, 13) + byteArrayOf(0, 0, 0, 0, 0, 0)
        val calibration = DeviceConfigClient.parseCalibrationResponse(response)
        assertEquals(1.0, calibration.tempK, 0.001)
        assertEquals(0.5, calibration.tempZ, 0.001)
        assertEquals(-1.0, calibration.humiZ, 0.001)
    }
}
