package com.atcmanager.app.settings

import java.util.UUID

object DeviceConfigClient {
    val SETTINGS_SERVICE_UUID: UUID = UUID.fromString("00001f10-0000-1000-8000-00805f9b34fb")
    val SETTINGS_CHARACTERISTIC_UUID: UUID = UUID.fromString("00001f1f-0000-1000-8000-00805f9b34fb")

    private const val CMD_CFG = 0x55
    private const val CMD_CFG_DEF = 0x56
    private const val CMD_PIN = 0x70
    private const val CMD_CALIBRATION = 0x25
    private const val CMD_CALIBRATION_DEF = 0x26

    // Response framing (src/app.c ble_send_cfg / src/cmd_parser.c): [0]=CMD_CFG [1]=protocol
    // VERSION [2..12]=the 11 raw bytes of cfg_t. Only VERSION >= 0x47 is supported (every
    // currently-published custom build) - that's the layout with flg3+event_adv_cnt instead of
    // the older signed temp/humi offset bytes.
    private const val CFG_HEADER_SIZE = 2
    private const val CFG_BODY_SIZE = 11

    /** CMD_ID_CFG_DEF: resets cfg_t to firmware defaults regardless of payload. */
    fun buildResetConfigRequest(): ByteArray = byteArrayOf(CMD_CFG_DEF.toByte())

    fun parseConfigResponse(bytes: ByteArray): DeviceConfig {
        require(bytes.size >= CFG_HEADER_SIZE + CFG_BODY_SIZE && (bytes[0].toInt() and 0xFF) == CMD_CFG) {
            "Not a 0x55 config response"
        }
        return DeviceConfig(bytes.toList().subList(CFG_HEADER_SIZE, CFG_HEADER_SIZE + CFG_BODY_SIZE), version = bytes[1].toInt() and 0xFF)
    }

    fun buildSetConfigRequest(config: DeviceConfig): ByteArray =
        byteArrayOf(CMD_CFG.toByte()) + config.bytes.toByteArray()

    fun buildSetPinRequest(pin: Int): ByteArray {
        require(pin in 0..999999) { "PIN must be 0..999999 (0 disables it)" }
        return byteArrayOf(
            CMD_PIN.toByte(),
            (pin and 0xFF).toByte(),
            ((pin ushr 8) and 0xFF).toByte(),
            ((pin ushr 16) and 0xFF).toByte(),
            ((pin ushr 24) and 0xFF).toByte()
        )
    }

    fun parsePinResponse(bytes: ByteArray): Boolean {
        require(bytes.size >= 2 && (bytes[0].toInt() and 0xFF) == CMD_PIN) { "Not a 0x70 pin response" }
        return (bytes[1].toInt() and 0xFF) <= 1 // 1 = stored, 0 = it already was this PIN, 3 = write error
    }

    /** temp_k/humi_k/temp_z/humi_z are fixed-point x100 in the wire format (src/sensor.h sensor_coef_t). */
    fun buildSetCalibrationRequest(tempK: Double, humiK: Double, tempZ: Double, humiZ: Double): ByteArray {
        val tempKFixed = Math.round(tempK * 100).toInt()
        val humiKFixed = Math.round(humiK * 100).toInt()
        val tempZFixed = Math.round(tempZ * 100).toInt()
        val humiZFixed = Math.round(humiZ * 100).toInt()
        return byteArrayOf(
            CMD_CALIBRATION.toByte(),
            (tempKFixed and 0xFF).toByte(), ((tempKFixed ushr 8) and 0xFF).toByte(),
            ((tempKFixed ushr 16) and 0xFF).toByte(), ((tempKFixed ushr 24) and 0xFF).toByte(),
            (humiKFixed and 0xFF).toByte(), ((humiKFixed ushr 8) and 0xFF).toByte(),
            ((humiKFixed ushr 16) and 0xFF).toByte(), ((humiKFixed ushr 24) and 0xFF).toByte(),
            (tempZFixed and 0xFF).toByte(), ((tempZFixed ushr 8) and 0xFF).toByte(),
            (humiZFixed and 0xFF).toByte(), ((humiZFixed ushr 8) and 0xFF).toByte()
        )
    }

    fun parseCalibrationResponse(bytes: ByteArray): DeviceCalibration {
        require(bytes.size >= 13 && (bytes[0].toInt() and 0xFF) in CMD_CALIBRATION..CMD_CALIBRATION_DEF) { "Not a 0x25 calibration response" }
        fun i32(offset: Int) = (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or ((bytes[offset + 3].toInt() and 0xFF) shl 24)
        fun i16(offset: Int) = ((bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)).toShort().toInt()
        return DeviceCalibration(
            tempK = i32(1) / 100.0,
            humiK = i32(5) / 100.0,
            tempZ = i16(9) / 100.0,
            humiZ = i16(11) / 100.0
        )
    }
}
