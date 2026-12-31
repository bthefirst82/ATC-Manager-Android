package com.atcmanager.app.ui.update

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.atcmanager.app.firmware.FirmwareOption
import com.atcmanager.app.firmware.FirmwareSourceResolver
import com.atcmanager.app.ota.FirmwareImage
import com.atcmanager.app.ota.SensorUpdater
import com.atcmanager.app.ota.UpdateStatus
import com.atcmanager.app.ota.UpdateTarget
import com.atcmanager.app.ota.runUpdates
import com.atcmanager.app.registry.DeviceEntity
import com.atcmanager.app.registry.DeviceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** [sensors] are the ones of the current or last run: they stay listed after they are up to date. */
data class UpdateState(
    val running: Boolean = false,
    val sensors: List<DeviceEntity> = emptyList(),
    val statuses: Map<String, UpdateStatus> = emptyMap(),
    val error: String? = null
)

class UpdateViewModel(
    repository: DeviceRepository, private val resolver: FirmwareSourceResolver, private val updater: SensorUpdater
) : ViewModel() {
    val devices = repository.observeAll()
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    fun start(sensors: List<DeviceEntity>, option: FirmwareOption) {
        if (_state.value.running) return
        _state.value = UpdateState(running = true, sensors = sensors)
        viewModelScope.launch {
            try {
                val firmware = resolver.resolve(option.source)
                val validation = FirmwareImage.validate(firmware)
                check(validation !is FirmwareImage.Result.Invalid) { "the downloaded firmware is damaged" }
                runUpdates(
                    sensors.map { UpdateTarget(it.mac, it.lastBatteryPct) },
                    show = { mac, status -> _state.update { it.copy(statuses = it.statuses + (mac to status)) } }
                ) { mac, onStatus -> updater.update(mac, firmware, option.label, onStatus) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _state.update { it.copy(error = "Could not load the firmware: ${e.message}") }
            } finally {
                _state.update { it.copy(running = false) }
            }
        }
    }

    companion object {
        fun factory(repository: DeviceRepository, resolver: FirmwareSourceResolver, updater: SensorUpdater) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = UpdateViewModel(repository, resolver, updater) as T
        }
    }
}
