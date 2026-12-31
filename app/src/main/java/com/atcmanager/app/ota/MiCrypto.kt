package com.atcmanager.app.ota

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Crypto primitives for the Xiaomi "MiBeacon"/Mijia BLE pairing handshake, ported from
 * `doGenerate()` / `makeSharedKey()` / `deriveTheKey()` / `do_login_generate()` in
 * TelinkMiFlasher.html (https://pvvx.github.io/ATC_MiThermometer/TelinkMiFlasher.html). Uses only
 * standard javax.crypto/java.security APIs (all available since Android API 26) rather than a
 * provider-registered "AES/CCM/NoPadding" Cipher transformation, which is not reliably present
 * across Android OEM crypto providers - CCM is implemented directly from AES/ECB per RFC 3610.
 */
object MiCrypto {
    private const val CURVE_NAME = "secp256r1"

    fun generateEcdhKeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec(CURVE_NAME))
        return kpg.generateKeyPair()
    }

    /** Raw uncompressed point encoding: 0x04 || X(32) || Y(32), matching WebCrypto's exportKey('raw', ...). */
    fun exportRawPublicKey(publicKey: PublicKey): ByteArray {
        val ecPub = publicKey as ECPublicKey
        return byteArrayOf(0x04) + fixedLength32(ecPub.w.affineX) + fixedLength32(ecPub.w.affineY)
    }

    private fun fixedLength32(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        val trimmed = if (raw.size > 32) raw.copyOfRange(raw.size - 32, raw.size) else raw
        return if (trimmed.size < 32) ByteArray(32 - trimmed.size) + trimmed else trimmed
    }

    private val curveParams: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec(CURVE_NAME)) }
            .getParameterSpec(ECParameterSpec::class.java)
    }

    /** Imports a raw uncompressed point (0x04 || X(32) || Y(32), 65 bytes) as sent by the device. */
    fun importRawPublicKey(raw: ByteArray): PublicKey {
        require(raw.size == 65 && raw[0] == 0x04.toByte()) { "Expected a 65-byte uncompressed EC point" }
        val x = BigInteger(1, raw.copyOfRange(1, 33))
        val y = BigInteger(1, raw.copyOfRange(33, 65))
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), curveParams))
    }

    /** ECDH shared secret (32 raw bytes for P-256), matching WebCrypto's deriveBits(..., 256). */
    fun deriveSharedSecret(privateKey: PrivateKey, peerPublicKey: PublicKey): ByteArray {
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(privateKey)
        ka.doPhase(peerPublicKey, true)
        return ka.generateSecret()
    }

    fun hmacSha256(key: ByteArray, message: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(message)
    }

    /** RFC 5869 HKDF-SHA256. A null [salt] uses HashLen zero bytes, matching sjcl.misc.hkdf's default. */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray?, info: ByteArray, outputLength: Int): ByteArray {
        val prk = hmacSha256(salt ?: ByteArray(32), ikm)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(prk, "HmacSHA256")) }
        val result = ByteArray(outputLength)
        var previousBlock = ByteArray(0)
        var position = 0
        var counter = 1
        while (position < outputLength) {
            mac.reset()
            mac.update(previousBlock)
            mac.update(info)
            mac.update(counter.toByte())
            previousBlock = mac.doFinal()
            val chunk = minOf(previousBlock.size, outputLength - position)
            previousBlock.copyInto(result, position, 0, chunk)
            position += chunk
            counter++
        }
        return result
    }

    /**
     * AES-CCM encrypt (RFC 3610), built from raw AES/ECB blocks since CCM is not a reliably
     * available Cipher transformation across Android crypto providers. Returns ciphertext || tag.
     * Matches `sjcl.mode.ccm.encrypt(aes(key), plaintext, nonce, aad, tagLengthBits)`.
     */
    fun aesCcmEncrypt(key: ByteArray, nonce: ByteArray, aad: ByteArray, plaintext: ByteArray, tagLengthBytes: Int): ByteArray {
        require(nonce.size in 7..13) { "CCM nonce must be 7..13 bytes" }
        val aesEcb = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
        fun encryptBlock(block: ByteArray): ByteArray = aesEcb.doFinal(block)

        val n = nonce.size
        val q = 15 - n
        val hasAad = aad.isNotEmpty()
        val flags = (if (hasAad) 0x40 else 0) or (((tagLengthBytes - 2) / 2) shl 3) or (q - 1)

        val b0 = ByteArray(16)
        b0[0] = flags.toByte()
        nonce.copyInto(b0, 1)
        var length = plaintext.size
        for (i in 0 until q) {
            b0[15 - i] = (length and 0xFF).toByte()
            length = length ushr 8
        }

        val macInput = ArrayList<Byte>(64)
        macInput.addAll(b0.toList())
        if (hasAad) {
            macInput.add(((aad.size shr 8) and 0xFF).toByte())
            macInput.add((aad.size and 0xFF).toByte())
            macInput.addAll(aad.toList())
            repeat((16 - (aad.size + 2) % 16) % 16) { macInput.add(0) }
        }
        macInput.addAll(plaintext.toList())
        repeat((16 - plaintext.size % 16) % 16) { macInput.add(0) }

        var mac = ByteArray(16)
        val macBytes = macInput.toByteArray()
        var offset = 0
        while (offset < macBytes.size) {
            val block = ByteArray(16) { i -> (mac[i].toInt() xor macBytes[offset + i].toInt()).toByte() }
            mac = encryptBlock(block)
            offset += 16
        }

        fun counterBlock(counter: Int): ByteArray {
            val block = ByteArray(16)
            block[0] = (q - 1).toByte()
            nonce.copyInto(block, 1)
            var c = counter
            for (i in 0 until q) {
                block[15 - i] = (c and 0xFF).toByte()
                c = c ushr 8
            }
            return block
        }

        val s0 = encryptBlock(counterBlock(0))
        val tag = ByteArray(tagLengthBytes) { i -> (mac[i].toInt() xor s0[i].toInt()).toByte() }

        val ciphertext = ByteArray(plaintext.size)
        var blockIndex = 1
        var ptOffset = 0
        while (ptOffset < plaintext.size) {
            val si = encryptBlock(counterBlock(blockIndex))
            val chunkLen = minOf(16, plaintext.size - ptOffset)
            for (i in 0 until chunkLen) {
                ciphertext[ptOffset + i] = (plaintext[ptOffset + i].toInt() xor si[i].toInt()).toByte()
            }
            ptOffset += chunkLen
            blockIndex++
        }
        return ciphertext + tag
    }
}
