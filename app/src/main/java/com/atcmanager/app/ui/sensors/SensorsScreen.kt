package com.atcmanager.app.ui.sensors

import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.SystemUpdate
import com.atcmanager.app.firmware.FirmwareCatalog
import com.atcmanager.app.ui.LinkCard
import com.atcmanager.app.ui.settings.CsvButton
import com.atcmanager.app.ui.settings.allHistoryCsv
import java.time.LocalDate
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.atcmanager.app.registry.DeviceEntity
import com.atcmanager.app.settings.AppSettings
import com.atcmanager.app.settings.Measured
import com.atcmanager.app.settings.OffsetCorrection
import com.atcmanager.app.ui.ConfirmDialog
import com.atcmanager.app.ui.Dropdown
import com.atcmanager.app.ui.GroupCard
import com.atcmanager.app.ui.devices.SensorChooser
import com.atcmanager.app.ui.leaveGuard
import com.atcmanager.app.ui.settings.CopyStep

/** [nextTab]: the tab that was tapped. Leaving stops the work, so that is asked first. */
@Composable
fun SensorsScreen(viewModel: SensorsViewModel, nextTab: String?, onAsked: () -> Unit, onLeave: (tab: String?) -> Unit, onUpdate: () -> Unit) {
    val state by viewModel.state.collectAsState()
    val devices by viewModel.devices.collectAsState(initial = emptyList())
    val sensors = devices.filter { it.isRecentPvvx() }
    val firmware by FirmwareCatalog.options.collectAsState()
    var destination by remember { mutableStateOf<String?>(null) }
    val leave = leaveGuard(state.busy, "Stop?", "Sensors not done yet stay as they are.") { onLeave(destination) }
    LaunchedEffect(nextTab) {
        if (nextTab != null) {
            destination = nextTab
            onAsked()
            leave()
        }
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        if (sensors.isEmpty()) {
            Text("No pvvx sensors seen in the last 24 hours.")
        } else {
            ClockCard(viewModel, state, sensors)
            CompareCard(viewModel, state, sensors)
            CalibrateCard(viewModel, state, sensors)
            AllHistoryCard(viewModel, state, sensors)
            val outdated = sensors.count { firmware.canUpdate(it) }
            LinkCard(
                "Update sensors", Icons.Filled.SystemUpdate, if (outdated == 0) "All sensors are up to date" else "Update available for ${count(outdated)}",
                enabled = !state.busy, onClick = onUpdate
            )
        }
    }
}

