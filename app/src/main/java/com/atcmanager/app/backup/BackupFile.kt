package com.atcmanager.app.backup

import com.atcmanager.app.settings.SettingsSnapshot
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class BackupSensor(val mac: String, val name: String? = null, val settings: SettingsSnapshot? = null)

/** Names and settings of the sensors. Tokens and BindKeys are left out on purpose: the file isn't protected. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class BackupFile(
    val sensors: List<BackupSensor>,
    @EncodeDefault val app: String = APP,
    @EncodeDefault val format: Int = FORMAT
) {
    fun encode(): String = json.encodeToString(this)

    companion object {
        private const val APP = "atc-manager"
        private const val FORMAT = 1
        private val MAC = Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")
        private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

        fun decode(text: String): BackupFile {
            val backup = runCatching { json.decodeFromString<BackupFile>(text) }.getOrNull()
            require(backup != null && backup.app == APP && backup.sensors.all { it.mac.matches(MAC) }) { "this is not a backup of this app" }
            require(backup.format <= FORMAT) { "this backup was made by a newer version of the app" }
            return backup
        }
    }
}
