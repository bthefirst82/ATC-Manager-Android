package com.atcmanager.app.registry

import android.content.Context
import java.io.File

data class MiKeys(val token: String, val deviceKnownId: String? = null, val bindKey: String? = null)

/** Keeps the keys of one sensor, so a lost connection doesn't require entering them again. Excluded from backups. */
class MiKeyStore(context: Context, mac: String) {
    private val file = File(context.noBackupFilesDir, "mi_keys_${mac.replace(":", "")}")

    fun load(): MiKeys? = file.takeIf { it.exists() }?.readLines()?.let { lines ->
        fun line(i: Int) = lines.getOrNull(i)?.ifEmpty { null }
        line(0)?.let { MiKeys(it, line(1), line(2)) }
    }

    fun save(keys: MiKeys) = file.writeText(listOf(keys.token, keys.deviceKnownId.orEmpty(), keys.bindKey.orEmpty()).joinToString("\n"))
}
