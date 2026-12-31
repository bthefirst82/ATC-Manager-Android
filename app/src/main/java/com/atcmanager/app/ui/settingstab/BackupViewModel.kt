package com.atcmanager.app.ui.settingstab

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.atcmanager.app.backup.BackupFile
import com.atcmanager.app.backup.BackupSensor
import com.atcmanager.app.backup.SettingsHistory
import com.atcmanager.app.registry.DeviceRepository
import com.atcmanager.app.settings.SettingsSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [fileToSave] is a finished backup that still needs a place. */
data class BackupState(val progress: String? = null, val fileToSave: String? = null, val message: String? = null, val isError: Boolean = false)

class BackupViewModel(
    private val repository: DeviceRepository,
    private val history: SettingsHistory,
    private val readSettings: suspend (mac: String) -> SettingsSnapshot
) : ViewModel() {
    private val _state = MutableStateFlow(BackupState())
    val state: StateFlow<BackupState> = _state.asStateFlow()
    private var summary = ""

    /** Reads the sensors first and asks for a place afterwards, so stopping halfway leaves no empty file. */
    fun create() = run {
        val devices = repository.observeAll().first()
        val readable = devices.filter { it.isRecentPvvx() }
        val settings = mutableMapOf<String, SettingsSnapshot>()
        readable.forEachIndexed { index, device ->
            _state.value = BackupState(progress = "Reading ${device.title} (${index + 1} of ${readable.size})…")
            try {
                settings[device.mac] = readSettings(device.mac)
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
            }
        }
        val sensors = devices.map { BackupSensor(it.mac, it.customName, settings[it.mac]) }.filter { it.name != null || it.settings != null }
        check(sensors.isNotEmpty()) { "no names or settings to save" }
        val missed = readable.filter { it.mac !in settings }
        summary = "Saved: settings of ${settings.size} sensors, ${sensors.count { it.name != null }} names." +
            if (missed.isEmpty()) "" else " Not reached: ${missed.joinToString { it.title }}."
        _state.value = BackupState(fileToSave = BackupFile(sensors).encode())
    }

    /** [write] is null when no place was chosen. */
    fun save(text: String, write: ((String) -> Unit)?) = run {
        if (write == null) {
            _state.value = BackupState(message = "Backup not saved.")
        } else {
            withContext(Dispatchers.IO) { write(text) }
            _state.value = BackupState(message = summary)
        }
    }

    /** Sensors aren't changed here: their settings become available in the sensor's own Settings tab. */
    fun load(read: () -> String) = run {
        val backup = BackupFile.decode(withContext(Dispatchers.IO) { read() })
        backup.sensors.forEach { sensor ->
            sensor.name?.let { repository.importName(sensor.mac, it.take(30)) }
            sensor.settings?.let { history.add(sensor.mac, it.copy(reason = "From backup file")) }
        }
        _state.value = BackupState(
            message = "${backup.sensors.count { it.name != null }} names loaded. Settings of ${backup.sensors.count { it.settings != null }} sensors are under their Earlier settings."
        )
    }

    private fun run(action: suspend () -> Unit) {
        if (_state.value.progress != null) return
        _state.value = BackupState(progress = "Busy…")
        viewModelScope.launch {
            try {
                action()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _state.value = BackupState(message = "Failed: ${e.message}", isError = true)
            }
        }
    }

    companion object {
        fun factory(repository: DeviceRepository, history: SettingsHistory, readSettings: suspend (String) -> SettingsSnapshot) =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = BackupViewModel(repository, history, readSettings) as T
            }
    }
}
