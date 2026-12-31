package com.atcmanager.app.ui.sensors

import com.atcmanager.app.settings.HistoryRecord
import com.atcmanager.app.ui.settings.clockProblem
import kotlinx.coroutines.flow.first
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.atcmanager.app.backup.SettingsHistory
import com.atcmanager.app.ble.NotReachableException
import com.atcmanager.app.ble.ScannerService
import com.atcmanager.app.ble.advertising.ParsedReading
import com.atcmanager.app.registry.DeviceRepository
import com.atcmanager.app.settings.DeviceCommands
import com.atcmanager.app.settings.Measured
import com.atcmanager.app.settings.OffsetCorrection
import com.atcmanager.app.settings.SettingsCopy
import com.atcmanager.app.settings.SettingsLink
import com.atcmanager.app.settings.SettingsSnapshot
import com.atcmanager.app.ui.settings.CopyStatus
import com.atcmanager.app.ui.settings.CopyStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

enum class SensorJob { CLOCK, COMPARE, CALIBRATE, HISTORY }

/** [statuses], [message] and [isError] belong to [job], the current or last one. */
data class SensorsState(
    val job: SensorJob? = null,
    val busy: Boolean = false,
    val statuses: Map<String, CopyStatus> = emptyMap(),
    val message: String? = null,
    val isError: Boolean = false,
    val clocks: Map<String, String?> = emptyMap(), // what is wrong with it, null when it is on time
    val clockChecks: Int = 0,                      // changes when a check found something, so the selection can follow
    val settings: Map<String, SettingsSnapshot> = emptyMap(),
    val measured: Map<String, Measured> = emptyMap(),
    val histories: Map<String, List<HistoryRecord>> = emptyMap()
) {
    val failed: List<String> get() = statuses.filterValues { it.step == CopyStep.FAILED }.keys.toList()
}

