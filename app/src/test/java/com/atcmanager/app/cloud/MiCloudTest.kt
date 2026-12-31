package com.atcmanager.app.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Expected values were calculated by running token_extractor.py itself. */
class MiCloudTest {
    private val security = "AAECAwQFBgcICQoLDA0ODw=="
    private val nonce = "ICEiIyQlJicoKSor"
    private val signedNonce = "+EdkcQIiF1G1chD+nsXHhCVo3GVq385flonEwLhpnPo="

    @Test
    fun `requests are identical to those of the token extractor`() {
        assertEquals(signedNonce, MiCloudCrypto.signedNonce(security, nonce))
        assertEquals(
            mapOf(
                "data" to "l1x3d9qYs7pLwXE+",
                "rc4_hash__" to "iTxWfbyWx4tbzXsE6CgNZtblqu3yKnmHwRlloQ==",
                "signature" to "zIoXs9438qvrfNcvSfH9rWEE/Ak=",
                "ssecurity" to security,
                "_nonce" to nonce
            ),
            MiCloudCrypto.encryptedParameters("/v2/homeroom/gethome", signedNonce, nonce, """{"fg": true}""", security)
        )
    }

    @Test
    fun `answers are decrypted`() = assertEquals("""{"code":0}""", MiCloudCrypto.decrypt(signedNonce, "l1xyf5zHsfQJyQ=="))

    @Test
    fun `only xiaomi addresses are followed`() {
        assertEquals("eu.account.xiaomi.com", MiCloudClient.xiaomiUrl("https://eu.account.xiaomi.com/longPolling/login?ticket=1").host)
        for (bad in listOf("https://evilxiaomi.com/", "http://account.xiaomi.com/", "https://xiaomi.com.example.org/")) {
            assertThrows(IllegalStateException::class.java) { MiCloudClient.xiaomiUrl(bad) }
        }
    }
}
