package com.atcmanager.app.firmware

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.atcmanager.app.ota.FirmwareImage
import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * Resolves a [FirmwareSource] into its raw bytes: bundled assets read directly, remote URLs
 * downloaded once and cached under [Context.getFilesDir] (so re-flashing doesn't re-download),
 * and local files read via the content resolver (works for both file:// and content:// URIs
 * returned by the system file picker).
 */
class FirmwareSourceResolver(
    private val context: Context,
    private val downloadBytes: suspend (url: String) -> ByteArray
) {
    private suspend fun download(source: FirmwareSource.Remote): ByteArray = try {
        downloadBytes(source.url)
    } catch (e: IllegalStateException) {
        downloadBytes(source.fallbackUrl ?: throw e)
    }

    private fun isIntact(source: FirmwareSource.Remote, bytes: ByteArray) =
        if (source.sha256 != null) MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) } == source.sha256
        else FirmwareImage.validate(bytes) is FirmwareImage.Result.Valid

    suspend fun resolve(source: FirmwareSource): ByteArray = withContext(Dispatchers.IO) { read(source) }

    /** Whether [source] can be flashed without internet. */
    suspend fun isStored(source: FirmwareSource): Boolean = withContext(Dispatchers.IO) {
        source !is FirmwareSource.Remote || stored(source) != null
    }

    // A damaged or half-written file doesn't count: it would fail again every time.
    private fun stored(source: FirmwareSource.Remote): ByteArray? =
        File(context.filesDir, source.cacheFileName).takeIf { it.exists() }?.readBytes()?.takeIf { isIntact(source, it) }

    private suspend fun read(source: FirmwareSource): ByteArray = when (source) {
        is FirmwareSource.Bundled -> context.assets.open(source.assetPath).use { it.readBytes() }
        is FirmwareSource.Remote -> stored(source)
            ?: download(source).also {
                if (isIntact(source, it)) File(context.filesDir, source.cacheFileName).writeBytes(it)
                else check(source.sha256 == null) { "the downloaded file is damaged" }
            }
        is FirmwareSource.LocalFile -> requireNotNull(context.contentResolver.openInputStream(source.uri)) {
            "Could not open selected file"
        }.use { it.readLimited() }
    }
}