@Composable
private fun JobStatus(viewModel: SensorsViewModel, state: SensorsState, job: SensorJob) {
    if (state.job != job) return
    if (state.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    state.message?.let { Text(it, color = if (state.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
    if (!state.busy && state.failed.isNotEmpty()) {
        OutlinedButton(onClick = viewModel::retryFailed, modifier = Modifier.fillMaxWidth()) { Text("Try ${count(state.failed.size)} again") }
    }
}

/** For work without a list of sensors: how far it is, and what failed. */
@Composable
private fun ReadStatus(viewModel: SensorsViewModel, state: SensorsState, job: SensorJob, name: (mac: String) -> String) {
    val statuses = state.statusesOf(job)
    if (state.busy && statuses.isNotEmpty()) {
        val current = statuses.entries.firstOrNull { it.value.step == CopyStep.BUSY }
        Text("${statuses.values.count { it.step.isFinished }} of ${statuses.size} done" + (current?.let { ", now ${name(it.key)}" } ?: ""))
    }
    JobStatus(viewModel, state, job)
    statuses.filterValues { it.error != null }.forEach { (mac, status) ->
        Text("${name(mac)}: ${status.error}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

private fun SensorsState.statusesOf(wanted: SensorJob) = if (job == wanted) statuses else emptyMap()

@Composable
private fun ClockCard(viewModel: SensorsViewModel, state: SensorsState, sensors: List<DeviceEntity>) {
    // After a check only the clocks that are wrong. Setting clocks leaves the selection alone.
    var chosen by remember(state.clockChecks) {
        mutableStateOf(if (state.clockChecks == 0) sensors.map { it.mac }.toSet() else state.clocks.filterValues { it != null }.keys)
    }
    val targets = sensors.filter { it.mac in chosen }
    GroupCard("Set clocks", Icons.Filled.Schedule, "Give sensors the time of this phone") {
        Text("For correct dates in the history.")
        OutlinedButton(onClick = { viewModel.checkClocks(sensors.map { it.mac }) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
            Text("Check ${count(sensors.size)}")
        }
        SensorChooser(
            sensors, chosen, !state.busy,
            state.statusesOf(SensorJob.CLOCK).filterNot { (mac, status) -> status.step == CopyStep.DONE && mac in state.clocks },
            describe = { if (it.mac in state.clocks) state.clocks[it.mac]?.let { problem -> "Clock is $problem" } ?: "On time" else null }
        ) { chosen = it }
        JobStatus(viewModel, state, SensorJob.CLOCK)
        Button(onClick = { viewModel.setClocks(targets.map { it.mac }) }, enabled = !state.busy && targets.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
            Text("Set clock of ${count(targets.size)}")
        }
    }
}

private fun count(number: Int) = if (number == 1) "1 sensor" else "$number sensors"

@Composable
private fun CompareCard(viewModel: SensorsViewModel, state: SensorsState, sensors: List<DeviceEntity>) {
    fun name(mac: String) = sensors.firstOrNull { it.mac == mac }?.title ?: mac
    val settings = state.settings
    val finished = settings.size > 1 && !(state.busy && state.job == SensorJob.COMPARE)
    var source by remember(settings.keys) { mutableStateOf(SettingsComparison.mostCommon(settings)) }
    var deselected by remember(source) { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(false) }

    GroupCard("Compare settings", Icons.AutoMirrored.Filled.CompareArrows, "See which sensors are different") {
        Text("Reading changes nothing on the sensors.")
        OutlinedButton(onClick = { viewModel.readSettings(sensors.map { it.mac }) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
            Text("Read ${count(sensors.size)}")
        }
        ReadStatus(viewModel, state, SensorJob.COMPARE, ::name)
        if (finished) {
            val differences = SettingsComparison.differences(settings)
            if (differences.isEmpty()) Text("All ${settings.size} sensors have the same settings.", fontWeight = FontWeight.Bold)
            differences.forEach { difference ->
                Column {
                    Text(difference.label, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                    difference.values.forEachIndexed { index, (value, macs) ->
                        // The largest group is what the others differ from; its names would only be a long list.
                        Text("$value: " + if (index == 0 && macs.size > 2) count(macs.size) else macs.joinToString { name(it) }, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            val from = source?.let { settings[it] }
            val different = sensors.filter { sensor -> settings[sensor.mac]?.let { from != null && SettingsComparison.deviates(it, from) } == true }
            if (from != null && differences.isNotEmpty()) {
                val macs = settings.keys.toList()
                HorizontalDivider()
                Dropdown("Use the settings of", macs.map { name(it) }, macs.indexOf(source)) { source = macs[it] }
                val targets = different.filter { it.mac !in deselected }
                SensorChooser(different, targets.mapTo(mutableSetOf()) { it.mac }, !state.busy, emptyMap()) { chosen ->
                    deselected = different.map { it.mac }.filterTo(mutableSetOf()) { it !in chosen }
                }
                Button(onClick = { confirm = true }, enabled = !state.busy && targets.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                    Text("Make ${count(targets.size)} the same")
                }
                if (confirm) ConfirmDialog(
                    "Change settings?",
                    "${targets.joinToString { it.title }} will get the settings of ${name(source.orEmpty())}. You can undo this under Earlier settings.",
                    "Change", { confirm = false }
                ) { viewModel.makeSame(from, targets.map { it.mac }) }
            }
            Text("Not compared: encryption, long range, low power sensor and response time.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun CalibrateCard(viewModel: SensorsViewModel, state: SensorsState, sensors: List<DeviceEntity>) {
    val app by AppSettings.get(LocalContext.current).options.collectAsState()
    var referenceMac by remember { mutableStateOf<String?>(null) }
    var chosen by remember(referenceMac, state.measured) { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(false) }
    val measuredSensors = sensors.filter { it.mac in state.measured }

    GroupCard("Calibrate with a reference", Icons.Filled.Tune, "Make sensors read the same") {
        Text("Lay the sensors together for 30 minutes, then measure.")
        OutlinedButton(onClick = { viewModel.measure(sensors.map { it.mac }) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
            Text("Measure for ${SensorsViewModel.MEASURE_MS / 1000} seconds")
        }
        if (measuredSensors.isNotEmpty()) {
            val names = listOf("Choose") + measuredSensors.map { it.title }
            Dropdown("Reference", names, measuredSensors.indexOfFirst { it.mac == referenceMac } + 1) { referenceMac = measuredSensors.getOrNull(it - 1)?.mac }
            val reference = state.measured[referenceMac]
            if (reference == null) {
                measuredSensors.forEach { Text("${it.title}: ${app.reading(state.measured.getValue(it.mac))}", style = MaterialTheme.typography.bodySmall) }
            } else {
                Text("Reference: ${app.reading(reference)}")
                val (near, far) = measuredSensors.filter { it.mac != referenceMac }.partition { state.measured.getValue(it.mac).isComparableTo(reference) }
                val targets = near.filter { it.mac in chosen }
                if (near.isNotEmpty()) SensorChooser(
                    near, chosen, !state.busy, state.statusesOf(SensorJob.CALIBRATE),
                    describe = { sensor ->
                        val measured = state.measured.getValue(sensor.mac)
                        val correction = OffsetCorrection(measured, reference)
                        "${app.reading(measured)}, correction ${app.temperatureDifference(correction.temperature)}, ${"%+.1f".format(correction.humidity)}%"
                    }
                ) { chosen = it }
                if (far.isNotEmpty()) Text(
                    "Differ too much (over ${app.temperatureDifference(Measured.MAX_TEMPERATURE_DIFFERENCE).drop(1)} " +
                        "or ${Measured.MAX_HUMIDITY_DIFFERENCE.toInt()}%): ${far.joinToString { it.title }}.",
                    style = MaterialTheme.typography.bodySmall
                )
                Button(onClick = { confirm = true }, enabled = !state.busy && targets.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                    Text("Calibrate ${count(targets.size)}")
                }
                if (confirm) ConfirmDialog(
                    "Calibrate?",
                    "${targets.joinToString { it.title }} will read the same as the reference. You can undo this under Earlier settings.",
                    "Calibrate", { confirm = false }
                ) { referenceMac?.let { mac -> viewModel.calibrate(mac, targets.map { it.mac }) } }
            }
        }
        JobStatus(viewModel, state, SensorJob.CALIBRATE)
        if (state.job == SensorJob.CALIBRATE && !state.busy && state.statuses.isNotEmpty()) {
            state.statuses.filterValues { it.error != null }.forEach { (mac, status) ->
                Text("${sensors.firstOrNull { it.mac == mac }?.title ?: mac}: ${status.error}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Text("Measure again to check the result.")
        }
    }
}

@Composable
private fun AllHistoryCard(viewModel: SensorsViewModel, state: SensorsState, sensors: List<DeviceEntity>) {
    fun name(mac: String) = sensors.firstOrNull { it.mac == mac }?.title ?: mac
    GroupCard("Save all history", Icons.Filled.History, "One CSV file for all sensors") {
        OutlinedButton(onClick = { viewModel.readHistories(sensors.map { it.mac }) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
            Text("Read ${count(sensors.size)}")
        }
        ReadStatus(viewModel, state, SensorJob.HISTORY, ::name)
        val histories = state.histories
        val total = histories.values.sumOf { it.size }
        if (total > 0) {
            Text("$total measurements of ${count(histories.size)}")
            CsvButton("ATC history ${LocalDate.now()}.csv", total, enabled = !state.busy) { decimalComma ->
                allHistoryCsv(histories.mapKeys { name(it.key) to it.key }, decimalComma)
            }
        }
    }
}
