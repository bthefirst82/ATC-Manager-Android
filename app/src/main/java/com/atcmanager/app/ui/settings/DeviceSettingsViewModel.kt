package com.atcmanager.app.ui.settings

import kotlinx.coroutines.flow.first
import com.atcmanager.app.settings.SettingsCopy
import com.atcmanager.app.settings.SettingsSnapshot
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.atcmanager.app.ble.BleGattClient
import com.atcmanager.app.settings.ComfortLimits
import com.atcmanager.app.settings.DeviceCalibration
import com.atcmanager.app.settings.DeviceClock
import com.atcmanager.app.settings.DeviceCommands
import com.atcmanager.app.settings.DeviceConfig
import com.atcmanager.app.settings.DeviceConfigClient
import com.atcmanager.app.settings.HistoryRecord
import com.atcmanager.app.settings.ScreenNumber
import com.atcmanager.app.settings.SettingsLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SettingsGroup { CONFIG, COMFORT, CALIBRATION, CLOCK, SCREEN_NUMBER, HISTORY, NAME, SECURITY, MAC, COPY, RESTORE }

data class SettingsMessage(val group: SettingsGroup, val text: String, val isError: Boolean)

/** Values are null until read. [revisions] changes with every answer, so the input fields of that group know when to start over. */
data class DeviceSettingsState(
    val revisions: Map<SettingsGroup, Int> = emptyMap(),
    val busy: SettingsGroup? = null,
    val message: SettingsMessage? = null,
    val config: DeviceConfig? = null,
    val calibration: DeviceCalibration? = null,
    val comfort: ComfortLimits? = null,
    val clock: DeviceClock? = null,
    val clockErrorSeconds: Long? = null, // positive: ahead of the phone
    val clockCorrection: Int? = null,
    val history: List<HistoryRecord>? = null,
    val name: String? = null,
    val mac: String? = null,
    val bindKey: String? = null,
    val bindKeyRead: Boolean = false,
    val copies: Map<String, CopyStatus> = emptyMap()
) {
    fun revision(group: SettingsGroup): Int = revisions[group] ?: 0

    fun answered(groups: List<SettingsGroup>) = copy(revisions = revisions + groups.associateWith { revision(it) + 1 })
}

enum class CopyStep {
    WAITING, BUSY, DONE, FAILED;

    val isFinished: Boolean get() = this == DONE || this == FAILED
}

data class CopyStatus(val step: CopyStep, val error: String? = null)

/** [secondsLeft] is null when the screen isn't blinking. */
data class LocateState(val secondsLeft: Int? = null, val error: String? = null)

