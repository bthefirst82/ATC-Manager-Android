package com.atcmanager.app.firmware

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

class GithubBinUpdater(private val client: HttpClient) {

    @Serializable
    data class Release(val tag_name: String, val published_at: String) {
        /** published_at is ISO-8601 ("2026-03-21T05:16:46Z") - the date portion alone is enough for a picker label. */
        val shortDate: String get() = published_at.take(10)
    }

    @Serializable
    data class StockManifest(val original: List<String>, val signed: List<String> = emptyList())

    @Serializable
    private data class RepoFile(val name: String)

    private val json = Json { ignoreUnknownKeys = true }

    /** Throws on e.g. a 404, so an error page never ends up in the firmware cache. */
    suspend fun downloadAsset(url: String): ByteArray {
        val response = client.get(url)
        check(response.status.isSuccess()) { "download failed (HTTP ${response.status.value})" }
        return response.body()
    }

    /** Newest first. */
    suspend fun listReleases(owner: String, repo: String): List<Release> =
        json.decodeFromString(downloadAsset("https://api.github.com/repos/$owner/$repo/releases").decodeToString())

    /** File names in one folder of the default branch. */
    suspend fun listFiles(owner: String, repo: String, path: String): List<String> =
        json.decodeFromString<List<RepoFile>>(
            downloadAsset("https://api.github.com/repos/$owner/$repo/contents/$path").decodeToString()
        ).map { it.name }

    /** pvvx's table of stock firmware; the position in each list is the sensor's hardware number. */
    suspend fun stockManifest(url: String): StockManifest = json.decodeFromString(downloadAsset(url).decodeToString())
}
