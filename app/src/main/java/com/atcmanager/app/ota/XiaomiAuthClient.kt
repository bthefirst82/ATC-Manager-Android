package com.atcmanager.app.ota

import android.bluetooth.BluetoothGattCharacteristic
import com.atcmanager.app.ble.BleGattClient
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.withTimeout
import java.util.UUID

/**
 * Real Xiaomi "MiBeacon"/Mijia BLE pairing handshake (ECDH P-256 + HKDF-SHA256 + AES-CCM),
 * ported from `miAuthorization()` / `sendRegister()` / `sendLogin()` / `makeSharedKey()` /
 * `deriveTheKey()` / `do_login_generate()` in TelinkMiFlasher.html
 * (https://pvvx.github.io/ATC_MiThermometer/TelinkMiFlasher.html) - this is what the "Do
 * Activation" button on the official web flasher does before OTA writes actually take effect on
 * a stock-firmware device. Confirmed on real hardware: without this, the OTA characteristic
 * happily accepts every packet and the transfer "completes", but the bootloader never actually
 * swaps to the new image, because the device was never unlocked.
 *
 * Two device response shapes exist in the reference implementation at several points (whether the
 * device's data arrives in one BLE write or is split across two) - both are handled below,
 * mirroring the JS state machine's parallel branches exactly.
 */
object XiaomiAuthClient {
    val SERVICE_UUID: UUID = expand16(0xfe95)
    val STATUS_CHARACTERISTIC_UUID: UUID = expand16(0x0010) // enc_10: status in, unlock trigger out
    val COMMAND_CHARACTERISTIC_UUID: UUID = expand16(0x0019) // enc_19: key exchange / login data

    private fun expand16(short: Int): UUID =
        UUID.fromString("0000%04x-0000-1000-8000-00805f9b34fb".format(short))

    private fun bytes(vararg ints: Int): ByteArray = ByteArray(ints.size) { ints[it].toByte() }
    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    class ActivationFailedException(message: String) : Exception(message)

    class LoginProofs(val expectedFromDevice: ByteArray, val toSend: ByteArray)

    internal fun loginProofs(token: ByteArray, ownRandom: ByteArray, deviceRandom: ByteArray): LoginProofs {
        val salt = ownRandom + deviceRandom
        val derived = MiCrypto.hkdfSha256(token, salt, "mible-login-info".toByteArray(Charsets.US_ASCII), 64)
        return LoginProofs(
            expectedFromDevice = MiCrypto.hmacSha256(derived.copyOfRange(0, 16), deviceRandom + ownRandom),
            toSend = MiCrypto.hmacSha256(derived.copyOfRange(16, 32), salt)
        )
    }

    data class Result(val deviceKnownId: ByteArray, val token: ByteArray, val bindKey: ByteArray)

    /**
     * Registers (unlocks) the device, then immediately logs in with the freshly derived token -
     * matching the reference tool's sendLogin() being auto-triggered by a REG_SUCCESS status.
     * Throws on failure/timeout; a successful return means the device is unlocked and the OTA
     * service will now actually accept a firmware swap.
     */
    suspend fun activate(gattClient: BleGattClient): Result {
        gattClient.connect()
        return session(gattClient) { register().also { login(it.token) } }
    }

    /** Logs in with an existing Mi Token. Only valid for the current connection. */
    suspend fun login(gattClient: BleGattClient, token: ByteArray) = session(gattClient) { login(token) }

    private suspend fun <T> session(gattClient: BleGattClient, block: suspend Session.() -> T): T = coroutineScope {
        val gatt = gattClient.connectIfNeeded()
        val service = requireNotNull(gatt.getService(SERVICE_UUID)) {
            "Xiaomi service (0xfe95) not found - device isn't Mi-compatible stock firmware, or is already unlocked"
        }
        val statusChar = requireNotNull(service.getCharacteristic(STATUS_CHARACTERISTIC_UUID)) { "Status characteristic (0x0010) not found" }
        val cmdChar = requireNotNull(service.getCharacteristic(COMMAND_CHARACTERISTIC_UUID)) { "Command characteristic (0x0019) not found" }

        // A single persistent channel collecting both characteristics for the whole handshake -
        // confirmed on real hardware that the device can burst 3-4 notifications faster than a
        // fresh `flow.first()` re-subscription can keep up with, silently dropping the ones that
        // land in the gap between one first() call returning and the next one re-subscribing.
        // produceIn starts one collector immediately and buffers everything it sees from then on.
        val statusFlow = gattClient.notifications(statusChar).map { true to it }
        val cmdFlow = gattClient.notifications(cmdChar).map { false to it }
        val events: ReceiveChannel<Pair<Boolean, ByteArray>> = merge(statusFlow, cmdFlow).buffer(64).produceIn(this)
        try {
            Session(gattClient, statusChar, cmdChar, events).block()
        } finally {
            events.cancel() // the collector never ends by itself and would keep this scope waiting forever
        }
    }

