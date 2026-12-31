package com.atcmanager.app.ui.devices

import com.atcmanager.app.settings.AppSettings
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.atcmanager.app.firmware.FirmwareCatalog
import com.atcmanager.app.ui.scan.ScanViewModel
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesTabScreen(viewModel: ScanViewModel, onUpdateAll: () -> Unit, onDeviceClick: (mac: String) -> Unit) {
    val preferences = LocalContext.current.getSharedPreferences("devices", Context.MODE_PRIVATE)
    var sort by remember {
        mutableStateOf(DeviceSort.entries.firstOrNull { it.name == preferences.getString("sort", null) } ?: DeviceSort.NAME)
    }
    val found by viewModel.devices.collectAsState()
    val bluetoothOn by viewModel.bluetoothOn.collectAsState()
    val connectedMacs by viewModel.connectedMacs.collectAsState()
    val signals by viewModel.signals.collectAsState()
    // Signals change all the time: a list that follows them live moves under your finger.
    var sortSignals by remember { mutableStateOf(signals) }
    LaunchedEffect(signals.keys) {
        while (true) {
            sortSignals = signals
            delay(10_000)
        }
    }
    val devices = remember(found, sort, sortSignals) { sort.sort(found, sortSignals) }
    val app by AppSettings.get(LocalContext.current).options.collectAsState()
    val firmware by FirmwareCatalog.options.collectAsState()
    var isRefreshing by remember { mutableStateOf(false) }

    // Only scan while the list is visible: scanning competes with a connection for radio time.
    LifecycleStartEffect(viewModel) {
        viewModel.startScanning()
        onStopOrDispose { viewModel.stopScanning() }
    }
    LaunchedEffect(isRefreshing) {
        if (isRefreshing) {
            viewModel.restartScanning()
            delay(600)
            isRefreshing = false
        }
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = { isRefreshing = true }
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 8.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (!bluetoothOn) "Bluetooth is off. Turn it on to find sensors." else when (devices.size) {
                            0 -> "Searching for sensors…"
                            1 -> "1 sensor nearby"
                            else -> "${devices.size} sensors nearby"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    SortMenu(sort) {
                        sort = it
                        preferences.edit().putString("sort", it.name).apply()
                    }
                }
                val outdated = devices.count { firmware.canUpdate(it) }
                if (outdated > 0) {
                    Button(onClick = onUpdateAll, modifier = Modifier.fillMaxWidth()) {
                        Text("Update available for $outdated sensor${if (outdated == 1) "" else "s"}")
                    }
                }
            }
            items(devices, key = { it.mac }) { device ->
                DeviceCard(
                    device = device,
                    app = app,
                    signalDbm = signals[device.mac],
                    connected = device.mac in connectedMacs,
                    updateAvailable = firmware.canUpdate(device),
                    onClick = { onDeviceClick(device.mac) }
                )
            }
        }
    }
}

@Composable
private fun SortMenu(sort: DeviceSort, onChoose: (DeviceSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("Sort: ${sort.label}") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DeviceSort.entries.forEach {
                DropdownMenuItem(text = { Text(it.label) }, onClick = { open = false; onChoose(it) })
            }
        }
    }
}
