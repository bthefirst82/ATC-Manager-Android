package com.atcmanager.app.backup

import android.content.Context
import com.atcmanager.app.settings.SettingsSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Earlier settings per sensor (MAC address), newest first, so a change can be undone. */
class SettingsHistory(private val file: File) {
    private val lock = Mutex()
    private val _all = MutableStateFlow(
        runCatching { json.decodeFromString<Map<String, List<SettingsSnapshot>>>(file.readText()) }.getOrDefault(emptyMap())
    )
    val all: StateFlow<Map<String, List<SettingsSnapshot>>> = _all.asStateFlow()

    /** Throws when it can't be stored: then the change it was made for shouldn't happen either. */
    suspend fun add(mac: String, snapshot: SettingsSnapshot) = lock.withLock {
        val known = _all.value[mac].orEmpty()
        val updated = _all.value + (mac to (listOf(snapshot) + known.filterNot { it.sameSettings(snapshot) }).take(MAX_PER_SENSOR))
        withContext(Dispatchers.IO) {
            val temporary = File(file.path + ".tmp")
            temporary.writeText(json.encodeToString(updated))
            check(temporary.renameTo(file) || (file.delete() && temporary.renameTo(file))) { "the current settings could not be kept" }
        }
        _all.value = updated
    }

    companion object {
        private const val MAX_PER_SENSOR = 5
        private val json = Json { ignoreUnknownKeys = true }

        @Volatile private var instance: SettingsHistory? = null

        fun get(context: Context): SettingsHistory = instance ?: synchronized(this) {
            instance ?: SettingsHistory(File(context.applicationContext.filesDir, "settings_history.json")).also { instance = it }
        }
    }
}
