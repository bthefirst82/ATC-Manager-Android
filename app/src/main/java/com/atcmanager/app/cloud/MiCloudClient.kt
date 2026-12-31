package com.atcmanager.app.cloud

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Gets sensor tokens from the user's own Xiaomi account. Signing in happens on Xiaomi's web page, so
 * this app never sees the password; the session only lives in memory and only Xiaomi's servers are used.
 *
 * Kotlin version of the QR login in Xiaomi Cloud Tokens Extractor by Piotr Machowski (MIT, see
 * assets/licenses): https://github.com/PiotrMachowski/Xiaomi-cloud-tokens-extractor
 */
class MiCloudClient {
    class SignIn internal constructor(val pageUrl: String, internal val pollUrl: HttpUrl, internal val timeoutSeconds: Long)
    class Session internal constructor(internal val userId: String, internal val security: String, internal val serviceToken: String)
    data class CloudDevice(val mac: String, val token: String)

    private val cookies = object : CookieJar {
        private val stored = mutableListOf<Cookie>()

        @Synchronized
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            stored.removeAll { old -> cookies.any { it.name == old.name && it.domain == old.domain && it.path == old.path } }
            stored += cookies
        }

        @Synchronized
        override fun loadForRequest(url: HttpUrl): List<Cookie> = stored.filter { it.matches(url) }
    }
    private val apiClient = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()
    private val accountClient = apiClient.newBuilder().cookieJar(cookies).followRedirects(false).build()

    suspend fun startSignIn(): SignIn {
        val url = "https://account.xiaomi.com/longPolling/loginUrl".toHttpUrl().newBuilder()
            .addQueryParameter("_qrsize", "480")
            .addQueryParameter("qs", "%3Fsid%3Dxiaomiio%26_json%3Dtrue")
            .addQueryParameter("callback", "https://sts.api.io.mi.com/sts")
            .addQueryParameter("_hasLogo", "false")
            .addQueryParameter("sid", "xiaomiio")
            .addQueryParameter("serviceParam", "")
            .addQueryParameter("_locale", "en_GB")
            .addQueryParameter("_dc", System.currentTimeMillis().toString())
            .build()
        val answer = accountAnswer(accountClient.fetch(Request.Builder().url(url).build()).text())
        return SignIn(
            pageUrl = xiaomiUrl(answer.text("loginUrl")).toString(),
            pollUrl = xiaomiUrl(answer.text("lp")),
            timeoutSeconds = answer.text("timeout")?.toLongOrNull() ?: 300
        )
    }

    /** Returns once the user has signed in on the web page. */
    suspend fun awaitSignIn(signIn: SignIn): Session {
        val poller = accountClient.newBuilder().callTimeout(12, TimeUnit.SECONDS).build()
        val deadline = System.nanoTime() + signIn.timeoutSeconds * 1_000_000_000
        var answer: JsonObject? = null
        while (answer == null) {
            check(System.nanoTime() < deadline) { "signing in took too long, try again" }
            try {
                val response = poller.fetch(Request.Builder().url(signIn.pollUrl).build())
                if (response.code == 200) answer = accountAnswer(response.text()) else { response.close(); delay(2_000) }
            } catch (e: IOException) {
                delay(500) // nothing yet, or Android paused the connection while the browser was open
            }
        }
        return Session(
            userId = checkNotNull(answer.text("userId")) { answer.text("desc") ?: "Xiaomi did not accept the sign-in" },
            security = checkNotNull(answer.text("ssecurity")) { "Xiaomi did not return a session" },
            serviceToken = fetchServiceToken(xiaomiUrl(answer.text("location")))
        )
    }

    private suspend fun fetchServiceToken(start: HttpUrl): String {
        var url = start
        repeat(6) {
            accountClient.fetch(Request.Builder().url(url).build()).use { response ->
                response.headers("Set-Cookie").firstOrNull { it.startsWith("serviceToken=") }?.let {
                    return it.substringAfter('=').substringBefore(';')
                }
                url = xiaomiUrl(response.header("Location")?.let { response.request.url.resolve(it)?.toString() })
            }
        }
        error("Xiaomi did not return a session")
    }

    data class CloudDevices(val devices: List<CloudDevice>, val failedRegions: List<String>)

    /** All devices with a token, from every region: the same sensor can be listed in more than one. */
    suspend fun listDevices(session: Session): CloudDevices = coroutineScope {
        val regions = REGIONS.map { region ->
            async {
                try {
                    Result.success(listDevices(session, region))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
        }.awaitAll()
        if (regions.all { it.isFailure }) throw regions.first().exceptionOrNull()!!
        CloudDevices(regions.flatMap { it.getOrDefault(emptyList()) }.distinct(), REGIONS.filterIndexed { i, _ -> regions[i].isFailure })
    }

    private suspend fun listDevices(session: Session, region: String): List<CloudDevice> {
        val own = call(session, region, "/v2/homeroom/gethome", """{"fg": true, "fetch_share": true, "fetch_share_dev": true, "limit": 300, "app_ver": 7}""")
            .list("homelist").mapNotNull { home -> home.text("id")?.let { it to session.userId } }
        val shared = (call(session, region, "/v2/user/get_device_cnt", """{ "fetch_own": true, "fetch_share": true}""")?.get("share") as? JsonObject)
            .list("share_family").mapNotNull { home -> home.text("home_id")?.let { id -> home.text("home_owner")?.let { id to it } } }
        return (own + shared).distinct().flatMap { (home, owner) ->
            call(
                session, region, "/v2/home/home_device_list",
                """{"home_owner": $owner,"home_id": $home,  "limit": 200,  "get_split_device": true, "support_smart_home": true}"""
            ).list("device_info").mapNotNull { device ->
                device.text("mac")?.let { mac -> device.text("token")?.let { CloudDevice(mac.uppercase(), it.lowercase()) } }
            }
        }
    }

    private suspend fun call(session: Session, region: String, path: String, data: String): JsonObject? {
        val base = "https://${if (region == "cn") "" else "$region."}api.io.mi.com/app"
        val nonce = MiCloudCrypto.newNonce(System.currentTimeMillis())
        val signedNonce = MiCloudCrypto.signedNonce(session.security, nonce)
        val url = (base + path).toHttpUrl().newBuilder().apply {
            MiCloudCrypto.encryptedParameters(path, signedNonce, nonce, data, session.security).forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        val request = Request.Builder().url(url)
            .post(ByteArray(0).toRequestBody())
            .header("Accept-Encoding", "identity")
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("User-Agent", "Android-12-atcmanager APP/com.xiaomi.mihome APPV/10.5.201")
            .header("x-xiaomi-protocal-flag-cli", "PROTOCAL-HTTP2")
            .header("MIOT-ENCRYPT-ALGORITHM", "ENCRYPT-RC4")
            .header(
                "Cookie",
                "userId=${session.userId}; yetAnotherServiceToken=${session.serviceToken}; serviceToken=${session.serviceToken}; " +
                    "locale=en_GB; timezone=GMT+02:00; is_daylight=1; dst_offset=3600000; channel=MI_APP_STORE"
            )
            .build()
        val response = apiClient.fetch(request)
        if (response.code != 200) {
            response.close()
            error("Xiaomi's server answered with error ${response.code}")
        }
        val answer = json.parseToJsonElement(MiCloudCrypto.decrypt(signedNonce, response.text())) as? JsonObject
        return answer?.get("result") as? JsonObject
    }

    // The rest of the answer can still be on its way, and Android forbids waiting for that on the main thread.
    private suspend fun Response.text(): String = withContext(Dispatchers.IO) { use { it.body?.string().orEmpty() } }

    private suspend fun OkHttpClient.fetch(request: Request): Response = suspendCancellableCoroutine { cont ->
        val call = newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) = cont.resume(response)
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }
        })
    }

    companion object {
        private val REGIONS = listOf("de", "cn", "us", "ru", "tw", "sg", "in", "i2")
        private val json = Json { ignoreUnknownKeys = true }

        internal fun accountAnswer(text: String): JsonObject =
            json.parseToJsonElement(text.removePrefix("&&&START&&&")) as? JsonObject ?: error("unexpected answer from Xiaomi")

        /** The addresses come from an answer: never follow one that leads away from Xiaomi. */
        internal fun xiaomiUrl(text: String?): HttpUrl {
            val url = checkNotNull(text) { "unexpected answer from Xiaomi" }.toHttpUrl()
            check(url.isHttps && listOf("xiaomi.com", "mi.com").any { url.host == it || url.host.endsWith(".$it") }) {
                "unexpected address in the answer from Xiaomi"
            }
            return url
        }

        private fun JsonElement.text(key: String): String? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull
        private fun JsonObject?.list(key: String): List<JsonElement> = (this?.get(key) as? JsonArray).orEmpty()
    }
}