class DeviceSettingsViewModel(
    private val readConfig: suspend () -> ByteArray,
    private val command: suspend (ByteArray) -> ByteArray,
    private val readHistory: suspend (count: Int) -> List<HistoryRecord>,
    private val copyTo: suspend (mac: String, config: DeviceConfig, comfort: ComfortLimits) -> Unit,
    private val keep: suspend (SettingsSnapshot) -> Unit
) : ViewModel() {

    private val _state = MutableStateFlow(DeviceSettingsState())
    val state: StateFlow<DeviceSettingsState> = _state.asStateFlow()

    private val waiting = mutableSetOf<SettingsGroup>()

    private fun run(group: SettingsGroup, success: String? = null, action: suspend () -> (DeviceSettingsState) -> DeviceSettingsState) {
        // Reading waits for its turn, so an opened card never stays empty. Buttons that change something are disabled while busy.
        val reading = success == null
        if (_state.value.busy != null && !reading) return
        if (!waiting.add(group)) return
        viewModelScope.launch {
            try {
                while (_state.value.busy != null) _state.first { it.busy == null }
            } finally {
                waiting -= group
            }
            // A read that waited must not wipe the result of the card before it.
            _state.update { it.copy(busy = group, message = it.message?.takeIf { m -> reading && m.group != group }) }
            try {
                val change = action()
                val answered = if (group == SettingsGroup.RESTORE) RESTORED_GROUPS else listOf(group)
                _state.update { change(it).answered(answered).copy(message = success?.let { text -> SettingsMessage(group, text, false) } ?: it.message) }
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                val reason = if (e is TimeoutCancellationException) "the sensor did not answer" else e.message
                _state.update { it.copy(message = SettingsMessage(group, "Failed: $reason", true)) }
            } finally {
                _state.update { it.copy(busy = null) }
            }
        }
    }

    /** Every change can be undone: see [restore]. */
    private suspend fun keepCurrent() = keep(SettingsSnapshot.read("Before a change", readConfig, command))

    fun restore(snapshot: SettingsSnapshot) = run(SettingsGroup.RESTORE, "Restored") {
        SettingsCopy.restore(snapshot, readConfig, command, keep)
        val config = DeviceConfigClient.parseConfigResponse(readConfig());
        { it.copy(config = config, comfort = snapshot.comfort, calibration = snapshot.calibration) }
    }

    private suspend fun get(id: Int) = command(DeviceCommands.get(id))

    private val _locate = MutableStateFlow(LocateState())
    val locate: StateFlow<LocateState> = _locate.asStateFlow()
    private var locateJob: Job? = null
    @Volatile private var stopRequested = false

    /** Blinks the sensor's whole screen, to see which sensor this is. */
    fun startLocating() {
        if (locateJob?.isActive == true) return
        stopRequested = false
        _locate.value = LocateState(LOCATE_SECONDS)
        locateJob = viewModelScope.launch {
            var error: String? = null
            try {
                check(!DeviceConfigClient.parseConfigResponse(readConfig()).screenOff) { "the screen is turned off (Settings, Display)" }
                val start = SystemClock.elapsedRealtime()
                var on = true
                while (!stopRequested) {
                    val left = LOCATE_SECONDS - ((SystemClock.elapsedRealtime() - start) / 1000).toInt()
                    if (left <= 0) break
                    _locate.value = LocateState(left)
                    command(DeviceCommands.fillScreen(on))
                    on = !on
                    // Counted from the answer: the sensor only listens about once a second, so a
                    // fixed rhythm would sometimes switch the screen on and off within a blink of an eye.
                    delay(BLINK_PHASE_MS)
                }
                // Blank first: the sensor draws over what is there, so lit segments could linger.
                command(DeviceCommands.fillScreen(on = false))
                get(DeviceCommands.SCREEN) // back to normal
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                error = "Locate failed: " + if (e is TimeoutCancellationException) "the sensor did not answer" else e.message
            } finally {
                _locate.value = LocateState(error = error)
            }
        }
    }

    fun stopLocating() {
        stopRequested = true
    }

    /** For leaving the screen: sends nothing more, since that would reconnect. Disconnecting restores the display. */
    fun abandonLocating() {
        locateJob?.cancel()
    }

    fun loadConfig() = run(SettingsGroup.CONFIG) {
        val config = DeviceConfigClient.parseConfigResponse(readConfig())
        check(config.version >= OLDEST_SUPPORTED_VERSION) { "this pvvx version is too old. Flash the newest one first." };
        { it.copy(config = config) }
    }

    fun saveConfig(config: DeviceConfig) = run(SettingsGroup.CONFIG, "Saved") {
        keepCurrent()
        val saved = DeviceConfigClient.parseConfigResponse(command(DeviceConfigClient.buildSetConfigRequest(config)));
        { it.copy(config = saved) }
    }

    fun resetConfig() = run(SettingsGroup.CONFIG, "Defaults restored") {
        keepCurrent()
        val saved = DeviceConfigClient.parseConfigResponse(command(DeviceConfigClient.buildResetConfigRequest()));
        { it.copy(config = saved) }
    }

    fun loadComfort() = run(SettingsGroup.COMFORT) {
        val comfort = DeviceCommands.parseComfort(get(DeviceCommands.COMFORT));
        { it.copy(comfort = comfort) }
    }

    fun saveComfort(limits: ComfortLimits) = run(SettingsGroup.COMFORT, "Saved") {
        keepCurrent()
        val comfort = DeviceCommands.parseComfort(command(DeviceCommands.setComfort(limits)));
        { it.copy(comfort = comfort) }
    }

    fun loadCalibration() = calibrate(null, DeviceCommands.get(DeviceCommands.CALIBRATION))

    fun saveCalibration(c: DeviceCalibration) =
        calibrate("Saved", DeviceConfigClient.buildSetCalibrationRequest(c.tempK, c.humiK, c.tempZ, c.humiZ))

    fun resetCalibration() = calibrate("Defaults restored", DeviceCommands.get(DeviceCommands.CALIBRATION_RESET))

    private fun calibrate(success: String?, request: ByteArray) = run(SettingsGroup.CALIBRATION, success) {
        if (success != null) keepCurrent()
        val calibration = DeviceConfigClient.parseCalibrationResponse(command(request));
        { it.copy(calibration = calibration) }
    }

    fun loadClock() = run(SettingsGroup.CLOCK) { readClock() }

    fun setClockToPhone() = run(SettingsGroup.CLOCK, "Clock set") {
        command(DeviceCommands.setClock(DeviceCommands.phoneTime()))
        readClock()
    }

    fun saveClockCorrection(correction: Int) = run(SettingsGroup.CLOCK, "Saved, and clock set") {
        command(DeviceCommands.setClockCorrection(correction))
        command(DeviceCommands.setClock(DeviceCommands.phoneTime()))
        readClock()
    }

    /** Measures the drift since the clock was last set and stores the matching correction. */
    fun correctClockAutomatically() = run(SettingsGroup.CLOCK, "Clock corrected") {
        val clock = DeviceCommands.parseClock(get(DeviceCommands.CLOCK))
        val now = DeviceCommands.phoneTime()
        check(clock.lastSet > EARLIEST_REAL_TIME && now - clock.lastSet >= MIN_DRIFT_PERIOD_S) {
            "set the clock first, then wait 3 hours"
        }
        check(DeviceCommands.sameUtcOffset(clock.lastSet, now)) { "the time changed since the clock was set. Set it again and wait 3 hours" }
        val current = DeviceCommands.parseClockCorrection(get(DeviceCommands.CLOCK_CORRECTION))
        val correction = DeviceCommands.calculateCorrection(clock, current, now)
        check(correction in -32767..32767) { "the clock is too far off to correct" }
        command(DeviceCommands.setClockCorrection(correction))
        command(DeviceCommands.setClock(DeviceCommands.phoneTime()))
        readClock()
    }

    private suspend fun readClock(): (DeviceSettingsState) -> DeviceSettingsState {
        val clock = DeviceCommands.parseClock(get(DeviceCommands.CLOCK))
        val error = clock.now - DeviceCommands.phoneTime()
        val correction = DeviceCommands.parseClockCorrection(get(DeviceCommands.CLOCK_CORRECTION))
        return { it.copy(clock = clock, clockErrorSeconds = error, clockCorrection = correction) }
    }

    fun showNumber(number: ScreenNumber) = run(SettingsGroup.SCREEN_NUMBER, "Sent to the screen") {
        command(DeviceCommands.showNumber(number));
        { it }
    }

    fun loadHistory(count: Int) = run(SettingsGroup.HISTORY) {
        val records = readHistory(count);
        { it.copy(history = records) }
    }

    fun clearHistory() = run(SettingsGroup.HISTORY, "History erased") {
        command(DeviceCommands.clearHistory());
        { it.copy(history = emptyList()) }
    }

    /** Gives other sensors the settings of this one, one sensor at a time. */
    fun copyToOthers(macs: List<String>) = run(SettingsGroup.COPY, if (macs.size == 1) "Copied to 1 sensor" else "Copied to ${macs.size} sensors") {
        fun show(mac: String, status: CopyStatus) = _state.update { it.copy(copies = it.copies + (mac to status)) }
        _state.update { it.copy(copies = macs.associateWith { CopyStatus(CopyStep.WAITING) }) }
        var failed = 0
        try {
            val config = DeviceConfigClient.parseConfigResponse(readConfig())
            val comfort = DeviceCommands.parseComfort(get(DeviceCommands.COMFORT))
            for (mac in macs) {
                show(mac, CopyStatus(CopyStep.BUSY))
                try {
                    copyTo(mac, config, comfort)
                    show(mac, CopyStatus(CopyStep.DONE))
                } catch (e: Exception) {
                    if (e is CancellationException && e !is TimeoutCancellationException) throw e
                    failed++
                    show(mac, CopyStatus(CopyStep.FAILED, if (e is TimeoutCancellationException) "no answer, is it nearby?" else e.message))
                }
            }
        } finally {
            _state.update { state -> state.copy(copies = state.copies.filterValues { it.step.isFinished }) }
        }
        check(failed == 0) { "$failed of ${macs.size} sensors not finished, try those again" };
        { it }
    }

    fun loadName() = run(SettingsGroup.NAME) {
        val name = DeviceCommands.parseName(get(DeviceCommands.NAME));
        { it.copy(name = name) }
    }

    fun saveName(newName: String) = run(SettingsGroup.NAME, "Saved. Visible after leaving this screen") {
        val name = DeviceCommands.parseName(command(DeviceCommands.setName(newName)));
        { it.copy(name = name) }
    }

    fun loadMac() = run(SettingsGroup.MAC) {
        val mac = DeviceCommands.parseMac(get(DeviceCommands.MAC));
        { it.copy(mac = mac) }
    }

    fun saveMac(newMac: String) = run(SettingsGroup.MAC, "Saved. Leave this screen to see the new address") {
        val mac = DeviceCommands.parseMac(command(DeviceCommands.setMac(newMac)));
        { it.copy(mac = mac) }
    }

    fun loadBindKey() = run(SettingsGroup.SECURITY) {
        val key = DeviceCommands.parseBindKey(get(DeviceCommands.BIND_KEY));
        { it.copy(bindKey = key, bindKeyRead = true) }
    }

    fun saveBindKey(newKey: String) = run(SettingsGroup.SECURITY, "BindKey saved") {
        val key = DeviceCommands.parseBindKey(command(DeviceCommands.setBindKey(newKey)));
        { it.copy(bindKey = key, bindKeyRead = true) }
    }

    fun setPin(pin: Int) = run(SettingsGroup.SECURITY, if (pin == 0) "PIN turned off" else "PIN set") {
        check(DeviceConfigClient.parsePinResponse(command(DeviceConfigClient.buildSetPinRequest(pin)))) { "the sensor could not store the PIN" };
        { it }
    }

    companion object {
        private const val OLDEST_SUPPORTED_VERSION = 0x47 // older versions use another layout
        const val EARLIEST_REAL_TIME = 0x60000000L // January 2021; earlier means the clock was never set
        private val RESTORED_GROUPS = listOf(SettingsGroup.RESTORE, SettingsGroup.CONFIG, SettingsGroup.COMFORT, SettingsGroup.CALIBRATION)
        private const val LOCATE_SECONDS = 30
        private const val BLINK_PHASE_MS = 700L
        private const val MIN_DRIFT_PERIOD_S = 3 * 3600

        fun factory(
            gattClient: BleGattClient, copyTo: suspend (String, DeviceConfig, ComfortLimits) -> Unit, keep: suspend (SettingsSnapshot) -> Unit
        ) =
            object : androidx.lifecycle.ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                    val link = SettingsLink(gattClient)
                    return DeviceSettingsViewModel(link::readConfig, link::command, link::readHistory, copyTo, keep) as T
                }
            }
    }
}
