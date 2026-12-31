package com.atcmanager.app.ota

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.util.UUID

class XiaomiAuthClientTest {
    @Test
    fun `service and characteristic UUIDs expand into the Bluetooth base UUID`() {
        assertEquals(UUID.fromString("0000fe95-0000-1000-8000-00805f9b34fb"), XiaomiAuthClient.SERVICE_UUID)
        assertEquals(UUID.fromString("00000010-0000-1000-8000-00805f9b34fb"), XiaomiAuthClient.STATUS_CHARACTERISTIC_UUID)
        assertEquals(UUID.fromString("00000019-0000-1000-8000-00805f9b34fb"), XiaomiAuthClient.COMMAND_CHARACTERISTIC_UUID)
    }
}

class MiCryptoTest {
    @Test
    fun `hmacSha256 matches RFC 4231 test case 2`() {
        val key = "Jefe".toByteArray(Charsets.US_ASCII)
        val message = "what do ya want for nothing?".toByteArray(Charsets.US_ASCII)
        val expected = "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"
        assertEquals(expected, MiCrypto.hmacSha256(key, message).toHex())
    }

    @Test
    fun `hkdfSha256 output length matches request and is deterministic`() {
        val ikm = ByteArray(32) { it.toByte() }
        val out1 = MiCrypto.hkdfSha256(ikm, null, "mible-setup-info".toByteArray(Charsets.US_ASCII), 64)
        val out2 = MiCrypto.hkdfSha256(ikm, null, "mible-setup-info".toByteArray(Charsets.US_ASCII), 64)
        assertEquals(64, out1.size)
        assertEquals(out1.toHex(), out2.toHex())
    }

    @Test
    fun `hkdfSha256 output changes with a different salt`() {
        val ikm = ByteArray(32) { it.toByte() }
        val info = "mible-login-info".toByteArray(Charsets.US_ASCII)
        val withSaltA = MiCrypto.hkdfSha256(ikm, byteArrayOf(1, 2, 3), info, 32)
        val withSaltB = MiCrypto.hkdfSha256(ikm, byteArrayOf(4, 5, 6), info, 32)
        assertNotEquals(withSaltA.toHex(), withSaltB.toHex())
    }

    @Test
    fun `ECDH shared secret matches from both sides`() {
        val alice = MiCrypto.generateEcdhKeyPair()
        val bob = MiCrypto.generateEcdhKeyPair()
        val alicePublicRaw = MiCrypto.exportRawPublicKey(alice.public)
        val bobPublicRaw = MiCrypto.exportRawPublicKey(bob.public)

        val secretFromAlice = MiCrypto.deriveSharedSecret(alice.private, MiCrypto.importRawPublicKey(bobPublicRaw))
        val secretFromBob = MiCrypto.deriveSharedSecret(bob.private, MiCrypto.importRawPublicKey(alicePublicRaw))

        assertEquals(32, secretFromAlice.size)
        assertEquals(secretFromAlice.toHex(), secretFromBob.toHex())
    }

    @Test
    fun `exported raw public key is 65 bytes starting with the uncompressed point marker`() {
        val keyPair = MiCrypto.generateEcdhKeyPair()
        val raw = MiCrypto.exportRawPublicKey(keyPair.public)
        assertEquals(65, raw.size)
        assertEquals(0x04, raw[0].toInt() and 0xFF)
    }

    @Test
    fun `aesCcmEncrypt produces ciphertext plus the requested tag length`() {
        val key = ByteArray(16) { it.toByte() }
        val nonce = byteArrayOf(0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17, 0x18, 0x19, 0x1A, 0x1B)
        val aad = "devId".toByteArray(Charsets.US_ASCII)
        val plaintext = byteArrayOf(1, 2, 3, 4)
        val result = MiCrypto.aesCcmEncrypt(key, nonce, aad, plaintext, 4)
        assertEquals(plaintext.size + 4, result.size)
    }

    @Test
    fun `aesCcmEncrypt output changes when the key changes`() {
        val nonce = byteArrayOf(0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17, 0x18, 0x19, 0x1A, 0x1B)
        val aad = "devId".toByteArray(Charsets.US_ASCII)
        val plaintext = byteArrayOf(1, 2, 3, 4)
        val outA = MiCrypto.aesCcmEncrypt(ByteArray(16) { 1 }, nonce, aad, plaintext, 4)
        val outB = MiCrypto.aesCcmEncrypt(ByteArray(16) { 2 }, nonce, aad, plaintext, 4)
        assertNotEquals(outA.toHex(), outB.toHex())
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