    private class Session(
        private val gattClient: BleGattClient,
        private val statusChar: BluetoothGattCharacteristic,
        private val cmdChar: BluetoothGattCharacteristic,
        private val events: ReceiveChannel<Pair<Boolean, ByteArray>>
    ) {
        private suspend fun next(): Pair<Boolean, ByteArray> = events.receive()

        suspend fun register(): Result {
            val keyPair = MiCrypto.generateEcdhKeyPair()
            val ownPublicKeyBody = MiCrypto.exportRawPublicKey(keyPair.public).copyOfRange(1, 65) // strip 0x04 prefix, 64 bytes X||Y

            var isActivated = false
            var deviceKnownId = ByteArray(0)
            var deviceNewId = ByteArray(0)
            var devicePublicKeyBody = ByteArray(0)
            var miWriteDid = ByteArray(0)
            var token = ByteArray(0)
            var bindKey = ByteArray(0)
            var state = 0

            suspend fun startRegister() {
                gattClient.write(cmdChar, bytes(0x00, 0x00, 0x01, 0x00))
                delay(250)
                gattClient.write(statusChar, bytes(0x15, 0x00, 0x00, 0x00))
                state = 1
                gattClient.write(cmdChar, bytes(0x00, 0x00, 0x00, 0x03, 0x04, 0x00))
            }

            // --- Register: unlocks the device ---
            gattClient.write(statusChar, bytes(0xa2, 0x00, 0x00, 0x00))

            var registered = false
            withTimeout(30_000) {
                while (!registered) {
                    val (isStatus, value) = next()
                    if (isStatus) {
                        when {
                            value.size >= 1 && value[0] == 0x11.toByte() -> registered = true // REG_SUCCESS
                            value.size >= 1 && value[0] == 0x12.toByte() -> throw ActivationFailedException("Registration rejected by device")
                            value.size >= 1 && value[0] == 0x14.toByte() -> throw ActivationFailedException("Registration verify failed")
                        }
                        continue
                    }
                    when {
                        value.size >= 8 && value.copyOfRange(0, 8).contentEquals(bytes(0x00, 0x00, 0x02, 0x00, 0x01, 0x00, 0x00, 0x00)) -> {
                            deviceNewId = value.copyOfRange(8, value.size)
                            startRegister()
                        }
                        value.contentEquals(bytes(0x00, 0x00, 0x00, 0x00, 0x01, 0x00)) -> {
                            isActivated = false
                            gattClient.write(cmdChar, bytes(0x00, 0x00, 0x01, 0x01))
                        }
                        value.contentEquals(bytes(0x00, 0x00, 0x00, 0x00, 0x02, 0x00)) -> {
                            isActivated = true
                            gattClient.write(cmdChar, bytes(0x00, 0x00, 0x01, 0x01))
                        }
                        isActivated && state == 0 && value.size >= 2 && value[0] == 0x01.toByte() && value[1] == 0x00.toByte() -> {
                            deviceKnownId = value.copyOfRange(2, value.size)
                        }
                        isActivated && state == 0 && value.size >= 2 && value[0] == 0x02.toByte() && value[1] == 0x00.toByte() -> {
                            deviceKnownId += value.copyOfRange(2, value.size)
                            deviceNewId = deviceKnownId.copyOfRange(minOf(4, deviceKnownId.size), deviceKnownId.size)
                            startRegister()
                        }
                        // Confirmed on real hardware: this device (a recent 2025-vintage firmware
                        // build) sends a single "0100"-prefixed device-ID chunk here even though
                        // is_activated is false - the reference JS only captures this shape under
                        // is_activated==true (device_known_id), and under false just treats a fixed
                        // "010001000000" as a content-free trigger. Neither matches: this carries a
                        // real (short, single-chunk) device ID that must be captured as deviceNewId,
                        // not discarded - an earlier version of this branch ignored the payload
                        // entirely, leaving deviceNewId empty and producing a garbage (0-byte
                        // plaintext) AES-CCM output the device silently rejected.
                        value.size == 6 && value[0] == 0x01.toByte() && value[1] == 0x00.toByte() -> {
                            deviceNewId = value.copyOfRange(2, value.size)
                            startRegister()
                        }
                        state == 1 && value.contentEquals(bytes(0x00, 0x00, 0x01, 0x01)) -> {
                            state = 2
                            gattClient.write(cmdChar, bytes(0x01, 0x00) + ownPublicKeyBody.copyOfRange(0, 18))
                            gattClient.write(cmdChar, bytes(0x02, 0x00) + ownPublicKeyBody.copyOfRange(18, 36))
                            gattClient.write(cmdChar, bytes(0x03, 0x00) + ownPublicKeyBody.copyOfRange(36, 54))
                            gattClient.write(cmdChar, bytes(0x04, 0x00) + ownPublicKeyBody.copyOfRange(54, 64))
                        }
                        value.contentEquals(bytes(0x00, 0x00, 0x00, 0x03, 0x04, 0x00)) -> gattClient.write(cmdChar, bytes(0x00, 0x00, 0x01, 0x01))
                        state == 2 && value.size >= 2 && value[0] == 0x01.toByte() && value[1] == 0x00.toByte() -> devicePublicKeyBody = value.copyOfRange(2, value.size)
                        state == 2 && value.size >= 2 && value[0] == 0x02.toByte() && value[1] == 0x00.toByte() -> devicePublicKeyBody += value.copyOfRange(2, value.size)
                        state == 2 && value.size >= 2 && value[0] == 0x03.toByte() && value[1] == 0x00.toByte() -> devicePublicKeyBody += value.copyOfRange(2, value.size)
                        state == 2 && value.size >= 2 && value[0] == 0x04.toByte() && value[1] == 0x00.toByte() -> {
                            devicePublicKeyBody += value.copyOfRange(2, value.size)
                            gattClient.write(cmdChar, bytes(0x00, 0x00, 0x01, 0x00))
                            // makeSharedKey() + deriveTheKey()
                            val devicePublicKey = MiCrypto.importRawPublicKey(byteArrayOf(0x04) + devicePublicKeyBody)
                            val sharedSecret = MiCrypto.deriveSharedSecret(keyPair.private, devicePublicKey)
                            val derived = MiCrypto.hkdfSha256(sharedSecret, null, "mible-setup-info".toByteArray(Charsets.US_ASCII), 64)
                            token = derived.copyOfRange(0, 12)
                            bindKey = derived.copyOfRange(12, 28)
                            val bindA = derived.copyOfRange(28, 44)
                            val nonce = bytes(0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17, 0x18, 0x19, 0x1A, 0x1B)
                            // AAD is the ASCII decode of sjcl hex "6465764944" = "devID" (capital ID) -
                            // confirmed byte-for-byte from the reference deriveTheKey(); AES-CCM AAD is
                            // case-sensitive, so "devId" silently authenticates against the wrong tag.
                            miWriteDid = MiCrypto.aesCcmEncrypt(bindA, nonce, "devID".toByteArray(Charsets.US_ASCII), deviceNewId, 4)
                            gattClient.write(cmdChar, bytes(0x00, 0x00, 0x00, 0x00, 0x02, 0x00))
                        }
                        state == 2 && value.contentEquals(bytes(0x00, 0x00, 0x01, 0x01)) -> {
                            state = 3
                            gattClient.write(cmdChar, bytes(0x01, 0x00) + miWriteDid.take(18).toByteArray())
                            gattClient.write(cmdChar, bytes(0x02, 0x00) + miWriteDid.drop(18).toByteArray())
                        }
                        state == 3 && value.contentEquals(bytes(0x00, 0x00, 0x01, 0x00)) -> {
                            state = 0
                            gattClient.write(statusChar, bytes(0x13, 0x00, 0x00, 0x00))
                        }
                    }
                }
            }

            return Result(deviceNewId, token, bindKey)
        }

        suspend fun login(token: ByteArray) {
            val miRandomKey = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
            var miRandomKeyRecv = ByteArray(0)
            var expectedDeviceInfos = ByteArray(0)
            var miDeviceInfoSend = ByteArray(0)
            var miDeviceInfoRecv = ByteArray(0)
            var state = 0

            fun checkDeviceProof() {
                if (!expectedDeviceInfos.contentEquals(miDeviceInfoRecv)) throw ActivationFailedException("the Mi Token does not belong to this sensor")
            }

            fun generateLoginInfo() {
                val proofs = loginProofs(token, miRandomKey, miRandomKeyRecv)
                expectedDeviceInfos = proofs.expectedFromDevice
                miDeviceInfoSend = proofs.toSend
            }

            gattClient.write(statusChar, bytes(0x24, 0x00, 0x00, 0x00))
            gattClient.write(cmdChar, bytes(0x00, 0x00, 0x00, 0x0b, 0x01, 0x00))

            var loggedIn = false
            withTimeout(20_000) {
                while (!loggedIn) {
                    val (isStatus, value) = next()
                    if (isStatus) {
                        when {
                            value.size >= 1 && value[0] == 0xe0.toByte() -> throw ActivationFailedException("the sensor is not registered yet")
                            value.size >= 1 && (value[0] == 0x21.toByte() || value[0] == 0xe2.toByte()) -> loggedIn = true // LOG_SUCCESS / repeat-login-ok
                            value.size >= 1 && (value[0] == 0x22.toByte() || value[0] == 0x23.toByte() || value[0] == 0xe1.toByte()) ->
                                throw ActivationFailedException("Login rejected by device")
                        }
                        continue
                    }
                    when {
                        state == 0 && value.contentEquals(bytes(0x00, 0x00, 0x01, 0x01)) -> {
                            state = 1
                            gattClient.write(cmdChar, bytes(0x01, 0x00) + miRandomKey)
                        }
                        state == 1 && value.contentEquals(bytes(0x00, 0x00, 0x00, 0x0d, 0x01, 0x00)) -> {
                            state = 2
                            gattClient.write(cmdChar, bytes(0x00, 0x00, 0x01, 0x01))
                        }
                        state == 1 && value.size >= 4 && value.copyOfRange(0, 4).contentEquals(bytes(0x00, 0x00, 0x02, 0x0d)) -> {
                            state = 12
                            miRandomKeyRecv = value.copyOfRange(4, value.size)
                            generateLoginInfo()
                            gattClient.write(cmdChar, bytes(0x00, 0x00, 0x03, 0x00))
                        }
                        state == 2 && value.size >= 2 && value[0] == 0x01.toByte() && value[1] == 0x00.toByte() -> {
                            state = 3
                            miRandomKeyRecv = value.copyOfRange(2, value.size)
                            generateLoginInfo()
                            gattClient.write(cmdChar, bytes(0x00, 0x00, 0x01, 0x00))
                        }
                        state == 3 && value.contentEquals(bytes(0x00, 0x00, 0x00, 0x0c, 0x02, 0x00)) -> {
                            state = 4
                            gattClient.write(cmdChar, bytes(0x00, 0x00, 0x01, 0x01))
                        }
                        state == 12 && value.size >= 4 && value.copyOfRange(0, 4).contentEquals(bytes(0x00, 0x00, 0x02, 0x0c)) -> {
                            state = 13
                            miDeviceInfoRecv = value.copyOfRange(4, value.size)
                            gattClient.write(cmdChar, bytes(0x00, 0x00, 0x03, 0x00))
                            checkDeviceProof()
                            gattClient.write(cmdChar, bytes(0x00, 0x00, 0x00, 0x0a, 0x01, 0x00))
                        }
                        state == 4 && value.size >= 2 && value[0] == 0x01.toByte() && value[1] == 0x00.toByte() -> {
                            state = 5
                            miDeviceInfoRecv = value.copyOfRange(2, value.size)
                        }
                        state == 5 && value.size >= 2 && value[0] == 0x02.toByte() && value[1] == 0x00.toByte() -> {
                            state = 6
                            miDeviceInfoRecv += value.copyOfRange(2, value.size)
                            checkDeviceProof()
                            gattClient.write(cmdChar, bytes(0x00, 0x00, 0x01, 0x00))
                            gattClient.write(cmdChar, bytes(0x00, 0x00, 0x00, 0x0a, 0x02, 0x00))
                        }
                        state == 6 && value.contentEquals(bytes(0x00, 0x00, 0x01, 0x01)) -> {
                            state = 7
                            gattClient.write(cmdChar, bytes(0x01, 0x00) + miDeviceInfoSend.take(18).toByteArray())
                            gattClient.write(cmdChar, bytes(0x02, 0x00) + miDeviceInfoSend.drop(18).toByteArray())
                        }
                        state == 13 && value.contentEquals(bytes(0x00, 0x00, 0x01, 0x01)) -> {
                            state = 14
                            gattClient.write(cmdChar, bytes(0x01, 0x00) + miDeviceInfoSend)
                        }
                        state == 14 && value.contentEquals(bytes(0x00, 0x00, 0x01, 0x00)) -> {
                            state = 0
                            // Device now sends the terminal LOG_SUCCESS status on statusChar; keep waiting.
                        }
                    }
                }
            }
        }
    }
}
