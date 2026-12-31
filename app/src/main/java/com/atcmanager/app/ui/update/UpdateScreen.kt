package com.atcmanager.app.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.atcmanager.app.firmware.FirmwareCatalog
import com.atcmanager.app.ota.FirmwareFlasher
import com.atcmanager.app.ota.UpdateStep
import com.atcmanager.app.ui.devices.SensorChoiceRow
import com.atcmanager.app.ui.leaveGuard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateScreen(viewModel: UpdateViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsState()
    val options by FirmwareCatalog.options.collectAsState()
    val devices by viewModel.devices.collectAsState(initial = null)
    val outdated = devices.orEmpty().filter { options.canUpdate(it) }
    var deselected by remember { mutableStateOf(emptySet<String>()) }
    val chosen = outdated.filter { it.mac !in deselected }
    val leave = leaveGuard(
        state.running, "Stop updating?",
        "Sensors not done yet keep their current firmware.", onBack
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Update sensors", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = leave) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val started = state.sensors.isNotEmpty()
            Text("Newest firmware: ${options.newestPvvx.label}")
            if (started) {
                if (state.running) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("Still busy, keep the app open and the sensors nearby.")
                } else {
                    val done = state.statuses.values.count { it.step == UpdateStep.DONE }
                    Text("Finished: $done of ${state.sensors.size} updated.", fontWeight = FontWeight.Bold)
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.sensors.forEach { sensor ->
                    val status = state.statuses[sensor.mac]
                    SensorChoiceRow(sensor, status?.step == UpdateStep.DONE, false, status?.text, status?.step == UpdateStep.FAILED) {}
                }
            } else if (devices != null && outdated.isEmpty()) {
                Text("All sensors are up to date.")
            } else {
                Text(
                    "Settings are kept. Sensors with ${FirmwareFlasher.MIN_BATTERY_PCT}% battery or less are skipped, and a failed update stops the rest."
                )
                outdated.forEach { sensor ->
                    val selected = sensor.mac !in deselected
                    SensorChoiceRow(sensor, selected, true, "${sensor.firmwareVersion}, battery ${sensor.lastBatteryPct?.let { "$it%" } ?: "unknown"}", false) {
                        deselected = if (selected) deselected + sensor.mac else deselected - sensor.mac
                    }
                }
                Button(onClick = { viewModel.start(chosen, options.newestPvvx) }, enabled = chosen.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                    Text(if (chosen.size == 1) "Update 1 sensor" else "Update ${chosen.size} sensors")
                }
            }
        }
    }
}
