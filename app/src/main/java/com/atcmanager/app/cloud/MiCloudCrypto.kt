package com.atcmanager.app.cloud

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Signing and encryption of requests to the Mi Home cloud. */
internal object MiCloudCrypto {
    private fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    private fun decode(text: String): ByteArray = Base64.getDecoder().decode(text.trim())

    fun newNonce(nowMs: Long): String {
        val random = ByteArray(8).also { SecureRandom().nextBytes(it) }
        return encode(ByteBuffer.allocate(12).put(random).putInt((nowMs / 60_000).toInt()).array())
    }

    fun signedNonce(security: String, nonce: String): String =
        encode(MessageDigest.getInstance("SHA-256").digest(decode(security) + decode(nonce)))

    /** [path] without the leading "/app". */
    fun encryptedParameters(path: String, signedNonce: String, nonce: String, data: String, security: String): Map<String, String> {
        val hash = signature(path, signedNonce, mapOf("data" to data))
        val encrypted = linkedMapOf("data" to encrypt(signedNonce, data), "rc4_hash__" to encrypt(signedNonce, hash))
        return encrypted + mapOf("signature" to signature(path, signedNonce, encrypted), "ssecurity" to security, "_nonce" to nonce)
    }

    fun decrypt(signedNonce: String, text: String): String = String(rc4(decode(signedNonce), decode(text)), Charsets.UTF_8)

    private fun encrypt(signedNonce: String, text: String) = encode(rc4(decode(signedNonce), text.toByteArray()))

    private fun signature(path: String, signedNonce: String, parameters: Map<String, String>): String {
        val parts = listOf("POST", path) + parameters.map { (k, v) -> "$k=$v" } + signedNonce
        return encode(MessageDigest.getInstance("SHA-1").digest(parts.joinToString("&").toByteArray()))
    }

    /** RC4 that skips the first 1024 bytes of the key stream, as Xiaomi does. */
    private fun rc4(key: ByteArray, input: ByteArray): ByteArray {
        val s = IntArray(256) { it }
        var j = 0
        for (i in 0..255) {
            j = (j + s[i] + (key[i % key.size].toInt() and 0xFF)) and 0xFF
            s[i] = s[j].also { s[j] = s[i] }
        }
        var i = 0
        j = 0
        fun next(): Int {
            i = (i + 1) and 0xFF
            j = (j + s[i]) and 0xFF
            s[i] = s[j].also { s[j] = s[i] }
            return s[(s[i] + s[j]) and 0xFF]
        }
        repeat(1024) { next() }
        return ByteArray(input.size) { (input[it].toInt() xor next()).toByte() }
    }
}