/** Work on several sensors, one after the other. */
class SensorsViewModel(
    repository: DeviceRepository, private val history: SettingsHistory, private val scanner: ScannerService,
    private val context: Context, private val deviceFor: (String) -> BluetoothDevice
) : ViewModel() {
    val devices = repository.observeAll()
    private val _state = MutableStateFlow(SensorsState())
    val state: StateFlow<SensorsState> = _state.asStateFlow()

    private var continueWith: (suspend (List<String>) -> Unit)? = null

    /** The same work again, only for the sensors that failed. */
    fun retryFailed() {
        val work = continueWith ?: return
        val failed = _state.value.failed
        run(_state.value.job ?: return, keepStatuses = true) { work(failed) }
    }

    fun checkClocks(macs: List<String>) = run(SensorJob.CLOCK) {
        _state.update { it.copy(clocks = emptyMap()) }
        forEach(macs, "Checked") { mac ->
            val clock = withSensor(mac) { readClock(it) }
            val problem = clockProblem(clock.now, clock.now - DeviceCommands.phoneTime())
            _state.update { it.copy(clocks = it.clocks + (mac to problem), clockChecks = it.clockChecks + 1) }
        }
    }

    fun setClocks(macs: List<String>) = run(SensorJob.CLOCK) {
        forEach(macs, "Clock set on") { mac ->
            withSensor(mac) { setClock(it) }
            _state.update { it.copy(clocks = it.clocks + (mac to null)) }
        }
    }

    private suspend fun readClock(link: SettingsLink) = DeviceCommands.parseClock(link.command(DeviceCommands.get(DeviceCommands.CLOCK)))

    private suspend fun setClock(link: SettingsLink) {
        // A repeated command carries the time of its first attempt, so look what it became.
        repeat(2) {
            link.command(DeviceCommands.setClock(DeviceCommands.phoneTime()))
            if (abs(readClock(link).now - DeviceCommands.phoneTime()) <= MAX_CLOCK_ERROR_S) return
        }
        error("the clock is not on time")
    }

    fun readSettings(macs: List<String>) = run(SensorJob.COMPARE) {
        _state.update { it.copy(settings = emptyMap()) }
        forEach(macs, "Read") { readSettings(it) }
    }

    private suspend fun readSettings(mac: String) {
        val snapshot = withSensor(mac) { SettingsSnapshot.read("Compared", it::readConfig, it::command) }
        _state.update { it.copy(settings = it.settings + (mac to snapshot)) }
    }

    fun makeSame(source: SettingsSnapshot, macs: List<String>) = run(SensorJob.COMPARE) {
        forEach(macs, "Changed") { mac ->
            SettingsCopy.copyTo(context, deviceFor(mac), source.toConfig(), source.comfort) { history.add(mac, it) }
            readSettings(mac)
        }
    }

    fun readHistories(macs: List<String>) = run(SensorJob.HISTORY) {
        _state.update { it.copy(histories = emptyMap()) }
        forEach(macs, "Read") { mac ->
            val records = withSensor(mac) { it.readHistory(DeviceCommands.MAX_HISTORY) }
            _state.update { it.copy(histories = it.histories + (mac to records)) }
        }
    }

    fun measure(macs: List<String>) = run(SensorJob.CALIBRATE) {
        _state.update { it.copy(measured = emptyMap()) }
        check(scanner.isOn) { "Bluetooth is off" }
        val readings = macs.associateWith { mutableListOf<ParsedReading>() }
        withTimeoutOrNull(MEASURE_MS) { scanner.scan().collect { readings[it.mac]?.add(it.reading) } }
        val measured = readings.mapNotNull { (mac, list) -> Measured.average(list)?.let { mac to it } }.toMap()
        check(measured.size > 1) { "readings of at least 2 sensors are needed, received ${measured.size}" }
        _state.update { it.copy(measured = measured, message = "Measured ${measured.size} of ${macs.size} sensors") }
    }

    fun calibrate(reference: String, macs: List<String>) = run(SensorJob.CALIBRATE) {
        val measured = _state.value.measured
        // Made once, also for trying again: a correction remembers what it already wrote.
        val corrections = macs.associateWith { OffsetCorrection(measured.getValue(it), measured.getValue(reference)) }
        try {
            forEach(macs, "Calibrated") { mac ->
                withSensor(mac) { link -> corrections.getValue(mac).apply(link::readConfig, link::command) { history.add(mac, it) } }
            }
        } finally {
            // These readings are from before the change: using them again would correct twice.
            _state.update { it.copy(measured = emptyMap()) }
        }
    }

    private suspend fun <T> withSensor(mac: String, action: suspend (SettingsLink) -> T): T = SettingsCopy.withSensor(context, deviceFor(mac), action)

    private suspend fun forEach(macs: List<String>, done: String, action: suspend (String) -> Unit) {
        fun show(mac: String, status: CopyStatus) = _state.update { it.copy(statuses = it.statuses + (mac to status)) }
        continueWith = { forEach(it, done, action) }
        macs.forEach { show(it, CopyStatus(CopyStep.WAITING)) }
        val nearby = findNearby(macs)
        (macs - nearby).forEach { show(it, CopyStatus(CopyStep.FAILED, "no signal heard, skipped")) }
        for (mac in macs.filter { it in nearby }) {
            show(mac, CopyStatus(CopyStep.BUSY))
            try {
                action(mac)
                show(mac, CopyStatus(CopyStep.DONE))
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                show(mac, CopyStatus(CopyStep.FAILED, when (e) {
                    is TimeoutCancellationException -> "no answer, is it nearby?"
                    is NotReachableException -> "not reachable"
                    else -> e.message
                }))
            }
        }
        _state.update {
            val failed = it.failed.size
            it.copy(message = "$done ${it.statuses.size - failed} of ${it.statuses.size} sensors", isError = failed > 0)
        }
    }

    /** Connecting to a sensor that is too far away takes half a minute, so first listen which ones are there. */
    private suspend fun findNearby(macs: List<String>): Set<String> {
        check(scanner.isOn) { "Bluetooth is off" }
        _state.update { it.copy(message = "Looking which sensors are nearby…") }
        val heard = mutableSetOf<String>()
        withTimeoutOrNull(LISTEN_MS) { scanner.scan().first { heard += it.mac; heard.containsAll(macs) } }
        _state.update { it.copy(message = null) }
        // Nothing at all: Android can refuse to scan for a while. Then just try them.
        return if (heard.isEmpty()) macs.toSet() else heard
    }

    private fun run(job: SensorJob, keepStatuses: Boolean = false, action: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(job = job, busy = true, statuses = if (keepStatuses) it.statuses else emptyMap(), message = null, isError = false) }
        viewModelScope.launch {
            try {
                action()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _state.update { it.copy(message = "Failed: ${e.message}", isError = true) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    companion object {
        const val MEASURE_MS = 60_000L
        private const val LISTEN_MS = 10_000L
        private const val MAX_CLOCK_ERROR_S = 5

        fun factory(context: Context, repository: DeviceRepository) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val app = context.applicationContext
                val adapter = app.getSystemService(BluetoothManager::class.java).adapter
                return SensorsViewModel(repository, SettingsHistory.get(app), ScannerService(adapter), app, adapter::getRemoteDevice) as T
            }
        }
    }
}
